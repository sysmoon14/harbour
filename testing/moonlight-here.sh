#!/bin/bash
# Builds Moonlight's native half for this computer rather than a TV, so that the tests can stream from a real Sunshine:
#
#   testing/moonlight-here.sh /tmp/here          (needs gcc, a JDK, and the headers for Opus, OpenSSL and Expat)
#   SUNSHINE=127.0.0.1 MOONLIGHT=/tmp/here gradle :app:testDebugUnitTest --tests '*RealPadsTest'
#
# Sunshine wants a screen (Xvfb will do), and "harbour" for its name and password.
set -e
out=$(mkdir -p "${1:?where to put it}" && cd "$1" && pwd)
cd "$(dirname "$0")/../moonlight/src/main/jni/moonlight-core"
java=$(dirname "$(dirname "$(readlink -f "$(which javac)")")")/include

# The two things Android has that this doesn't.
mkdir -p "$out/include/android"
cat > "$out/include/android/log.h" <<'C'
#include <stdarg.h>
#include <stdio.h>
enum { ANDROID_LOG_INFO = 4, ANDROID_LOG_ERROR = 6, ANDROID_LOG_FATAL = 7 };
static inline int __android_log_vprint(int how, const char *tag, const char *format, va_list args) { fprintf(stderr, "%s: ", tag); return vfprintf(stderr, format, args); }
static inline int __android_log_print(int how, const char *tag, const char *format, ...) { va_list a; va_start(a, format); int n = __android_log_vprint(how, tag, format, a); va_end(a); fputc('\n', stderr); return n; }
C
cat > "$out/include/cpu-features.h" <<'C'
enum { ANDROID_CPU_FAMILY_ARM = 1, ANDROID_CPU_FAMILY_X86, ANDROID_CPU_FAMILY_MIPS, ANDROID_CPU_FAMILY_ARM64, ANDROID_CPU_FAMILY_X86_64, ANDROID_CPU_FAMILY_MIPS64 };
enum { ANDROID_CPU_ARM_FEATURE_AES = 1, ANDROID_CPU_ARM64_FEATURE_AES = 1, ANDROID_CPU_X86_FEATURE_AES_NI = 1 };
#define android_getCpuCount() 4
#define android_getCpuFamily() ANDROID_CPU_FAMILY_X86_64
#define android_getCpuFeatures() 1
C

files=$(sed -n '/^LOCAL_SRC_FILES := moonlight-common-c/,/^$/p' Android.mk | sed 's/LOCAL_SRC_FILES := //; s/\\//')
flags=$(sed -n 's/^LOCAL_CFLAGS *[:+]*= *//p' Android.mk)
gcc -shared -fPIC -O2 -w -std=gnu11 -D_GNU_SOURCE $flags -include stddef.h -I"$out/include" -I"$java" -I"$java/linux" -I/usr/include/opus \
    -Imoonlight-common-c/src -Imoonlight-common-c/enet/include -Imoonlight-common-c/nanors -Imoonlight-common-c/nanors/deps/obl -Imini-sps-patcher -Imini-sps-patcher/h264bitstream \
    $files -o "$out/libmoonlight-core.so" -lopus -lssl -lcrypto -lexpat -lpthread -lm
echo "$out/libmoonlight-core.so"
