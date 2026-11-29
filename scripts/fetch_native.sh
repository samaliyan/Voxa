#!/usr/bin/env bash
# Fetches what the native build and the app need but the repository does not hold:
#   - whisper.cpp source (speech recognition engine), pinned version
#   - Silero VAD model (finds speech in a recording; bundled in the APK, ~0.9 MB)
# Run once before building (GitHub Actions does it automatically).
set -euo pipefail
cd "$(dirname "$0")/.."
WHISPER_TAG=v1.9.6
VAD_MODEL=ggml-silero-v6.2.0.bin
DIR=app/src/main/cpp/whisper.cpp
if [ ! -f "$DIR/CMakeLists.txt" ] || [ "$(cat "$DIR/.tag" 2>/dev/null)" != "$WHISPER_TAG" ]; then
  rm -rf "$DIR"
  git clone -q --depth 1 -b "$WHISPER_TAG" https://github.com/ggml-org/whisper.cpp "$DIR"
  echo "$WHISPER_TAG" > "$DIR/.tag"
fi
mkdir -p app/src/main/assets/vad
if [ ! -s app/src/main/assets/vad/silero.bin ]; then
  curl -fL --retry 4 -o app/src/main/assets/vad/silero.bin.tmp \
    "https://huggingface.co/ggml-org/whisper-vad/resolve/main/$VAD_MODEL"
  mv app/src/main/assets/vad/silero.bin.tmp app/src/main/assets/vad/silero.bin
fi
ls -l app/src/main/assets/vad/silero.bin
