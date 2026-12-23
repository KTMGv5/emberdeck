#!/bin/bash
# Compares two builds of a core on a connected device:
#   DEV_SERIAL=<serial> cores/compare.sh <a.so> <b.so> <frames> <rom...>
# Same hashes mean identical pictures and sound. Order alternates so that heat affects both alike.
[ $# -lt 4 ] && { sed -n '2,4p' "$0"; exit 1; }
a=$(realpath "$1") b=$(realpath "$2") frames=$3; HERE=$(dirname "$(realpath "$0")"); SDK=${ANDROID_HOME:-$(sed -n 's/^sdk.dir=//p' "$HERE/../local.properties")}
A="$SDK/platform-tools/adb -s ${DEV_SERIAL:-emulator-5554}"; D=/data/local/tmp/bench
case $($A shell getprop ro.product.cpu.abi) in arm64*) exe=aarch64 ;; *) exe=x86_64 ;; esac
$A shell mkdir -p $D; $A push "$HERE/build/bench-$exe" $D/bench >/dev/null 2>&1; $A push "$a" $D/a.so >/dev/null 2>&1; $A push "$b" $D/b.so >/dev/null 2>&1
shift 3
for rom in "$@"; do
  if [ -f "$rom" ]; then $A push "$rom" "$D/rom.${rom##*.}" >/dev/null 2>&1; r="rom.${rom##*.}"; else r=$rom; fi
  echo "# $(basename "$rom")"
  for v in a b b a; do echo "$v $($A shell "cd $D && ./bench ./$v.so '$r' $frames $OPTS" 2>&1 | tail -1)"; done
done
$A shell rm -rf $D
