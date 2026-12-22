# SPDX-License-Identifier: GPL-3.0-only
"""Strict adapter for the pinned M-Flasher 0.12.1 CLI."""
import json
from concurrent.futures import ThreadPoolExecutor, TimeoutError
from pathlib import Path
import subprocess
import tempfile

from fm1 import IDENTITY, Snapshot, Refused, checked, check_plan, ranges, require

PROMPT = b'Type "yes" to write: '
FLAGS = getattr(subprocess, 'CREATE_NO_WINDOW', 0)
NO_READ = ('Чтение не удалось. Нужны один FM-1 в DOWNLOAD MODE, USB с передачей данных '
           'и разрешение Windows для M-Flasher. Порядок входа через PLAY/STOP описан в README.txt.')


def check_prompt(buf, original, pages):
    text = buf.decode('utf8', errors='replace').replace('\r\n', '\n')
    lines = text.splitlines()
    require(buf.endswith(PROMPT) and text.count('Type "yes"') == 1 and
            'WARNING:' not in text and lines.count('Restore a backup') == 1,
            'Неожиданный ответ или предупреждение M-Flasher.')
    for label in IDENTITY:
        found = [s for s in lines if s.startswith(f'  {label:11} ')]
        require(found == [f'  {label:11} {original.meta[label]}'],
                'Устройство перед записью не совпало с копией.')
    n = len(pages)
    expected = f'Writes {n} sectors ({n*4} KiB): {ranges(pages)}'
    require([s for s in lines if s.startswith('Writes ')] == [expected] and
            any(s.startswith('This unit keeps its bootloader (') and
                '(0x00000-0x03FFF) is not restored.' in s for s in lines),
            'План M-Flasher не совпал с разрешёнными секторами.')


def read_prompt(stream):
    buf = bytearray()
    while len(buf) < 65536:
        b = stream.read(1)
        if not b:
            break
        buf.extend(b)
        if buf.endswith(PROMPT):
            return bytes(buf)
    raise Refused('M-Flasher не выдал ожидаемый запрос. Разрешение на запись не отправлено.')


def guarded_restore(cmd, current, pages, timeout=180):
    # Never use --yes. The very same session must report the same device
    # and exact ranges before receiving a single affirmative answer.
    with subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL, creationflags=FLAGS) as child:
        with ThreadPoolExecutor(max_workers=1) as pool:
            try:
                prompt = pool.submit(read_prompt, child.stdout).result(timeout=timeout)
                check_prompt(prompt, current, pages)
            except BaseException as exc:
                child.kill()  # still BEFORE consent
                child.wait()
                if isinstance(exc, TimeoutError):
                    raise Refused('Истекло время ожидания перед записью.') from exc
                raise
        # No write timeout or automatic retry by the installer.
        output, _ = child.communicate(b'yes\n')
        require(child.returncode == 0 and b'Backup saved:' in output and b'Writing 0x' in output
                and b'WARNING:' not in output, 'Запись не подтверждена M-Flasher.')


class MFlasher:
    def __init__(self, data: Path):
        self.path = data/'M-Flasher.exe'

    def command(self):
        checked(self.path)
        return [str(self.path)]

    def read(self, dest):
        dest.mkdir()
        result = subprocess.run([*self.command(), 'backup', str(dest)],
                                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                                stderr=subprocess.DEVNULL, creationflags=FLAGS, timeout=180)
        require(result.returncode == 0, NO_READ)
        return Snapshot.load(dest)

    def write(self, folder, original, final, allowed):
        pages = check_plan(original, final, allowed)
        saved = folder/'session'
        saved.mkdir()
        with tempfile.TemporaryDirectory(dir=folder, prefix='temporary-') as tmp:
            # Only the SHA-256 and the unit ID are used by plan_restore.
            target = Path(tmp)/'planned.bin'
            target.write_bytes(final.raw)
            target.with_suffix('.json').write_text(json.dumps(
                {k: final.meta[k] for k in ('unit id', 'sha256')}, indent=2), encoding='utf8')
            cmd = [*self.command(), 'restore', str(target), '--keep-bootloader',
                   '--backup-dir', str(saved)]
            guarded_restore(cmd, original, pages)
        original.verify(Snapshot.load(saved))
