#!/usr/bin/env bash
# Compile and test vcc-workbench without Gradle (this workspace can't reach Maven).
# Usage: bash scripts/workbench-test-local.sh [TestClassSimpleName ...]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LIB=/opt/gradle/lib
CP="$LIB/gson-2.10.jar:$LIB/junit-4.13.2.jar:$LIB/hamcrest-core-1.3.jar"
OUT="$ROOT/workbench-test-out"
rm -rf "$OUT" && mkdir -p "$OUT/main" "$OUT/test"
mapfile -t MAIN < <(find "$ROOT/vcc-core/src/main/java" "$ROOT/vcc-workbench/src/main/java" -name '*.java' -not -path '*/workbench/win/*')
mapfile -t TEST < <(find "$ROOT/vcc-workbench/src/test/java" -name '*.java' -not -path '*/workbench/win/*')
compile() {
  local out=$1 cp=$2; shift 2
  if ! javac -nowarn --release 21 -encoding UTF-8 -cp "$cp" -d "$out" "$@" > "$OUT/javac.log" 2>&1; then
    grep -v '^Picked up' "$OUT/javac.log"; echo "COMPILE FAILED"; exit 1
  fi
}
compile "$OUT/main" "$CP" "${MAIN[@]}"
[ ${#TEST[@]} -gt 0 ] && compile "$OUT/test" "$CP:$OUT/main" "${TEST[@]}"
if [ $# -gt 0 ]; then
  CLASSES=(); for n in "$@"; do [[ $n == *.* ]] && CLASSES+=("dev.valeria.vcc.workbench.$n") || CLASSES+=("dev.valeria.vcc.workbench.$n"); done
else
  mapfile -t CLASSES < <(cd "$OUT/test" && find . -name '*Test.class' | sed 's#^\./##; s#/#.#g; s#\.class$##' | sort)
fi
java -Djava.awt.headless=true -cp "$CP:$OUT/main:$OUT/test" org.junit.runner.JUnitCore "${CLASSES[@]}" 2>&1 | grep -v '^Picked up'
