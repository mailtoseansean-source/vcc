#!/usr/bin/env bash
# Rough compile check of the Windows-only code with this workspace's Java 21 (preview FFM). The only expected
# error is Win32.readWstr's getString(long, Charset), which is Java 22+ API. Prints every other error.
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT=/tmp/wincheck; rm -rf $OUT; mkdir -p $OUT
bash "$ROOT/scripts/workbench-test-local.sh" NoSuchTest >/dev/null 2>&1 || true
LOG=$OUT/javac.log
javac -nowarn -Xmaxerrs 500 --release 21 --enable-preview -encoding UTF-8 \
  -cp "$ROOT/workbench-test-out/main:/opt/gradle/lib/gson-2.10.jar:/opt/gradle/lib/junit-4.13.2.jar:/opt/gradle/lib/hamcrest-core-1.3.jar:$ROOT/workbench-test-out/test" -d $OUT \
  $(find "$ROOT/vcc-workbench/src/main/java/dev/valeria/vcc/workbench/win" "$ROOT/vcc-workbench/src/test/java/dev/valeria/vcc/workbench/win" -name '*.java') > $LOG 2>&1
OTHER=$(grep -E '\.java:[0-9]+: error' $LOG | grep -v 'Win32.java:[0-9]*: error: cannot find symbol' )
KNOWN=$(grep -c 'getString(0, StandardCharsets.UTF_16LE)' $LOG)
if [ -n "$OTHER" ] || [ "$(grep -cE '\.java:[0-9]+: error' $LOG)" -gt "$KNOWN" ]; then grep -E 'error' -A3 $LOG | grep -v '^Picked'; echo "WINCHECK FAILED"; else echo "WINCHECK CLEAN"; fi
