#!/bin/bash
# Builds the emulator cores from the pinned sources in versions.txt, with patches/<name>.patch applied.
#   cores/build.sh fetch [core...]
#   cores/build.sh tools
#   cores/build.sh cheats   packs the cheat codes and the list of known games into cores/assets
#   cores/build.sh <core|all> [arm64-v8a|x86_64]
# Results: cores/out/<abi>/lib<core>_libretro_android.so, which the app build picks up. Logs: cores/build/<core>-<abi>.log
set -eo pipefail
cd "$(dirname "$0")"; ROOT=$PWD
SDK=${ANDROID_HOME:-$(sed -n 's/^sdk.dir=//p' ../local.properties)}
NDK=$SDK/ndk/27.2.12479018
NINJA=$SDK/cmake/3.22.1/bin/ninja
API=26
JOBS=${JOBS:-$(nproc)}
# The NDK's own release setting is -O2 without link-time optimisation
OPT="-I$ROOT/link -O3 -flto=thin -fno-semantic-interposition -fno-plt ${EXTRA_FLAGS:-}"
LINK="-flto=thin -Wl,-O2 -Wl,--gc-sections -Wl,--icf=safe -Wl,-z,max-page-size=16384 ${EXTRA_FLAGS:-}"

pins() { grep -v '^#' versions.txt; }

tools() { # the benchmark used by compare.sh
  for t in aarch64 x86_64; do
    "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/$t-linux-android$API-clang++" -std=c++17 -O2 -static-libstdc++ bench.cpp -o build/bench-$t -ldl -lEGL
  done
}

fetch() {
  local name url commit
  while read -r name url commit; do
    [ $# -gt 0 ] && [[ " $* " != *" $name "* ]] && continue
    mkdir -p src/$name; ( cd src/$name
      [ -d .git ] || { git init -q; git remote add origin "$url"; }
      [ "$(git rev-parse HEAD 2>/dev/null)" = "$commit" ] || { git fetch -q --depth 1 origin "$commit"; git checkout -q "$commit"; }
      git submodule update -q --init --recursive --depth 1 --jobs 8
      patch=$ROOT/patches/$name.patch
      [ ! -f "$patch" ] || git apply --reverse --check "$patch" 2>/dev/null || git apply "$patch" )
    case $name in dolphin|azahar|melonds) python3 strip_keys.py $name src/$name ;; esac # no keys of any console in our builds
    echo "ready: $name"
  done < <(pins)
}

