"""Inspect locally built source ZIPs, Windows bundles and APKs before publishing."""
import hashlib
from pathlib import Path, PurePosixPath
import re
import sys
import zipfile

repo = Path(__file__).resolve().parents[1]
notices = ['LICENSE', 'NOTICE.md', 'PRIVACY.md'] + [
    f'licenses/{p.name}' for p in sorted((repo / 'licenses').iterdir()) if p.is_file()
]
blocked = {'agents.md', 'local.properties', '.git', '.codex', 'token', 'pairing', 'pass',
           'keystore.properties', 'secrets.properties', 'signing.properties', 'direct_url.json'}
suffixes = {'.pem', '.key', '.p12', '.pfx', '.keystore', '.jks', '.gguf', '.db', '.sqlite', '.log'}
native = {'.so', '.dll', '.exe', '.pyd'}
source_inputs = ['gradlew', 'gradlew.bat', 'gradle/wrapper/gradle-wrapper.jar',
                 'tools/build-vl.ps1', 'pc/desktop/package.ps1', 'pc/server.mjs', 'pc/pairing.mjs']


def verify(path):
    with zipfile.ZipFile(path) as bundle:
        names = set(bundle.namelist())
        windows = 'OscannerSUPER/Oscanner.exe' in names
        apk = 'AndroidManifest.xml' in names
        prefix = 'OscannerSUPER/' if windows else 'assets/' if apk else ''
        if bundle.testzip() or len(names) != len(bundle.infolist()):
            raise ValueError('Bad CRC or duplicate entries')
        for item in bundle.infolist():
            name = item.filename
            p = PurePosixPath(name.lower())
            if (p.is_absolute() or '\\' in name or ':' in name or '..' in p.parts or
                    (item.external_attr >> 16) & 0o170000 == 0o120000 or
                    p.name in blocked or p.name.startswith('.env') or p.suffix in suffixes):
                raise ValueError(name)
            if windows and not name.startswith(prefix):
                raise ValueError(name)
            if not windows and 'private' in p.parts:
                raise ValueError(name)
            if p.suffix in native:
                content = bundle.read(item)
                for folder in (repo, repo.parent, Path.home()):
                    for value in (str(folder) + "\\", folder.as_posix() + "/"):
                        if any(value.encode(codec) in content for codec in ('utf8', 'utf-16le')):
                            raise ValueError(f'Local path embedded in {name}')
        for name in notices:
            actual = bundle.read(prefix + name).replace(b'\r\n', b'\n')
            if not actual or actual != (repo / name).read_bytes().replace(b'\r\n', b'\n'):
                raise ValueError(f'Missing or outdated notice {name}')
        if windows:
            for f in ('Node-LICENSE.txt', 'llama-PC-MIT.txt'):
                if not bundle.read(prefix + 'licenses/' + f):
                    raise ValueError(f)
            for name in names:
                if name.startswith(prefix + 'app/pc/'):
                    src = repo / name.split('app/', 1)[1]
                    if src.name == 'desktop.ps1':
                        src = src.parent / 'desktop' / src.name
                    if not name.endswith('/') and bundle.read(name) != src.read_bytes():
                        raise ValueError(name)
        elif not apk:
            if not set(source_inputs).issubset(names):
                raise ValueError('Missing build inputs')
            script = bundle.read('tools/build-vl.ps1').decode('utf-8-sig')
            revision = re.search(r'\$revision = "([a-f0-9]{40})"', script)[1]
            expected = re.search(r'\.Hash -ne "([A-Fa-f0-9]{64})"', script)[1].lower()
            archive = bundle.read(f'.gradle/vl/{revision}/llama.tar.gz')
            if hashlib.sha256(archive).hexdigest() != expected:
                raise ValueError('Unexpected llama.cpp source')
    with path.open('rb') as stream:
        print(hashlib.file_digest(stream, 'sha256').hexdigest(), path.name)


if __name__ == '__main__':
    if len(sys.argv) == 1:
        raise SystemExit('Specify a source ZIP, Windows ZIP or APK')
    for arg in sys.argv[1:]:
        verify(Path(arg))
