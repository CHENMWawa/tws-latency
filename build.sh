#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail
cd -- "$(dirname -- "$0")"
root=$PWD
deps=${DEPS_DIR:-$root/.deps}
out=${OUT_DIR:-$root/build}
AAPT=${AAPT:-aapt}
ZIPALIGN=${ZIPALIGN:-zipalign}
APKSIGNER=${APKSIGNER:-apksigner}
JAVA=${JAVA:-java}
mkdir -p -- "$out"
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
if [[ ${FETCH:-0} == 1 ]]; then python3 tools/prepare_deps.py "$deps" --fetch
else python3 tools/prepare_deps.py "$deps"; fi
src=app/src/main
pkg=$src/java/org/twsaudio/latency
classpath="$deps/android-compile.jar:$deps/xposed.jar:$deps/api.jar:$deps/provider.jar:$deps/shared.jar:$deps/aidl.jar:$deps/annotation.jar"
mkdir -p "$work"/{tests,classes,dex}
"$JAVA" -jar "$deps/ecj.jar" -17 -encoding UTF-8 -proc:none -d "$work/tests" \
    "$pkg/Protocol.java" "$pkg/BackendState.java" "$pkg/SceneController.java" "$pkg/DirectPolicy.java" tests/*.java
"$JAVA" -cp "$work/tests" org.twsaudio.latency.SceneControllerTest
"$JAVA" -cp "$work/tests" org.twsaudio.latency.DirectPolicyTest
"$AAPT" package -f -m -J "$work" -M "$src/AndroidManifest.xml" -S "$src/res" -I "$deps/res-platform.jar"
"$JAVA" -jar "$deps/ecj.jar" -17 -encoding UTF-8 -proc:none -g:source,lines \
    -classpath "$classpath" -d "$work/classes" "$pkg"/*.java "$work/org/twsaudio/latency/R.java"
python3 - "$work" <<'PY'
from pathlib import Path
import sys
import zipfile
root = Path(sys.argv[1]); classes = root / 'classes'
with zipfile.ZipFile(root / 'app.jar', 'w') as jar:
    for src in sorted(classes.rglob('*.class')):
        jar.write(src, src.relative_to(classes))
PY
"$JAVA" -Xmx640m -cp "$deps/r8.jar" com.android.tools.r8.D8 \
    --release --min-api 33 --lib "$deps/android.jar" --classpath "$deps/xposed.jar" \
    --output "$work/dex" "$work/app.jar" "$deps/api.jar" "$deps/provider.jar" \
    "$deps/shared.jar" "$deps/aidl.jar" "$deps/annotation.jar"
"$AAPT" package -f -M "$src/AndroidManifest.xml" -S "$src/res" -A "$src/assets" \
    -I "$deps/res-platform.jar" -F "$work/unaligned.apk"
python3 - "$work" <<'PY'
from pathlib import Path
import sys
import zipfile
root = Path(sys.argv[1]); dex = root / 'dex'
assert (dex / 'classes.dex').is_file()
with zipfile.ZipFile(root / 'unaligned.apk', 'a', zipfile.ZIP_STORED) as apk:
    for src in sorted(dex.glob('classes*.dex')):
        apk.writestr(src.name, src.read_bytes())
PY
"$ZIPALIGN" -f 4 "$work/unaligned.apk" "$work/unsigned.apk"
"$ZIPALIGN" -c 4 "$work/unsigned.apk"
"$AAPT" dump badging "$work/unsigned.apk" > "$work/badging.txt"
"$AAPT" dump xmltree "$work/unsigned.apk" AndroidManifest.xml > "$work/manifest.txt"
if [[ -z ${APK_KEYSTORE:-} ]]; then
    python3 tools/check_apk.py "$work/unsigned.apk" "$work/badging.txt" "$work/manifest.txt"
    cp -- "$work/unsigned.apk" "$out/tws-latency-unsigned.apk"
    echo "Unsigned (not installable): $out/tws-latency-unsigned.apk"
else
    : "${APK_KEY_ALIAS:?Set the keystore alias}" "${APK_KS_PASS:?Export the keystore password}"
    export APK_KS_PASS
    flags=()
    if [[ -n ${APK_KEY_PASS:-} ]]; then export APK_KEY_PASS; flags+=(--key-pass env:APK_KEY_PASS); fi
    "$APKSIGNER" sign --ks "$APK_KEYSTORE" --ks-key-alias "$APK_KEY_ALIAS" \
        --ks-pass env:APK_KS_PASS "${flags[@]}" --v1-signing-enabled false \
        --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false \
        --out "$work/signed.apk" "$work/unsigned.apk"
    "$APKSIGNER" verify --verbose --print-certs "$work/signed.apk" | tee "$work/signature.txt"
    "$ZIPALIGN" -c 4 "$work/signed.apk"
    python3 tools/check_apk.py "$work/signed.apk" "$work/badging.txt" "$work/manifest.txt"
    cp -- "$work/signed.apk" "$out/tws-latency.apk"
    cp -- "$work/signature.txt" "$out/"
    (cd "$out" && sha256sum tws-latency.apk)
fi
cp -- "$work/badging.txt" "$work/manifest.txt" "$out/"