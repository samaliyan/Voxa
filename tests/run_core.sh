#!/usr/bin/env bash
# Runs the pure-Java unit tests (no Android SDK, no network). Exit code != 0 on failure.
set -euo pipefail
export LC_ALL=C.UTF-8
cd "$(dirname "$0")/.."
OUT="$(mktemp -d)"
S=app/src/main/java/io/github/samaliyan/voxa
T=tests/java/io/github/samaliyan/voxa
# all plain-Java classes of the app (those that use nothing from Android or org.json)
javac -encoding UTF-8 -Xlint:all -Werror -d "$OUT" $(grep -L "^import \(android\|androidx\|com\.google\|org\.json\)" "$S"/*.java) "$T"/*.java
for t in "$T"/*Test.java; do
  java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp "$OUT" "io.github.samaliyan.voxa.$(basename "$t" .java)"
done

# online engines' answer parsing: needs org.json (the library Android has built in)
JSON_JAR=tests/native/models/json-20240303.jar
if [ ! -s "$JSON_JAR" ]; then
  mkdir -p tests/native/models
  curl -fsL --retry 3 -o "$JSON_JAR" https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar \
    || curl -fsL --retry 3 -o "$JSON_JAR" https://maven-central.storage-download.googleapis.com/maven2/org/json/json/20240303/json-20240303.jar \
    || rm -f "$JSON_JAR"
fi
if [ -s "$JSON_JAR" ]; then
  OUT2="$(mktemp -d)"
  javac -encoding UTF-8 -Xlint:all,-options,-serial,-deprecation -Werror -cp "$JSON_JAR" -d "$OUT2" "$S"/{Groq,Gemini,Segment}.java tests/json/io/github/samaliyan/voxa/OnlineTest.java
  java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp "$OUT2:$JSON_JAR" io.github.samaliyan.voxa.OnlineTest
elif [ -n "${CI:-}" ]; then
  echo "org.json could not be downloaded"; exit 1
else
  echo "(online tests skipped: org.json not available)"
fi
