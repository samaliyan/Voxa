#!/usr/bin/env bash
# Quick compile check of all Java sources against an android.jar, without the Android SDK
# (aapt's R class is replaced by a generated stub). Usage: scripts/compile_check.sh path/to/android.jar
set -euo pipefail
cd "$(dirname "$0")/.."
JAR="$1"
OUT="$(mktemp -d)"
RES=app/src/main/res
mkdir -p "$OUT/gen/io/github/samaliyan/voxa"
python3 - "$RES" > "$OUT/gen/io/github/samaliyan/voxa/R.java" <<'PY'
import os, re, sys
res = sys.argv[1]
types = {}
n = 0x7f010000
def add(t, name):
    global n
    types.setdefault(t, set()).add(name.replace('.', '_'))
for d in os.listdir(res):
    base = d.split('-')[0]
    for f in os.listdir(os.path.join(res, d)):
        p = os.path.join(res, d, f)
        if base == 'values':
            for t, name in re.findall(r'<(style|string|color|dimen|bool|integer)\s+name="([^"]+)"', open(p, encoding='utf-8').read()):
                add(t, name)
        else:
            add(base, os.path.splitext(f)[0])
print("package io.github.samaliyan.voxa;\npublic final class R {")
for t, names in sorted(types.items()):
    print(f"  public static final class {t} {{")
    for x in sorted(names):
        n += 1
        print(f"    public static final int {x} = {n};")
    print("  }")
print("}")
PY
javac -encoding UTF-8 -Xlint:all,-serial,-deprecation -source 17 -target 17 -cp "$JAR" -d "$OUT/classes" \
  "$OUT/gen/io/github/samaliyan/voxa/R.java" app/src/main/java/io/github/samaliyan/voxa/*.java 2>&1 \
  | grep -v "^Picked up" | grep -v "android-all.*\.jar(" | grep -v "warnings, of\|^[0-9]* warnings\|system modules path" || true
echo "compiled: $(find "$OUT/classes" -name '*.class' | wc -l) classes"
