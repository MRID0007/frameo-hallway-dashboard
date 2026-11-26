#!/bin/bash
# The precinct's traffic and people, run on a desk instead of the frame (see Harness.java for what it reports).
#   tools/sim/run.sh [minutes] [period 0-4] [x]
set -e
HERE="$(cd "$(dirname "$0")" && pwd)"; PROJ="$(cd "$HERE/../.." && pwd)"; OUT="$PROJ/build/sim"
J="${JAVA_HOME:+$JAVA_HOME/bin/}"
rm -rf "$OUT/classes"; mkdir -p "$OUT/classes"
"${J}javac" -nowarn -d "$OUT/classes" -cp "$HERE/lib/json.jar" $(find "$HERE/stub" -name '*.java') \
  "$PROJ/src/com/example/hallwayframe/Board.java" "$PROJ/src/com/example/hallwayframe/Town.java" "$HERE/Harness.java"
[ "$1" = "--compile-only" ] && exit 0
"${J}java" -cp "$OUT/classes:$HERE/lib/json.jar" com.example.hallwayframe.Harness "$PROJ/assets" "${1:-30}" $2 $3
