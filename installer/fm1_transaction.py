# SPDX-License-Identifier: GPL-3.0-only
"""Identical transaction engine for hardware and the offline simulator."""
from dataclasses import dataclass
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import shutil
import tempfile

from fm1 import (APP, AREA_SIZE, BODY, HEADER, RADIO, CORE_HASH, HASH, PAGE, PREVIOUS_BUILD, BLE1_BUILD,
                 Snapshot, changed, check_plan, digest, ranges, require)


def persist(path, data):
    tmp = path.with_suffix('.new')
    with tmp.open('wb') as out:
        out.write(json.dumps(data, indent=2, ensure_ascii=False).encode('utf8'))
        out.flush()
        os.fsync(out.fileno())
    os.replace(tmp, path)
    require(json.loads(path.read_text(encoding='utf8')) == data, 'Не удалось проверить файл на диске.')


def read_json(path):
    require(path.stat().st_size <= 8192, 'Повреждён журнал операции.')
    return json.loads(path.read_text(encoding='utf8'))


def receipt(snap, build=None):
    return dict(format='fm1-rollback-v1', build=build or HASH['fw.area'],
                unit=digest('|'.join(snap.unit).encode()), sha256=digest(snap.raw))


def open_copy(ticket):
    require(ticket.name == 'rollback.json', 'Выберите rollback.json в каталоге нужной копии.')
    snap = Snapshot.load(ticket.parent/'before')
    snap.verify(Snapshot.load(ticket.parent/'repeat'))
    info = receipt(snap)
    require(read_json(ticket) in (info, dict(info, build=PREVIOUS_BUILD), dict(info, build=BLE1_BUILD),
                                   dict(info, build=CORE_HASH['fw.area'])),
            'Содержимое резервной копии изменилось.')
    return snap


@dataclass(frozen=True)
class Phase:
    name: str
    allowed: tuple
    original: Snapshot
    target: Snapshot
    pages: tuple


def plan(before, final, to_ble):
    order = [('Модуль BLE', RADIO), ('Программа', BODY), ('Заголовок', HEADER)]
    if not to_ble:
        # Revert the application while its companion BLE slot is still intact.
        order = [order[1], order[2], order[0]]
    phases = []
    for title, allowed in order:
        buf = bytearray(before.raw)
        for page in allowed:
            buf[page:page+PAGE] = final.raw[page:page+PAGE]
        if buf != before.raw:
            target = before.replace(buf)
            pages = check_plan(before, target, allowed)
            phases.append(Phase(title, allowed, before, target, pages))
            before = target
    before.verify(final)
    return phases


def outside_phase(image, pages):
    affected = set(pages)
    return digest(b''.join(image.raw[p:p+PAGE] for p in HEADER + BODY + RADIO if p not in affected))


def record_pending(ticket, baseline, phase, build=None):
    # Only a phase actually about to be sent can need torn-sector recovery.
    persist(ticket.parent/'pending.json', dict(backup=receipt(baseline, build),
            phase=list(phase.allowed), pages=list(phase.pages),
            unchanged=outside_phase(phase.original, phase.pages)))


def interrupted(ticket, baseline, current, build=None):
    flag = ticket.parent/'pending.json'
    if not flag.exists():
        return False
    state = read_json(flag)
    require(state.get('backup') == receipt(baseline, build),
            'Неверная отметка прерванной записи. Используйте ту же версию установщика.')
    active = tuple(state['phase'])
    require(active in (BODY, HEADER, RADIO), 'Неизвестный этап записи.')
    # A run erase can leave any prefix or the whole run erased. Bind all
    # non-active application and radio sectors to this specific pre-write state.
    pages = state['pages']
    require(pages and set(pages) <= set(active)
            and state['unchanged'] == outside_phase(current, pages),
            'Изменения за пределами прерванного этапа.')
    return True


