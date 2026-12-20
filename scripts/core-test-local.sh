#!/usr/bin/env bash
# Compile and test vcc-core without Gradle (this workspace can't reach Maven).
# Usage: bash scripts/core-test-local.sh [TestClassSimpleName ...]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LIB=/opt/gradle/lib
CP="$LIB/gson-2.10.jar:$LIB/junit-4.13.2.jar:$LIB/hamcrest-core-1.3.jar"
OUT="$ROOT/core-test-out"
rm -rf "$OUT" && mkdir -p "$OUT/main" "$OUT/test"
mapfile -t MAIN < <(find "$ROOT/vcc-core/src/main/java" -name '*.java')
mapfile -t TEST < <(find "$ROOT/vcc-core/src/test/java" -name '*.java')
compile() { # compile <out> <classpath> files...; a compile error fails the whole run
  local out=$1 cp=$2; shift 2
  if ! javac -nowarn --release 21 -encoding UTF-8 -cp "$cp" -d "$out" "$@" > "$OUT/javac.log" 2>&1; then
    grep -v '^Picked up' "$OUT/javac.log"; echo "COMPILE FAILED"; exit 1
  fi
}
[ ${#MAIN[@]} -gt 0 ] && compile "$OUT/main" "$CP" "${MAIN[@]}"
[ ${#TEST[@]} -gt 0 ] && compile "$OUT/test" "$CP:$OUT/main" "${TEST[@]}"
if [ $# -gt 0 ]; then
  CLASSES=()
  for name in "$@"; do
    f=$(find "$OUT/test" -name "$name.class" | head -1)
    [ -n "$f" ] || { echo "no compiled test class $name"; exit 1; }
    CLASSES+=("$(echo "${f#$OUT/test/}" | sed 's#/#.#g; s#\.class$##')")
  done
else
  mapfile -t CLASSES < <(cd "$OUT/test" 2>/dev/null && find . -name '*Test.class' | sed 's#^\./##; s#/#.#g; s#\.class$##' | sort)
fi
java -cp "$CP:$OUT/main:$OUT/test:$ROOT/vcc-core/src/test/resources" org.junit.runner.JUnitCore "${CLASSES[@]}" 2>&1 | grep -v '^Picked up'
