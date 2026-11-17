#!/usr/bin/env bash
# Run before every push of a kernel change: cuts four public files whose faces close to points, wind and blend, and
# counts the cells the door stop's move ranges take. The files stay out of the repo: name the folder holding
# key-ring-18_9mm.step, cup.step, beer_bottle.step and DCMotorEncoder.step, and the door stop's STEP file.
set -euo pipefail
cuts=${1:?usage: tools/kernel-gate.sh <folder of cut files> <door stop STEP file>}
door=${2:?usage: tools/kernel-gate.sh <folder of cut files> <door stop STEP file>}
cd "$(git rev-parse --show-toplevel)"
./gradlew -q :dittocad-bench:benchInstall
unset JAVA_TOOL_OPTIONS
java=$(cat dittocad-bench/build/bench-install/java.txt)
out=dittocad-bench/build/kernel-gate
mkdir -p "$out"
run() { timeout 600 "$java" -Xmx4g -cp "dittocad-bench/build/bench-install/lib/*" dittocad.bench.BenchmarksKt "$@"; }
status=0
for name in key-ring-18_9mm cup beer_bottle DCMotorEncoder; do
  rm -f "$out/$name.md"
  run "$out/$name.md" stepCut "$cuts/$name.step" 120 "" > "$out/$name.log" 2>&1 || true
  sound=$(grep -o '[0-9]* of [0-9]* cuts sound' "$out/$name.md" 2>/dev/null | head -1 || true)
  if [ -z "$sound" ] || [ "${sound%% *}" != "$(echo "$sound" | awk '{print $3}')" ]; then
    echo "$name: ${sound:-no report}, see $out/$name.log" >&2
    status=1
  else
    echo "$name: $sound"
  fi
done
# The most cells measured are 600,939 and 16,454: face 3 goes in to 6 mm, three trial moves about there are refused and
# each searches 200,313 cells before it says so (two of them and 402,812 before a curved face moved rolled its rounds).
if run "$out/door-stop.md" stepRangeGate "$door" Body10 Body10.face3=650000 Body10.face4=25000 > "$out/door-stop.log" 2>&1; then
  cat "$out/door-stop.md"
else
  echo "door stop move ranges: see $out/door-stop.log" >&2
  status=1
fi
# What a picked face's range leaves behind for the collector, on the bottle's neck: 200,310 cells and 1,230 MB measured,
# 3,900 MB before a moved face's rim was searched for point by point from its neighbour.
if run "$out/bottle-range.md" stepRangeGate "$cuts/beer_bottle.step" "solid 15" "solid 15.face8=250000=1600" > "$out/bottle-range.log" 2>&1; then
  cat "$out/bottle-range.md"
else
  echo "bottle move range: see $out/bottle-range.log" >&2
  status=1
fi
[ "$status" -eq 0 ] && echo "KERNEL GATE OK" || echo "KERNEL GATE FAILED" >&2
exit "$status"
