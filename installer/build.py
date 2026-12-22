# SPDX-License-Identifier: GPL-3.0-only
"""Build and test the portable Windows app from the pinned inputs."""
import importlib.metadata as meta
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile
from prepare import ROOT, OUT, DATA, prepare
from fm1 import digest, checked, CORE_HASH, require

NAME = 'SLOOP-FM1-BT-Core-1C'
SRC = ROOT/'installer'


def logged(command, name):
    print('Running', name, flush=True)
    with (OUT/name).open('wb') as log:
        subprocess.run(command, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT, check=True,
                       env=dict(os.environ, PYINSTALLER_CONFIG_DIR=str(OUT/'cache'), PYTHONUTF8='1'))


def package(folder, tool, fble):
    payload = folder/'_internal/data'
    require(sorted(p.name for p in payload.iterdir()) == sorted(CORE_HASH),
            'Unexpected installer assets')
    for name in CORE_HASH:
        checked(payload/name, CORE_HASH)
    docs = folder/'licenses'
    docs.mkdir()
    for src, name in [(ROOT/'LICENSE', 'SLOOP-GPL-3.0.txt'),
                      (ROOT/'assets/CREDITS-SAMPLES.txt', 'SAMPLES.txt'),
                      (ROOT/'assets/fonts/OFL-Inter.txt', 'OFL-Inter.txt'),
                      (ROOT/'assets/fonts/Terminus-LICENSE.txt', 'Terminus.txt'),
                      (tool/'LICENSE', 'M-Flasher.txt'), (fble/'NOTICE', 'fble-NOTICE.txt'),
                      (fble/'LICENSES/Apache-2.0.txt', 'Apache-2.0.txt'),
                      (fble/'LICENSES/MPL-2.0.txt', 'MPL-2.0.txt'),
                      (Path(sys.base_prefix)/'LICENSE.txt', 'Python.txt'),
                      (Path(sys.base_prefix)/'tcl/tk8.6/license.terms', 'Tk.txt')]:
        shutil.copyfile(src, docs/name)
    for lib in ['quickjs-ng', 'PyInstaller']:
        dist = meta.distribution(lib)
        licence = next(p for p in dist.files if '.dist-info/licenses/' in p.as_posix())
        shutil.copyfile(dist.locate_file(licence), docs/(lib+'.txt'))
    shutil.copyfile(SRC/'README.md', folder/'README.txt')
    (folder/'Install.cmd').write_text((SRC/'Install.cmd').read_text(encoding='ascii'),
                                      encoding='ascii', newline='\r\n')
    archive = OUT/(NAME+'-win64.zip')
    with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED, compresslevel=7) as z:
        for path in sorted(folder.rglob('*')):
            if path.is_file():
                require(path.suffix.lower() not in ('.bin','.log','.s3p','.json','.key','.jks','.pem')
                        and not path.is_symlink(),
                        'Unexpected files in distribution')
                z.write(path, path.relative_to(folder.parent))
    with tempfile.TemporaryDirectory(dir=OUT, prefix='test распаковки ') as tmp:
        with zipfile.ZipFile(archive) as z:
            require(z.testzip() is None, 'ZIP CRC mismatch')
            z.extractall(tmp)
        installed = Path(tmp)/NAME
        require((installed/'Install.cmd').read_bytes() == (folder/'Install.cmd').read_bytes(),
                'Command script mismatch')
        report = installed/'self-test.log'
        p = subprocess.run([os.environ['COMSPEC'], '/d', '/c', 'Install.cmd', '--self-test'],
                           timeout=90, cwd=installed, stdin=subprocess.DEVNULL,
                           creationflags=subprocess.CREATE_NO_WINDOW)
        shutil.copyfile(report, OUT/'exe-test.log')
        require(p.returncode == 0 and 'PASS offline simulation complete.' in
                report.read_text(encoding='utf8'), 'Install.cmd / EXE self-test failed')
    (OUT/'SHA256SUMS.txt').write_text(''.join(digest(path.read_bytes())+'  '+
            path.relative_to(OUT).as_posix()+'\n' for path in
            (archive, folder/'Install.cmd', folder/(NAME+'.exe'))),
            encoding='ascii')
    print('Tested', archive, flush=True)


if __name__ == '__main__':
    require(os.name == 'nt' and sys.maxsize > 2**32, 'Build on Windows x64')
    tool = Path(sys.argv[1]).resolve()
    fble = Path(os.environ.get('FBLE', ROOT.parent/'fble')).resolve()
    prepare(tool)
    logged([sys.executable, 'installer/test_installer.py'], 'tests.log')
    logged([sys.executable, '-m', 'PyInstaller', '--onedir', '--windowed', '--noupx',
            '--noconfirm', '--name', NAME, '--specpath', str(OUT), '--distpath', str(OUT/'dist'),
            '--workpath', str(OUT/'work'), '--add-data', str(DATA)+';data',
            str(SRC/'main.py')], 'pyinstaller.log')
    package(OUT/'dist'/NAME, tool, fble)
