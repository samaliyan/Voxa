#!/usr/bin/env bash
set -uo pipefail
lscpu | grep -iE "model name|flags|^CPU\(s\)" | head -5
sudo apt-get -qq install -y ffmpeg > /dev/null
git clone -q --depth 1 -b v1.9.6 https://github.com/ggml-org/whisper.cpp w
cd w
build() { # name, extra cmake flags
  cmake -S . -B "b-$1" -DCMAKE_BUILD_TYPE=Release -DWHISPER_BUILD_TESTS=OFF $2 > /dev/null
  cmake --build "b-$1" -j "$(nproc)" --target whisper-cli whisper-bench whisper-quantize > /dev/null || echo "build $1 failed"
}
build i8mm "-DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8.6-a+dotprod+fp16+i8mm"
build dotprod "-DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16"
HF=https://huggingface.co/ggerganov/whisper.cpp/resolve/main
for m in large-v3-turbo large-v3-turbo-q5_0 large-v3-turbo-q8_0; do
  curl -sfL --retry 4 -o "m-$m.bin" "$HF/ggml-$m.bin" || echo "download $m failed"
done
./b-i8mm/bin/whisper-quantize m-large-v3-turbo.bin m-large-v3-turbo-q4_0.bin q4_0 > /dev/null 2>&1 || echo "q4_0 failed"
./b-i8mm/bin/whisper-quantize m-large-v3-turbo.bin m-large-v3-turbo-q4_k.bin q4_k > /dev/null 2>&1 || echo "q4_k failed"
./b-i8mm/bin/whisper-quantize m-large-v3-turbo.bin m-large-v3-turbo-q5_k.bin q5_k > /dev/null 2>&1 || echo "q5_k failed"
ls -l m-*.bin
# 66 s of speech: jfk six times
ffmpeg -loglevel error -i samples/jfk.wav -filter_complex "[0][0][0][0][0][0]concat=n=6:v=0:a=1" -ar 16000 -ac 1 long.wav
for b in i8mm dotprod; do
  for m in large-v3-turbo-q5_0 large-v3-turbo-q8_0 large-v3-turbo-q4_0 large-v3-turbo-q4_k large-v3-turbo-q5_k; do
    [ -s "m-$m.bin" ] || continue
    enc=$(./b-$b/bin/whisper-bench -m "m-$m.bin" -t 4 -w 0 2>&1 | grep -E "encode time" | sed 's/.*= *//')
    s=$(date +%s.%N)
    txt=$(./b-$b/bin/whisper-cli -m "m-$m.bin" -t 4 -l en -nt -f long.wav 2>/dev/null | tr '\n' ' ' | cut -c1-160)
    e=$(date +%s.%N)
    printf 'RESULT %-8s %-22s encoder: %-12s 66s audio in %.1fs | %s\n' "$b" "$m" "$enc" "$(echo "$e - $s" | bc)" "$txt"
  done
done
# thread scaling on the recommended model
for t in 2 4 6 8; do
  s=$(date +%s.%N); ./b-i8mm/bin/whisper-cli -m m-large-v3-turbo-q5_0.bin -t $t -l en -nt -f long.wav > /dev/null 2>&1; e=$(date +%s.%N)
  printf 'THREADS %d q5_0 %.1fs\n' $t "$(echo "$e - $s" | bc)"
done