class Transaction:
    def __init__(self, root: Path, device, images_for, progress, milestone=None):
        root.mkdir(parents=True, exist_ok=True)
        require(shutil.disk_usage(root).free >= 32*1024*1024, 'Для копий требуется 32 МиБ на диске.')
        stamp = datetime.now(timezone.utc).strftime('%Y-%m-%d_%H%M%SZ-')
        self.folder = Path(tempfile.mkdtemp(prefix=stamp, dir=root))
        self.device, self.images_for, self.progress = device, images_for, progress
        self.ticket = self.folder/'rollback.json'
        self.recovery = None
        self.started = False
        self.milestone = milestone or (lambda percent, label: None)

    def log(self, msg):
        with (self.folder/'operation.log').open('a', encoding='utf8') as out:
            out.write(datetime.now(timezone.utc).isoformat()+' '+msg+'\n')
            out.flush()
            os.fsync(out.fileno())
        self.progress(msg)

    def run(self, action, consent, source=None):
        require(action in ('backup', 'install', 'rollback') and
                (action == 'rollback') == (source is not None), 'Неизвестная операция.')
        backup = open_copy(source) if source else None
        self.milestone(0, 'Чтение 1 из 2. Оставьте USB и питание подключёнными.')
        self.log('Читаю память FM-1. Первое чтение из двух.')
        initial = self.device.read(self.folder/'before')
        self.milestone(10, 'Чтение 2 из 2. Сверяю копию.')
        self.log('Проверяю второе чтение и контрольные суммы.')
        initial.verify(self.device.read(self.folder/'repeat'))
        self.log('Проверена полная копия 1 МиБ. SHA-256 '+digest(initial.raw))
        self.milestone(20, 'Проверяю образы, версию и точку отката.')
        images = self.images_for(initial.meta['chip key'])
        build = CORE_HASH['fw.area'] if images.test2 else HASH['fw.area']
        self.from_version = images.version(initial.raw)
        self.log('На FM-1 · '+self.from_version)
        healthy = images.healthy(initial.raw)
        if healthy:
            persist(self.ticket, receipt(initial, build))
            open_copy(self.ticket).verify(initial)
            self.log('Создана точка отката rollback.json.')
        else:
            self.log('Сохранён полный дамп. Из него нельзя создать проверенную точку отката.')
        if action == 'backup':
            return 'backup' if healthy else 'dump'

        recovery = bool(source and interrupted(source, backup, initial, build))
        final = images.target(initial, backup, recovery)
        target_ble = final.raw[APP:APP+AREA_SIZE] != images.stock
        require(images.healthy(final.raw), 'В копии повреждён модуль BLE.')
        self.to_version = images.version(final.raw)
        self.log('Цель · '+self.to_version)
        phases = plan(initial, final, target_ble)
        if not phases:
            if recovery:
                (source.parent/'pending.json').unlink()
            self.log('Все байты уже совпадают. Запись не требуется.')
            return 'unchanged'
        # A repair of a BLE installation with a foreign slot would have no
        # good recovery point. Use a prior known-good backup instead.
        require(source or healthy, 'Нет исправной точки отката. Выберите копию до установки.')
        self.recovery = source or self.ticket
        baseline = backup or initial
        for step in phases:
            self.log(f'{step.name} · {len(step.pages)} сект. · {ranges(step.pages)}')
        self.milestone(25, 'Проверьте версию, область записи и ID. Отмена ещё возможна.')
        if not consent(initial, phases, self.folder, target_ble):
            self.log('Отменено до записи.')
            return 'cancelled'

        for i, step in enumerate(phases, 1):
            def stage(part, message):
                done = 3*(i-1) + part
                self.milestone(25 + 74*done//(3*len(phases)),
                               f'{i}/{len(phases)} · {step.name} · {message}')
            folder = self.folder/f'phase-{i}'
            folder.mkdir()
            stage(0, 'Повторная проверка устройства')
            self.log(f'Этап {i} из {len(phases)}. {step.name}. Не отключайте питание.')
            baseline.verify(open_copy(self.recovery))
            step.original.verify(self.device.read(folder/'check'))
            record_pending(self.recovery, baseline, step, build)
            stage(1, f'Запись {len(step.pages)} сект. Не выключайте FM-1.')
            self.started = True
            self.device.write(folder, step.original, step.target, step.allowed)
            stage(2, 'Читаю и сравниваю весь 1 МиБ')
            step.target.verify(self.device.read(folder/'verify'))
            self.log('Образ прочитан целиком и совпал с ожидаемым.')
        self.milestone(99, 'Закрываю журнал после проверки.')
        (self.recovery.parent/'pending.json').unlink()
        self.log('Проверка завершена. Изменено секторов — '+str(len(changed(initial.raw, final.raw))))
        return 'done'
