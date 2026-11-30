#!/usr/bin/env bash
# Builds the speech engine and its JNI bridge for this computer and runs tests/native/NativeTest.java
# on whisper.cpp's sample recording. Needs: cmake, a C++ compiler, a JDK, and network the first time
# (models from huggingface.co). Run scripts/fetch_native.sh first.
set -euo pipefail
export LC_ALL=C.UTF-8
cd "$(dirname "$0")/.."
ROOT=$PWD
B=tests/native/build
M=tests/native/models
mkdir -p "$B" "$M"
JH="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
cmake -S app/src/main/cpp -B "$B/cmake" -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_CXX_FLAGS="-I$JH/include -I$JH/include/linux" > "$B/cmake.log"
cmake --build "$B/cmake" -j "$(nproc)" > "$B/build.log" || { tail -50 "$B/build.log"; exit 1; }
[ -s "$M/ggml-tiny.bin" ] || curl -fL --retry 4 -o "$M/ggml-tiny.bin" \
  https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin
# German speech for the language check, when espeak-ng is installed
DE=""
if command -v espeak-ng > /dev/null; then
  espeak-ng -v de -s 140 -w "$B/de.wav" "Guten Morgen. Heute lernen wir die Zahlen und die Wochentage. Wie heißt du? Ich heiße Anna und ich wohne in Berlin."
  DE="$ROOT/$B/de.wav"
fi
javac -encoding UTF-8 -d "$B/classes" app/src/main/java/io/github/samaliyan/voxa/{Whisper,Resampler}.java tests/native/NativeTest.java
LIB=$(find "$ROOT/$B/cmake" -name libvoxa.so | head -1)
java -Dvoxa.lib="$LIB" -Dstdout.encoding=UTF-8 -cp "$B/classes" io.github.samaliyan.voxa.NativeTest \
  "$ROOT/$B/cmake/bin" "$ROOT/$M/ggml-tiny.bin" "$ROOT/app/src/main/assets/vad/silero.bin" \
  "$ROOT/app/src/main/cpp/whisper.cpp/samples/jfk.wav" $DE
