#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Verify fixed inputs, optionally fetch them, and extract compile/runtime files."""
import argparse
import hashlib
import pathlib
import shutil
import subprocess
import zipfile

CENTRAL = 'https://repo.maven.apache.org/maven2/'
GOOGLE = 'https://dl.google.com/'
INPUTS = {
    'platform.zip': (GOOGLE + 'android/repository/platform-35_r02.zip', '0988cacad01b38a18a47bac14a0695f246bc76c1b06c0eeb8eb0dc825ab0c8e0'),
    'platform34.zip': (GOOGLE + 'android/repository/platform-34-ext7_r03.zip', '16fdb74c55e59ae3ef52def135aec713508467bd56d7dabcd8c9be31fa8b20f3'),
    'ecj.jar': (CENTRAL + 'org/eclipse/jdt/ecj/3.38.0/ecj-3.38.0.jar', '97c566b120009c203a2fc8b291f4a9adbc171cf1ccb70f06f6b4e1828c00ce8e'),
    'r8.jar': (GOOGLE + 'android/maven2/com/android/tools/r8/8.7.18/r8-8.7.18.jar', '58366f77067207c39a17d469de7b05701d2877212a9c55201bcb0af43e59e903'),
    'xposed.jar': ('https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar', 'f48c635f1c7469fdec0e00ad2ea0b7a6b2f5b55065784a35b7ca3a84615e8e25'),
    'annotation.jar': (GOOGLE + 'dl/android/maven2/androidx/annotation/annotation/1.3.0/annotation-1.3.0.jar', '97dc45afefe3a1e421da42b8b6e9f90491477c45fc6178203e3a5e8a05ee8553'),
}
for module, digest in {
    'api': '4def9bde498ef8626614c2fc5db9af4749c86f16f6c33e3f5658d35e70bab59b',
    'provider': 'b0f18cd9812464ec171c53cac93a819fe411718a3965c311f01eb4de265381b3',
    'shared': '4659642c9339be0a26e9c65bb8648f7ad6d8f4a465f557993ccbc78802381635',
    'aidl': '33fe7191cdd69fcb66d649264f3b0c47acb2f3d6343afc05b98dbbff6f221963',
}.items():
    INPUTS[f'{module}.aar'] = (CENTRAL + f'dev/rikka/shizuku/{module}/13.1.5/{module}-13.1.5.aar', digest)


def verify(path, expected):
    with path.open('rb') as stream:
        match = hashlib.file_digest(stream, 'sha256').hexdigest() == expected
    if not match:
        raise SystemExit(f'SHA-256 mismatch: {path} (remove it and retry with --fetch)')


def unpack(archive, entry, dest):
    with zipfile.ZipFile(archive) as z, z.open(entry) as src, dest.open('wb') as out:
        shutil.copyfileobj(src, out)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory', type=pathlib.Path)
    parser.add_argument('--fetch', action='store_true')
    args = parser.parse_args()
    d = args.directory
    d.mkdir(exist_ok=True, parents=True)
    for name, (url, expected) in INPUTS.items():
        path = d / name
        if not path.exists():
            if not args.fetch:
                raise SystemExit(f'Missing {path}: run prepare_deps.py with --fetch')
            tmp = path.with_suffix(path.suffix + '.part')
            try:
                subprocess.run(['curl', '-fLsS', '--retry', '2', '--max-time', '240', '-o', tmp, url], check=True)
                verify(tmp, expected)
                tmp.replace(path)
            finally:
                tmp.unlink(missing_ok=True)
        else:
            verify(path, expected)
    unpack(d / 'platform.zip', 'android-35/android.jar', d / 'android.jar')
    unpack(d / 'platform34.zip', 'android-34/android.jar', d / 'res-platform.jar')
    for module in ('api', 'provider', 'shared', 'aidl'):
        unpack(d / f'{module}.aar', 'classes.jar', d / f'{module}.jar')
    # ECJ uses the host JDK's java.* for lambda compilation. Avoid duplicate modules;
    # only provide Android/dalvik stubs to ECJ. D8 uses the full Android 35 library.
    with zipfile.ZipFile(d / 'android.jar') as src, zipfile.ZipFile(d / 'android-compile.jar', 'w', zipfile.ZIP_DEFLATED, compresslevel=1) as out:
        for item in src.namelist():
            if item.endswith('.class') and item.startswith(('android/', 'dalvik/')):
                out.writestr(item, src.read(item))


if __name__ == '__main__':
    main()
