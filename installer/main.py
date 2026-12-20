# SPDX-License-Identifier: GPL-3.0-only
"""SLOOP 3 BLE lab installer for Windows. Opening the app never scans USB."""
import ctypes
import os
from pathlib import Path
import queue
import sys
import threading
import textwrap
import tkinter as tk
from tkinter import filedialog, messagebox, simpledialog, ttk
import traceback

from fm1 import SLOT, END, load_images, ranges, require
from simulator import exercise
from fm1_transport import MFlasher
from fm1_transaction import Transaction

DATA = Path(sys._MEIPASS)/'data' if getattr(sys, 'frozen', False) else (
    Path(__file__).resolve().parents[1]/'build/installer/data')
BACKUPS = Path(os.getenv('LOCALAPPDATA', Path.home()))/'SLOOP-FM1'/'Backups'
RESULTS = {
    'done': 'Запись и полная проверка завершены. Теперь можно выключить и включить FM-1.',
    'unchanged': 'Образ совпадает. Ничего не записано.',
    'cancelled': 'Вы отменили запись. Копия сохранена.',
    'backup': 'Проверенная точка отката сохранена. Записи на FM-1 не было.',
    'dump': 'Дамп сохранён. Прошивка не распознана, точка отката не создана.',
    'test': 'Проверки на ПК пройдены. USB не использовался.',
}


