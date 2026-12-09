#!/bin/bash
# Runs the app's real protocol classes against simulated LG and Samsung TVs.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
JAVA_BIN=${JAVA_BIN:-$(dirname "$(command -v javac)")}
CLS=$HERE/classes
rm -rf "$CLS"; mkdir -p "$CLS"

echo "== compile client + tests (MainActivity needs Android, so it is skipped) =="
"$JAVA_BIN/javac" -encoding UTF-8 -d "$CLS" \
  $(find "$HERE/src" "$HERE/../source/src" -name '*.java' ! -name 'MainActivity.java' ! -name 'DiagActivity.java')

echo "== LG webOS simulation =="
python3 "$HERE/fake_tv.py" lg /tmp/sadektv-lg.json 19100 19101 9 >/tmp/sadektv-lg.srv 2>&1 &
LG=$!
sleep 1.5
"$JAVA_BIN/java" -Dfile.encoding=UTF-8 -cp "$CLS" com.mohamedsadek.tvremote.TestClient lg 127.0.0.1 19100 | tail -3
wait $LG

echo "== LG simulation, old signed manifest blacklisted (webOS 43.00.92+) =="
python3 "$HERE/fake_tv.py" lg /tmp/sadektv-lg403.json 19103 19104 9 reject >/tmp/sadektv-lg403.srv 2>&1 &
LG4=$!
sleep 1.5
"$JAVA_BIN/java" -Dfile.encoding=UTF-8 -cp "$CLS" com.mohamedsadek.tvremote.TestClient lg 127.0.0.1 19103 | tail -3
wait $LG4

echo "== Samsung Tizen simulation =="
python3 "$HERE/fake_tv.py" ss /tmp/sadektv-ss.json 19102 9 >/tmp/sadektv-ss.srv 2>&1 &
SS=$!
sleep 1.5
"$JAVA_BIN/java" -Dfile.encoding=UTF-8 -cp "$CLS" com.mohamedsadek.tvremote.TestClient ss 127.0.0.1 19102 | tail -3
wait $SS

echo "== discovery smoke test (no TV on this network is expected) =="
"$JAVA_BIN/java" -Dfile.encoding=UTF-8 -cp "$CLS" com.mohamedsadek.tvremote.ScanTest 2000

echo "== assertions =="
python3 "$HERE/check.py"
