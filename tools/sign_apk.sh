#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Sign the aligned APK produced by build.sh, without rebuilding the app.
set -euo pipefail
unsigned=$1
out=$2
: "${APK_KEYSTORE:?}" "${APK_KEY_ALIAS:?}" "${APK_KS_PASS:?}"
APKSIGNER=${APKSIGNER:-apksigner}
flags=()
if [[ -n ${APK_KEY_PASS:-} ]]; then flags+=(--key-pass env:APK_KEY_PASS); fi
mkdir -p "$out"
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
"$APKSIGNER" sign --ks "$APK_KEYSTORE" --ks-key-alias "$APK_KEY_ALIAS" \
    --ks-pass env:APK_KS_PASS "${flags[@]}" --v1-signing-enabled false \
    --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false \
    --out "$work/tws-latency.apk" "$unsigned"
"$APKSIGNER" verify --verbose --print-certs "$work/tws-latency.apk" | tee "$work/signature.txt"
"${ZIPALIGN:-zipalign}" -c 4 "$work/tws-latency.apk"
cp -- "$work/tws-latency.apk" "$work/signature.txt" "$out/"
(cd "$out" && sha256sum tws-latency.apk)
