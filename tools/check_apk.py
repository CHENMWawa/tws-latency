#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Static release checks (not a substitute for on-device tests)."""
import pathlib
import re
import struct
import sys
import zipfile


def require(ok, reason):
    if not ok:
        raise SystemExit(reason)


def dex_classes(dex):
    require(dex.startswith(b'dex\n'), 'bad DEX header')
    def u32(offset):
        return struct.unpack_from('<I', dex, offset)[0]
    string_ids, type_ids = u32(60), u32(68)
    for offset in range(u32(100), u32(100) + u32(96) * 32, 32):
        type_index = u32(offset)
        string_index = u32(type_ids + type_index * 4)
        begin = u32(string_ids + string_index * 4)
        while dex[begin] & 0x80:  # skip the ULEB128 UTF-16 length
            begin += 1
        begin += 1
        yield dex[begin:dex.index(b'\0', begin)].decode('ascii')


def main():
    apk, badging = map(pathlib.Path, sys.argv[1:])
    with zipfile.ZipFile(apk) as z:
        require(z.testzip() is None, 'ZIP CRC check failed')
        names = set(z.namelist())
        require(len(names) == len(z.namelist()), 'duplicate ZIP entry')
        require({
            'AndroidManifest.xml', 'resources.arsc', 'classes.dex', 'assets/xposed_init',
            'assets/LICENSE.txt', 'assets/Shizuku-API-MIT.txt', 'assets/THIRD_PARTY.txt',
        } <= names, 'missing APK components')
        require(all(re.fullmatch(r'(?:AndroidManifest\.xml|resources\.arsc|classes\d*\.dex|res/drawable/ic_app\.xml|assets/(?:xposed_init|LICENSE\.txt|Shizuku-API-MIT\.txt|THIRD_PARTY\.txt))', n) for n in names), 'unexpected material in APK')
        require(z.read('assets/xposed_init').strip() == b'org.twsaudio.latency.BluetoothHook', 'bad module entry')
        classes = {c for n in names if re.fullmatch(r'classes\d*\.dex', n) for c in dex_classes(z.read(n))}
        require({'Lorg/twsaudio/latency/' + c + ';' for c in ('MainActivity', 'BluetoothHook', 'SceneService', 'SceneController', 'SceneClient')} <= classes, 'missing backends/UI')
        require({'Lrikka/shizuku/Shizuku;', 'Lrikka/shizuku/ShizukuProvider;', 'Lmoe/shizuku/server/IShizukuService;'} <= classes, 'missing Shizuku packages')
        require(not any(c.startswith('Lde/robv/android/xposed/') for c in classes), 'Xposed stubs must not be packaged')
    meta = badging.read_text()
    require("name='org.twsaudio.latency'" in meta and "sdkVersion:'35'" in meta and "targetSdkVersion:'35'" in meta, 'wrong package or API levels')
    require(set(re.findall(r"^uses-permission: name='([^']+)'", meta, re.M)) == {
        'moe.shizuku.manager.permission.API_V23', 'org.twsaudio.latency.permission.DIRECT',
    }, 'unexpected permission declaration')
    print('PASS: APK structure, both backends, Shizuku dependencies, Xposed compile-only, permission allowlist')


if __name__ == '__main__':
    main()