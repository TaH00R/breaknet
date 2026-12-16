import hashlib
import shutil
import subprocess
import tarfile
import zipfile
from pathlib import Path
from xml.etree import ElementTree

root = Path(__file__).resolve().parents[1]
version = ElementTree.parse(root / 'pom.xml').getroot().findtext('{*}version')
jar = root / 'target' / 'breaknet.jar'
out = root / 'dist'

if not jar.is_file():
    raise SystemExit('build first: mvn clean verify')
actual = subprocess.check_output(['java', '-jar', str(jar), '--version'], text=True).strip()
if actual != f'BreakNet {version}':
    raise SystemExit(f'version mismatch: {actual}, expected {version}')
with zipfile.ZipFile(jar) as archive:
    for name in ['index.html', 'style.css', 'app.js', 'logo.svg']:
        if f'dashboard/{name}' not in archive.namelist():
            raise SystemExit(f'missing dashboard asset: {name}')
out.mkdir(exist_ok=True)
base = f'breaknet-{version}'
portable = out / f'{base}.jar'
shutil.copyfile(jar, portable)
artifacts = [portable]
for system in ['linux', 'macos', 'windows']:
    entries = [(jar, 'breaknet.jar'), (root / 'README.md', 'README.md'),
               (root / 'docs' / 'release.md', 'release.md')]
    for name in ['LICENSE', 'NOTICE']:
        if (root / name).is_file():
            entries.append((root / name, name))
    if system == 'windows':
        entries.extend((root / 'bin' / name, name) for name in ['breaknet.cmd', 'breaknet.ps1'])
        path = out / f'{base}-{system}.zip'
        with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as archive:
            for source, name in entries:
                archive.write(source, f'{base}/{name}')
        with zipfile.ZipFile(path) as archive:
            if archive.testzip() is not None:
                raise SystemExit(f'invalid archive: {path}')
    else:
        entries.append((root / 'bin' / 'breaknet', 'breaknet'))
        path = out / f'{base}-{system}.tar.gz'
        with tarfile.open(path, 'w:gz') as archive:
            for source, name in entries:
                info = archive.gettarinfo(str(source), f'{base}/{name}')
                info.mode = 0o755 if name == 'breaknet' else 0o644
                info.uid = info.gid = 0
                info.uname = info.gname = ''
                with source.open('rb') as stream:
                    archive.addfile(info, stream)
        with tarfile.open(path, 'r:gz') as archive:
            for entry in archive.getmembers():
                with archive.extractfile(entry) as stream:
                    stream.read()
    artifacts.append(path)
(out / 'SHA256SUMS').write_text(''.join(f'{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}\n' for p in artifacts), encoding='utf-8')
for path in artifacts:
    print(f'{path.name}: {path.stat().st_size:,} bytes')
