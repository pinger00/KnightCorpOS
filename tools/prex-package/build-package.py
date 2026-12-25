#!/usr/bin/env python3
"""Export committed PREX sources and APK without runtime secrets or private keys."""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import subprocess
import tarfile
import zipfile


def git(repo, *args):
    return subprocess.check_output(['git', '-C', str(repo), *args], text=True).strip()


def app_version(repo):
    properties = (repo / 'gradle.properties').read_text(encoding='utf-8').splitlines()
    for line in properties:
        key, separator, value = line.partition('=')
        if separator and key.strip() == 'PREX_VERSION_NAME':
            return value.strip()
    raise ValueError('PREX_VERSION_NAME is missing from gradle.properties')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-repo', required=True, type=Path)
    parser.add_argument('--apk', required=True, type=Path)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    repo = Path(__file__).resolve().parents[2]
    for source in (repo, args.server_repo):
        if git(source, 'status', '--porcelain', '--untracked-files=no'):
            raise SystemExit('Commit the reviewed source changes before exporting.')
    if args.output.exists():
        raise SystemExit('Output exists; choose another path to preserve the prior package.')
    args.output.parent.mkdir(parents=True, exist_ok=True)
    sums, excluded = [], []
    with zipfile.ZipFile(args.output, 'x', compression=zipfile.ZIP_DEFLATED, compresslevel=6) as package:
        def add(name, data, mode=0o644):
            info = zipfile.ZipInfo('PREX/' + name)
            info.create_system = 3
            info.external_attr = (0o100000 | mode) << 16
            info.compress_type = zipfile.ZIP_DEFLATED
            package.writestr(info, data)
            sums.append(hashlib.sha256(data).hexdigest() + '  ' + name)

        def archive(source, prefix, allowed=None):
            proc = subprocess.Popen(['git', '-C', str(source), 'archive', 'HEAD'], stdout=subprocess.PIPE)
            try:
                with tarfile.open(fileobj=proc.stdout, mode='r|') as tree:
                    for item in tree:
                        path = PurePosixPath(item.name)
                        if not item.isfile():
                            continue
                        if path.is_absolute() or '..' in path.parts:
                            raise ValueError('Unexpected archive path')
                        if allowed and path.parts[0] not in allowed:
                            continue
                        sensitive = (path.name == '.env' or path.suffix in {'.pem', '.key', '.jks', '.keystore', '.sqlite3', '.db'}
                                     or 'private_voices' in path.parts or 'output.mp3' in path.name
                                     or path.name in {'keystore.properties', 'local.properties'})
                        if sensitive:
                            excluded.append(prefix + str(path)); continue
                        if prefix == 'pc/' and str(path) == 'scripts/castla_remote.py':
                            continue
                        if '__pycache__' in path.parts or path.suffix == '.pyc':
                            continue
                        add(prefix + str(path), tree.extractfile(item).read(), item.mode & 0o777)
            finally:
                proc.stdout.close()
                if proc.wait() != 0:
                    raise RuntimeError('git archive failed')

        archive(args.server_repo, 'pc/')
        archive(repo, 'source/', {'app', 'tools', 'gradle', 'gradlew', 'gradlew.bat', 'build.gradle.kts',
                                'settings.gradle.kts', 'gradle.properties', 'LICENSE', 'README.md'})
        for name in ['PREX', 'LEEME.md']:
            add(name, (repo / 'tools/prex-package' / name).read_bytes(), 0o755 if name == 'PREX' else 0o644)
        add('pc/scripts/castla_remote.py', (repo / 'tools/prex-package/castla_remote.py').read_bytes())
        for name in ['relay.mjs', 'install-service.py', 'portable_install.py', 'README.md']:
            add('relay/' + name, (repo / 'tools/mcu2-relay' / name).read_bytes())
        add('android/PREX.apk', args.apk.read_bytes())
        add('android/LICENSE-Castla.txt', (repo / 'LICENSE').read_bytes())
        metadata = {'version': app_version(repo), 'app_commit': git(repo, 'rev-parse', 'HEAD'),
                    'server_commit': git(args.server_repo, 'rev-parse', 'HEAD'),
                    'apk_sha256': hashlib.sha256(args.apk.read_bytes()).hexdigest(),
                    'platforms': ['Android 8+', 'Linux with systemd user services'],
                    'excluded_tracked_files': excluded,
                    'server_overlay': 'scripts/castla_remote.py from portable app package',
                    'runtime_state_included': False, 'private_signing_key_included': False}
        add('BUILD.json', (json.dumps(metadata, indent=2, ensure_ascii=False) + '\n').encode())
        add('SHA256SUMS', ('\n'.join(sums) + '\n').encode())
    print(f'{args.output} ({args.output.stat().st_size / 1048576:.1f} MiB)')
    print('SHA256:', hashlib.sha256(args.output.read_bytes()).hexdigest())


if __name__ == '__main__':
    main()
