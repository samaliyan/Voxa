#!/usr/bin/env bash
# Checks the native libraries in the APK: the speech engine and its CPU variants are present for each
# ABI, and every library they need is either in the APK or part of Android.
set -euo pipefail
APK="$1"
TMP=$(mktemp -d)
unzip -q -o "$APK" 'lib/*' -d "$TMP"
READELF=$(ls "$ANDROID_HOME"/ndk/*/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf 2>/dev/null | tail -1 || true)
[ -n "$READELF" ] || READELF=readelf
SYSTEM="libc.so libm.so libdl.so liblog.so libandroid.so"
FAIL=0
for abi in arm64-v8a x86_64; do
  D="$TMP/lib/$abi"
  [ -d "$D" ] || { echo "missing ABI $abi"; FAIL=1; continue; }
  echo "== $abi"; ls -l "$D"
  for need in libvoxa.so libwhisper.so libggml.so libggml-base.so libc++_shared.so; do
    [ -f "$D/$need" ] || { echo "MISSING $abi/$need"; FAIL=1; }
  done
  n=$(ls "$D" | grep -c '^libggml-cpu-.*\.so$' || true)
  echo "CPU variants: $n"
  [ "$n" -ge 2 ] || { echo "MISSING CPU backend variants in $abi"; FAIL=1; }
  for so in "$D"/*.so; do
    for dep in $("$READELF" -d "$so" | sed -n 's/.*Shared library: \[\(.*\)\].*/\1/p'); do
      if [ ! -f "$D/$dep" ] && ! echo " $SYSTEM " | grep -q " $dep "; then
        echo "$(basename "$so") needs $dep, which is not in the APK"; FAIL=1
      fi
    done
  done
done
[ "$FAIL" = 0 ] && echo "native libraries OK"
exit "$FAIL"
