#!/usr/bin/env bash
# Moves every face of a STEP file's solids that is not a fillet or a chamfer out and in, and writes what each move did
# with what explains a refusal (FaceMoveSweep.kt), shared out among one JVM a core. Each move that runs past the time
# given is stopped and written as OVER. The file stays where it is: owners' files are never copied into the repository.
#
#   tools/face-sweep.sh [--accuracy file|model] [--how drag|shift|alone|offset|step] [--by 0.5,-0.5] [--limit ms] [--jobs N]
#     [--solid part of a name] [--face part of a name] <STEP file> [out folder]
#
# --accuracy file works each solid at the accuracy its file states; model (the default) works it as the kernel does.
# --how step offsets the selected patch with steps at tangent contacts and includes held rounds.
# --how drag (the default) opens the file as the app does, its fillets and chamfers held as elements, and drags each
# face's location along its normal (FaceDragSweep.kt); shift calls the kernel's shift of the face alone, as a drag of
# its location does; alone does so by the direct move only, as a live drag's step, no other way tried; offset moves it along its normal everywhere, as an extension does. The table is <out folder>/sweep.tsv, and <out folder>/summary.txt counts the moves by result and the refusals by cause.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
accuracy=model
how=drag
solid=""
face=""
by=0.5,-0.5
limit=10000
jobs=""
while [ "$#" -gt 1 ]; do
  case "$1" in
    --accuracy) accuracy="$2"; shift 2 ;;
    --by) by="$2"; shift 2 ;;
    --how) how="$2"; shift 2 ;;
    --limit) limit="$2"; shift 2 ;;
    --solid) solid="$2"; shift 2 ;;
    --face) face="$2"; shift 2 ;;
    --jobs) jobs="$2"; shift 2 ;;
    *) break ;;
  esac
done
step="${1:?usage: tools/face-sweep.sh [options, see its head] <STEP file> [out folder]}"
out="${2:-dittocad-bench/build/face-sweep/$(date +%Y%m%d-%H%M%S)}"
./gradlew -q :dittocad-bench:benchInstall
mkdir -p "$out/lib" && cp dittocad-bench/build/bench-install/lib/* "$out/lib/"
java=$(cat dittocad-bench/build/bench-install/java.txt)
unset JAVA_TOOL_OPTIONS
if [ -z "$jobs" ]; then
  fit=$(awk '/MemAvailable/ { print int($2 / 3700000) }' /proc/meminfo 2>/dev/null || echo 1)
  jobs=$(nproc)
  [ "$fit" -lt "$jobs" ] && jobs=$fit
  [ "$jobs" -ge 1 ] || jobs=1
fi
for ((i = 0; i < jobs; i++)); do
  if [ "$how" = drag ]; then
    run=(dittocad.bench.FaceDragSweepKt "$out/part.$i.tsv" "$step" "$i/$jobs" "$by" "$limit" "$solid" "$face")
  else
    run=(dittocad.bench.FaceMoveSweepKt "$out/part.$i.tsv" "$step" "$i/$jobs" "$by" "$limit" "$accuracy" "$how" "$solid" "$face")
  fi
  "$java" -Xmx3g -cp "$out/lib/*" "${run[@]}" \
    > "$out/part.$i.log" 2>&1 || echo "share $i stopped early, see $out/part.$i.log" >&2 &
done
wait
rm -rf "$out/lib"
head -n1 "$out/part.0.tsv" > "$out/sweep.tsv"
why=$(head -n1 "$out/sweep.tsv" | tr '\t' '\n' | grep -n '^why$' | cut -d: -f1)
for part in "$out"/part.*.tsv; do tail -n +2 "$part" >> "$out/sweep.tsv"; done
{
  echo "$(basename "$step"), accuracy $accuracy, $how by $by mm"
  awk -F'\t' 'NR > 1 { n[$5]++; total++ } END { for (r in n) printf "%s %d\n", r, n[r]; printf "total %d\n", total }' "$out/sweep.tsv"
  awk -F'\t' 'NR > 1 && $6 > 1000 { slow++ } NR > 1 && $6 > max { max = $6 } END { printf "over 1 s: %d, longest %d ms\n", slow, max }' "$out/sweep.tsv"
  echo "refusals by cause:"
  awk -F'\t' -v col="$why" 'NR > 1 && $5 == "NO" { why = $col; sub(/; none of the edges it (fillets|chamfers) is there.*/, "", why); gsub(/[0-9][0-9.e-]*/, "#", why); gsub(/"[^"]*"/, "\"\"", why); n[why]++ } END { for (w in n) printf "%6d  %s\n", n[w], w }' "$out/sweep.tsv" | sort -rn
} > "$out/summary.txt"
cat "$out/summary.txt" | head -40
