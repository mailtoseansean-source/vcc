#!/usr/bin/env bash
# Rough compile check of the Windows-only code with this workspace's Java 21 (preview FFM). The only expected
# error is Win32.readWstr's getString(long, Charset), which is Java 22+ API.
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT=/tmp/wincheck; rm -rf $OUT; mkdir -p $OUT
bash "$ROOT/scripts/workbench-test-local.sh" NoSuchTest >/dev/null 2>&1 || true
javac -nowarn --release 21 --enable-preview -encoding UTF-8 \
  -cp "$ROOT/workbench-test-out/main:/opt/gradle/lib/gson-2.10.jar:/opt/gradle/lib/junit-4.13.2.jar:$ROOT/workbench-test-out/test" -d $OUT \
  $(find "$ROOT/vcc-workbench/src/main/java/dev/valeria/vcc/workbench/win" "$ROOT/vcc-workbench/src/test/java/dev/valeria/vcc/workbench/win" -name '*.java') 2>&1 \
  | grep -v '^Picked\|^Note' | grep -E 'error' -A2 | grep -v 'getString(0, StandardCharsets.UTF_16LE)' | grep -B1 -A1 'error' | grep -v 'Win32.java:1[0-9][0-9]: error: cannot find symbol' || echo "WINCHECK CLEAN"
