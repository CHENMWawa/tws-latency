#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Static release checks (not a substitute for on-device tests)."""
import pathlib
import re
import struct
import sys
import zipfile
from xml.etree import ElementTree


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
    apk, badging, manifest = map(pathlib.Path, sys.argv[1:])
    with zipfile.ZipFile(apk) as z:
        require(z.testzip() is None, 'ZIP CRC check failed')
        names = set(z.namelist())
        require(len(names) == len(z.namelist()), 'duplicate ZIP entry')
        require({
            'AndroidManifest.xml', 'resources.arsc', 'classes.dex', 'assets/xposed_init',
            'assets/LICENSE.txt', 'assets/Shizuku-API-MIT.txt', 'assets/THIRD_PARTY.txt',
            'res/drawable/ic_tile_direct.xml', 'res/drawable/ic_tile_scene.xml',
            'res/drawable/ic_home.xml', 'res/drawable/ic_info.xml',
        } <= names, 'missing APK components')
        require(all(re.fullmatch(r'(?:AndroidManifest\.xml|resources\.arsc|classes\d*\.dex|res/drawable/ic_(?:app|tile_direct|tile_scene|home|info)\.xml|assets/(?:xposed_init|LICENSE\.txt|Shizuku-API-MIT\.txt|THIRD_PARTY\.txt))', n) for n in names), 'unexpected material in APK')
        require(z.read('assets/xposed_init').strip() == b'org.twsaudio.latency.BluetoothHook', 'bad module entry')
        require(b'https://github.com/CHENMWawa/tws-latency' in z.read('classes.dex'), 'missing About link')
        classes = {c for n in names if re.fullmatch(r'classes\d*\.dex', n) for c in dex_classes(z.read(n))}
        require({'Lorg/twsaudio/latency/' + c + ';' for c in ('MainActivity', 'BluetoothHook', 'SceneService', 'SceneController', 'SceneClient', 'BackendCoordinator', 'LatencyTile', 'DirectTileService', 'SceneTileService', 'DirectConfig', 'DirectPolicy')} <= classes, 'missing backends/UI')
        require({'Lrikka/shizuku/Shizuku;', 'Lrikka/shizuku/ShizukuProvider;', 'Lmoe/shizuku/server/IShizukuService;'} <= classes, 'missing Shizuku packages')
        require(not any(c.startswith('Lde/robv/android/xposed/') for c in classes), 'Xposed stubs must not be packaged')
    meta = badging.read_text()
    require("name='org.twsaudio.latency'" in meta and "sdkVersion:'33'" in meta and "targetSdkVersion:'35'" in meta, 'wrong package or API levels')
    require(set(re.findall(r"^uses-permission: name='([^']+)'", meta, re.M)) == {
        'moe.shizuku.manager.permission.API_V23', 'org.twsaudio.latency.permission.DIRECT',
        'android.permission.PACKAGE_USAGE_STATS',
    }, 'unexpected permission declaration')
    source = pathlib.Path(__file__).resolve().parents[1] / 'app/src/main/AndroidManifest.xml'
    attrs = ElementTree.parse(source).getroot().attrib
    for name in ('versionCode', 'versionName'):
        expected = attrs['{http://schemas.android.com/apk/res/android}' + name]
        require(f"{name}='{expected}'" in meta, f'wrong {name}, expected {expected}')
    tree = manifest.read_text()
    require('".DirectConfig"' in tree and '"org.twsaudio.latency.directconfig"' in tree,
            'missing direct config provider')
    services = re.findall(r'^ {6}E: service \(.*?\n(.*?)(?=^ {6}E:|\Z)', tree, re.M | re.S)
    require(len(services) == 2, 'expected exactly two Android services')
    icon_ids = set()
    for tile in ('DirectTileService', 'SceneTileService'):
        service = next((part for part in services if f'".{tile}"' in part), '')
        icon = re.search(r'android:icon\(0x01010002\)=(@0x[0-9a-f]+)', service)
        require(icon is not None, f'missing tile icon: {tile}')
        icon_ids.add(icon.group(1))
        require(all(x in service for x in ('android.permission.BIND_QUICK_SETTINGS_TILE',
                'android.service.quicksettings.action.QS_TILE', 'android.service.quicksettings.TOGGLEABLE_TILE',
                'android:exported(0x01010010)=(type 0x12)0xffffffff')), f'incorrect tile declaration: {tile}')
    require(len(icon_ids) == 2, 'tile icons must be distinct')
    print('PASS: two permission-protected quick settings tiles with distinct icons')
    print('PASS: APK structure, both backends, Shizuku dependencies, Xposed compile-only, permission allowlist')


if __name__ == '__main__':
    main()