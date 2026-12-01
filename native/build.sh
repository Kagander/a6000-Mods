#!/bin/bash
# Build native/a6kmods (static ARMv7 executable, Android NDK r16b, Rosetta on Apple Silicon).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
NDK=${ANDROID_NDK:-$HOME/Documents/a6k-gba/toolchain/android-ndk-r16b}
TC=$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin
GCC=$NDK/toolchains/arm-linux-androideabi-4.9/prebuilt/darwin-x86_64
API=${API:-14}
X=(); [ "$(uname -m)" = arm64 ] && X=(arch -x86_64)
"${X[@]}" "$TC/clang" -target armv7-none-linux-androideabi -march=armv7-a -mthumb -mfloat-abi=softfp -mfpu=vfpv3-d16 -fno-vectorize -fno-slp-vectorize \
  -gcc-toolchain "$GCC" --sysroot="$NDK/platforms/android-$API/arch-arm" \
  -isystem "$NDK/sysroot/usr/include" -isystem "$NDK/sysroot/usr/include/arm-linux-androideabi" \
  -D__ANDROID_API__=$API -D_FILE_OFFSET_BITS=32 \
  -static -Os -Wall -Wextra -Wno-missing-field-initializers -Werror -o "$here/a6kmods" "$here/a6kmods.c"
cp "$here/a6kmods" "$here/a6kmods.dbg"
"${X[@]}" "$GCC/bin/arm-linux-androideabi-strip" "$here/a6kmods"
# this CPU/kernel has no usable NEON in user space (an Advanced SIMD instruction raised an illegal
# instruction, and Sony's exception monitor then halts the camera): refuse any NEON in the binary
OBJDUMP=${LLVM_OBJDUMP:-$(command -v llvm-objdump || echo /opt/homebrew/opt/llvm/bin/llvm-objdump)}
[ -x "$OBJDUMP" ] || { echo "need llvm-objdump (LLVM_OBJDUMP) for the NEON check" >&2; exit 1; }
if "$OBJDUMP" -d "$here/a6kmods.dbg" | grep -E '\b(vld[1-4]|vst[1-4]|vmov\.i[0-9]|vdup|vmovl|vmovn|vbsl|vtst|vceq|vcge|vcgt|vqadd|vqsub|vpadd|vmlal|vmull)\.|\bq[0-9]{1,2}\b' >&2; then
  echo "NEON instructions in a6kmods" >&2; exit 1
fi
file "$here/a6kmods"; ls -l "$here/a6kmods"

"${X[@]}" "$TC/clang" -target armv7-none-linux-androideabi -march=armv7-a -mthumb -mfloat-abi=softfp -mfpu=vfpv3-d16 -fno-vectorize -fno-slp-vectorize \
  -gcc-toolchain "$GCC" --sysroot="$NDK/platforms/android-$API/arch-arm" \
  -isystem "$NDK/sysroot/usr/include" -isystem "$NDK/sysroot/usr/include/arm-linux-androideabi" \
  -D__ANDROID_API__=$API -shared -fPIC -Os -Wall -Wextra -Werror \
  -o "$here/liba6kshell.so" "$here/shell_jni.c" -ldl