cheats() {
  local commit=b38daf5f8572d377696e3370d2c7a2a73bdbc32c
  mkdir -p src/cheats; ( cd src/cheats
    [ -d .git ] || { git init -q; git remote add origin https://github.com/libretro/libretro-database; git sparse-checkout set cht; }
    [ "$(git rev-parse HEAD 2>/dev/null)" = $commit ] || { git fetch -q --depth 1 --filter=blob:none origin $commit; git checkout -q $commit; } )
  python3 cheats.py src/cheats assets/cheats
  python3 games.py src/cheats assets/games
}

sameboy_boot() { # SameBoy's own open-source boot ROMs as C arrays; its makefile needs hexdump for this
  local bin name out
  for bin in src/sameboy/BootROMs/prebuilt/*_boot.bin; do
    name=$(basename "$bin" .bin); out=src/sameboy/libretro/$name.c
    { echo "const unsigned char $name[] = {"; od -An -v -tu1 "$bin" | sed 's/[0-9]\+/&,/g'; echo "};"
      echo "const unsigned ${name}_length = sizeof($name);"; } > "$out.$abi"; mv "$out.$abi" "$out"
  done
}

ndkbuild() { # <directory holding jni/> <make variables...>
  local dir=$1; shift
  "$NDK/ndk-build" -C "$dir/jni" -j"$JOBS" "$@" APP_ABI="$abi" APP_PLATFORM=android-$API APP_OPTIM=release APP_STL=c++_static \
    NDK_TOOLCHAIN_VERSION=clang NDK_OUT="$B/obj" NDK_LIBS_OUT="$B/libs" APP_CFLAGS="$OPT" APP_LDFLAGS="$LINK"
  built=$B/libs/$abi/libretro.so
}

cmakebuild() { # <target> <cmake args...>
  local target=$1; shift
  cmake -S "src/$core" -B "$B" -G Ninja -DCMAKE_MAKE_PROGRAM="$NINJA" -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-$API \
    -DANDROID_STL=c++_static -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_C_FLAGS_RELEASE="$OPT -DNDEBUG" -DCMAKE_CXX_FLAGS_RELEASE="$OPT -DNDEBUG" \
    -DCMAKE_SHARED_LINKER_FLAGS_RELEASE="$LINK" -DCMAKE_MODULE_LINKER_FLAGS_RELEASE="$LINK" "$@"
  cmake --build "$B" --target "$target" -j "$JOBS" || { built=; return 1; } # or the last good one would pass for this one
  built=$(find "$B" -name '*libretro*.so' -not -path '*/CMakeFiles/*' | head -1)
}

build() {
  core=$1 abi=$2 B=$ROOT/build/$1-$2; mkdir -p "$B" "out/$abi"
  case $core in
    gambatte) ndkbuild src/gambatte/libgambatte/libretro ;;
    gpsp) ndkbuild src/gpsp ;;
    fceumm) ndkbuild src/fceumm ;;
    nestopia) ndkbuild src/nestopia/libretro ;;
    snes9x) ndkbuild src/snes9x/libretro ;;
    bsnes) ndkbuild src/bsnes/bsnes/target-libretro ;;
    sameboy) sameboy_boot; ndkbuild src/sameboy/libretro ;;
    mgba) cmakebuild mgba_libretro -DLIBMGBA_ONLY=ON -DBUILD_LIBRETRO=ON ;;
    # OpenGL ES comes from our patches; the NDK has no desktop OpenGL headers, so include/ does
    melondsds) cmakebuild melondsds_libretro -DFETCHCONTENT_SOURCE_DIR_MELONDS="$ROOT/src/melonds" -DCMAKE_MODULE_PATH="$ROOT/src/melonds/cmake" \
      -DENABLE_OPENGL=ON -DOPENGL_PROFILE=OpenGLES32 -DOPENGL_INCLUDE_DIR="$ROOT/include" -DENABLE_COMPUTE_RENDERER=OFF ;;
    dolphin) cmakebuild dolphin_libretro -DLIBRETRO=ON -DENABLE_NOGUI=OFF -DENABLE_QT=OFF -DENABLE_TESTS=OFF -DENABLE_CLI_TOOL=OFF -DENABLE_LLVM=OFF \
      -DUSE_DISCORD_PRESENCE=OFF -DUSE_UPNP=OFF -DENABLE_ANALYTICS=OFF -DENABLE_AUTOUPDATE=OFF -DUSE_RETRO_ACHIEVEMENTS=OFF -DENCODE_FRAMEDUMPS=OFF ;;
    # Its own builds target API 21 and rely on that C library
    azahar) API=21 cmakebuild azahar_libretro -DENABLE_LIBRETRO=ON -DENABLE_LTO=OFF -DENABLE_BUILTIN_KEYBLOB=OFF ;;
    # Only the renderers under "GPL v2 or later": GLideN64 is v2 only, and angrylion comes without a licence
    parallel_n64) ndkbuild src/parallel_n64 HAVE_GLIDEN64=0 HAVE_GLN64=0 HAVE_RICE=0 HAVE_PARALLEL=0 HAVE_PARALLEL_RSP=0 HAVE_THR_AL=0 ;;
    beetle_vb) ndkbuild src/beetle_vb HAVE_GLES=0 HAVE_VR=0 ;;
    pokemini) ndkbuild src/pokemini ;;
    gw) ndkbuild src/gw/build ;;
    *) echo "unknown core $core"; return 1 ;;
  esac
  [ -f "$built" ] || return 1
  cp "$built" "out/$abi/lib${core}_libretro_android.so"
  if [ "$core" = dolphin ]; then # system files the core reads at run time; themes are for its desktop version
    mkdir -p assets; rm -f assets/dolphin-sys.zip
    python3 - <<'P'
import zipfile, pathlib
root = pathlib.Path('src/dolphin/Data')
with zipfile.ZipFile('assets/dolphin-sys.zip', 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    for f in sorted(p for p in (root / 'Sys').rglob('*') if p.is_file() and 'Themes' not in p.parts):
        z.writestr(zipfile.ZipInfo(str(f.relative_to(root))), f.read_bytes(), zipfile.ZIP_DEFLATED, 9)
P
  fi
  "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "out/$abi/lib${core}_libretro_android.so"
}

case "$1" in
  fetch) shift; fetch "$@"; exit ;;
  tools) mkdir -p build; tools; exit ;;
  cheats) cheats; exit ;;
  all) list=$(pins | awk '$1 != "melonds" {print $1}') ;;
  "") sed -n 2,7p "$ROOT/build.sh"; exit 1 ;;
  *) list=$1 ;;
esac
abi=${2:-arm64-v8a}
for core in $list; do
  log=$ROOT/build/$core-$abi.log; mkdir -p build
  if ( build "$core" "$abi" ) > "$log" 2>&1; then echo "ok: $core $abi $(stat -c%s "out/$abi/lib${core}_libretro_android.so")"
  else echo "FAILED: $core $abi"; grep -nE 'error|Error|undefined' "$log" | head -8; tail -4 "$log"; exit 1; fi
done