class Window:
    def __init__(self, root):
        self.root = root
        self.busy = False
        self.events = queue.Queue()
        self.buttons = []
        root.title('SLOOP 3   ·   FM-1')
        root.protocol('WM_DELETE_WINDOW', self.close)
        root.option_add('*Font', '{Segoe UI} 10')
        page = ttk.Frame(root, padding=22)
        page.pack(fill='both', expand=True)
        ttk.Label(page, text='SLOOP 3   /   Bluetooth LE', font=('Segoe UI', 18, 'bold')).pack(anchor='w')
        ttk.Label(page, text='FM-1   ·   3.4.4 beta   ·   экспериментальная сборка',
                  foreground='#8C4305').pack(anchor='w', pady=(3, 15))
        ttk.Label(page, text='Для проверки на компьютере выберите «Тест без USB».\n'
                  'Для работы с FM-1 сохраните проект и подключите только один синтезатор.\n'
                  'Включите его с зажатой REC для входа в DOWNLOAD MODE.',
                  justify='left').pack(anchor='w')
        row = ttk.Frame(page)
        row.pack(fill='x', pady=15)
        for i, (label, action) in enumerate([('Тест без USB', 'test'), ('Только копия', 'backup'),
                                             ('Установить BLE…', 'install'), ('Откат…', 'rollback')]):
            button = ttk.Button(row, text=label, command=lambda a=action: self.start(a))
            button.grid(row=0, column=i, sticky='ew', padx=(0, 6))
            row.columnconfigure(i, weight=1)
            self.buttons.append(button)
        self.status = ttk.Label(page, text='Ожидание. Поиск устройств не запускался.',
                                font=('Segoe UI', 10, 'bold'), wraplength=570)
        self.status.pack(anchor='w', pady=(0, 8))
        box = ttk.Frame(page)
        box.pack(fill='both', expand=True)
        bar = ttk.Scrollbar(box)
        bar.pack(side='right', fill='y')
        self.output = tk.Text(box, height=12, width=75, wrap='word', state='disabled',
                              bg='#112433', fg='#EBF4F6', relief='flat', padx=11, pady=9,
                              font=('Segoe UI', 10), yscrollcommand=bar.set)
        self.output.pack(side='left', fill='both', expand=True)
        bar.configure(command=self.output.yview)
        self.append('Установка заменит секции A–D старой SLOOP 2.8. Перед записью будет '
                    'сделана полная копия. Для отката выберите rollback.json из этой копии.')
        ttk.Button(page, text='Открыть папку копий', command=self.open_folder).pack(anchor='w', pady=(12, 0))
        root.after(100, self.poll)

    def append(self, msg):
        self.output.configure(state='normal')
        self.output.insert('end', msg+'\n')
        self.output.see('end')
        self.output.configure(state='disabled')

    def open_folder(self):
        BACKUPS.mkdir(parents=True, exist_ok=True)
        os.startfile(str(BACKUPS))

    def close(self):
        if self.busy:
            messagebox.showinfo('Идёт операция', 'Дождитесь окончания проверки. Не отключайте питание FM-1.')
        else:
            self.root.destroy()

    def start(self, action):
        if self.busy:
            return
        source = None
        if action == 'rollback':
            name = filedialog.askopenfilename(title='Выберите rollback.json из папки до установки',
                    initialdir=BACKUPS, filetypes=[('Точка отката FM-1', '*.json')])
            if not name:
                return
            source = Path(name)
        self.busy = True
        for btn in self.buttons:
            btn.state(['disabled'])
        self.status.configure(text='Тест на ПК…' if action == 'test' else 'Проверка FM-1. Не отключайте питание.')
        threading.Thread(target=self.worker, args=(action, source), daemon=False).start()

    def worker(self, action, source):
        tr = None

        def log(msg):
            self.events.put(('log', msg))

        def consent(initial, phases, folder, to_ble):
            reply = queue.Queue()
            slot = initial.raw[SLOT:END]
            changes = '\n'.join(f'{p.name}  {ranges(p.pages)}' for p in phases)
            mode = 'BLE 3.4.4 beta' if to_ble else 'SLOOP 3.4.4 beta без BLE'
            marker = initial.meta['unit id'][-4:]
            note = 'Слот пуст.' if slot == b'\xff'*len(slot) else 'В слоте есть данные.'
            choice = f'Откат из {source.parent.name}' if source else 'Установка BLE'
            prompt = (f'{choice}  →  {mode}\nFM-1  ·  последние 4 знака ID  {marker}\n\n'
                      f'{changes}\n\n{note} Будут заменены данные в области секций A–D '
                      'SLOOP 2.8, если они отличаются от выбранного образа.\n'
                      f'Проект SLOOP 3 остаётся на устройстве.\nКопия сохранена в {folder}\n\n'
                      'До окончания всех этапов не выключайте FM-1, даже если на его экране '
                      'уже написано DONE.\n\nДля записи введите последние 4 знака ID.')
            wrapped = '\n'.join(textwrap.fill(line, width=72, break_on_hyphens=False)
                                for line in prompt.splitlines())
            self.events.put(('ask', (reply, wrapped, marker)))
            return reply.get()

        try:
            if action == 'test':
                exercise(DATA, log)
                result = 'test'
            else:
                tr = Transaction(BACKUPS, MFlasher(DATA), lambda key: load_images(DATA, key), log)
                log(str(tr.folder))
                result = tr.run(action, consent, source)
            self.events.put(('done', RESULTS[result]))
        except Exception as exc:
            msg = str(exc) or type(exc).__name__
            if tr and tr.started:
                msg += ('\nЗапись могла прерваться. Не отключайте устройство. Выберите «Откат» '
                        'и исходную точку восстановления.\n'+str(tr.recovery))
            elif action != 'test':
                msg += '\nКоманда записи не отправлялась.'
            if tr:
                try:
                    tr.log(msg)
                except OSError:
                    pass
            self.events.put(('error', msg))

    def poll(self):
        while not self.events.empty():
            kind, data = self.events.get()
            if kind == 'log':
                self.append(data)
            elif kind == 'ask':
                reply, prompt, marker = data
                approved = False
                try:
                    text = simpledialog.askstring('Подтвердите запись', prompt, parent=self.root)
                    approved = bool(text and text.strip().upper() == marker.upper())
                finally:
                    reply.put(approved)
            else:
                self.busy = False
                for btn in self.buttons:
                    btn.state(['!disabled'])
                self.status.configure(text=data if kind == 'done' else 'Операция остановлена')
                self.append(data)
                if kind == 'error':
                    messagebox.showerror('Операция остановлена', data)
        self.root.after(100, self.poll)


def main():
    if len(sys.argv) == 3 and sys.argv[1] == '--self-test':
        with Path(sys.argv[2]).open('x', encoding='utf8') as out:
            try:
                root = tk.Tk()
                root.withdraw()
                window = Window(root)
                root.update_idletasks()
                require(len(window.buttons) == 4 and not window.busy, 'window')
                root.destroy()
                print('PASS Windows GUI startup, no device discovery', file=out)
                exercise(DATA, lambda msg: print(msg, file=out, flush=True))
            except Exception:
                traceback.print_exc(file=out)
                return 1
        return 0
    if len(sys.argv) != 1:
        return 2
    # One active installer per Windows session, including other extracted copies.
    kernel = ctypes.WinDLL('kernel32', use_last_error=True)
    kernel.CreateMutexW.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_wchar_p]
    kernel.CreateMutexW.restype = ctypes.c_void_p
    handle = kernel.CreateMutexW(None, False, r'Local\SloopFM1Installer')
    if not handle or ctypes.get_last_error() == 183:
        messagebox.showerror('SLOOP 3', 'Не удалось открыть установщик. Проверьте, не запущена ли ещё одна копия.')
        return 1
    root = tk.Tk()
    Window(root)
    root.mainloop()
    return 0


if __name__ == '__main__':
    sys.exit(main())
