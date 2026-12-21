#!/usr/bin/env bash
# Checks that a kernel change loses no face move on the cloud STEP files: every move the kept counts say is made
# (tools/face-recount/<file>.tsv, one line `face<TAB>distance<TAB>OK|NO<TAB>milliseconds` a move, each face moved
# 0.05 mm out and in) is made again, and the check fails naming each one the change refuses. Only moves made can be
# lost, so only those are made again, shared out among one JVM a core (as many as memory holds), the longest first, each JVM reading each STEP
# file once: a few minutes, where counting every move of every file takes half an hour or more.
#
#   tools/face-recount.sh [--all] [--jobs N] [STEP file...]
#
# --all counts every move of the files and, when none is lost, writes the kept counts anew: run it when a change makes
# faces move that did not, and commit the counts with it, so they are held from then on. With no files given, the cloud
# set under ${DITTOCAD_CORPUS_DIR:-build/corpus} is counted. Counts of each run are kept under dittocad-bench/build/face-recount/.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
all=0
jobs=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --all) all=1; shift ;;
    --jobs) jobs="$2"; shift 2 ;;
    *) break ;;
  esac
done
files=("$@")
if [ "${#files[@]}" -eq 0 ]; then
  set -- "${DITTOCAD_CORPUS_DIR:-build/corpus}"/cut-bench/*.step "${DITTOCAD_DOOR_STEP:-${DITTOCAD_CORPUS_DIR:-build/corpus}/door-stop.step}"
  for step in "$@"; do [ -f "$step" ] && files+=("$step"); done
fi
[ "${#files[@]}" -gt 0 ] || { echo "usage: tools/face-recount.sh [--all] [--jobs N] <STEP file>..." >&2; exit 2; }
kept=tools/face-recount
out=dittocad-bench/build/face-recount/$(date +%Y%m%d-%H%M%S)
lib="$out/lib"
./gradlew -q :dittocad-bench:benchInstall
# The count runs on a copy of what was built, so building again while it runs changes nothing it reads.
mkdir -p "$lib" && cp dittocad-bench/build/bench-install/lib/* "$lib/"
java=$(cat dittocad-bench/build/bench-install/java.txt)
unset JAVA_TOOL_OPTIONS
# One JVM a core, as many as memory holds: each takes up to about 3.6 GB with its 3 GB heap.
if [ -z "$jobs" ]; then
  fit=$(awk '/MemAvailable/ { print int($2 / 3700000) }' /proc/meminfo 2>/dev/null || echo 1)
  jobs=$(nproc)
  [ "$fit" -lt "$jobs" ] && jobs=$fit
  [ "$jobs" -ge 1 ] || jobs=1
fi

# The plan: `STEP file<TAB>face<TAB>distance<TAB>milliseconds` for each move to make, or a share of every move.
: > "$out/plan.tsv"
for step in "${files[@]}"; do
  counts="$kept/$(basename "$step" | sed 's/\.[^.]*$//; s/ /_/g').tsv"
  if [ "$all" -eq 1 ] && [ -f "$counts" ]; then
    # Every move kept, OK or not, shared out by its time, and one line for the moves of faces the kept counts lack.
    awk -F'\t' -v step="$step" '{ print step "\t" $1 "\t" $2 "\t" $4 }' "$counts" >> "$out/plan.tsv"
    printf '%s\trest\t-\t0\n' "$step" >> "$out/plan.tsv"
  elif [ "$all" -eq 1 ]; then
    for ((i = 0; i < jobs; i++)); do printf '%s\t*\t%s/%s\t0\n' "$step" "$i" "$jobs" >> "$out/plan.tsv"; done
  elif [ -f "$counts" ]; then
    awk -F'\t' -v step="$step" '$3 == "OK" { print step "\t" $1 "\t" $2 "\t" $4 }' "$counts" >> "$out/plan.tsv"
  else
    echo "$(basename "$step"): no kept counts at $counts: count it with --all" >&2
  fi
done
# Each move goes to the JVM with the least to do so far, the longest first, so all finish at about the same time.
sort -t$'\t' -k4,4nr "$out/plan.tsv" | awk -F'\t' -v jobs="$jobs" -v out="$out" '
  { pick = 0; for (j = 1; j < jobs; j++) if (load[j] < load[pick]) pick = j
    load[pick] += ($4 > 0 ? $4 : 1); print $1 "\t" $2 "\t" $3 > (out "/plan." pick ".tsv") }'
# The moves named in all, so a `rest` line counts only those of faces no kept count names.
awk -F'\t' '$2 != "rest" && $2 != "*"' "$out/plan.tsv" > "$out/known.tsv"
for plan in "$out"/plan.*.tsv; do
  share=$(basename "$plan" .tsv | sed 's/^plan\.//')
  timeout 7200 "$java" -Xmx3g -cp "$lib/*" dittocad.bench.FaceMoveCountKt "$out/count.$share.tsv" "$plan" "$out/known.tsv" > "$out/count.$share.log" 2>&1 \
    || echo "count $share stopped early, see $out/count.$share.log" >&2 &
done
wait
rm -rf "$lib"
cat "$out"/count.*.tsv > "$out/counts.tsv" 2>/dev/null || : > "$out/counts.tsv"

status=0
for step in "${files[@]}"; do
  file=$(basename "$step")
  name=$(echo "$file" | sed 's/\.[^.]*$//; s/ /_/g')
  counts="$kept/$name.tsv"
  awk -F'\t' -v file="$file" '$1 == file { print $2 "\t" $3 "\t" $4 "\t" $6 "\t" $5 }' "$out/counts.tsv" | sort > "$out/$name.tsv"
  [ -f "$counts" ] || { echo "$name: $(wc -l < "$out/$name.tsv") moves counted, no kept counts"; continue; }
  # A move kept as made is lost where it is now refused, or was not counted at all, as when a count stopped early.
  lost=$(awk -F'\t' 'NR == FNR { now[$1 "\t" $2] = $3; why[$1 "\t" $2] = $5; next }
    $3 == "OK" && now[$1 "\t" $2] != "OK" { print "  LOST " $1 " " $2 ": " (($1 "\t" $2) in now ? why[$1 "\t" $2] : "not counted") }' \
    "$out/$name.tsv" "$counts")
  moving() { awk -F'\t' '{ seen[$1] = 1; if ($3 == "OK") moved[$1] = 1 } END { print length(moved) "/" length(seen) }' "$1"; }
  if [ "$all" -eq 1 ]; then
    echo "$name: $(moving "$out/$name.tsv") faces move (kept $(moving "$counts"))"
  else
    echo "$name: $(wc -l < "$out/$name.tsv") moves made again (kept $(moving "$counts") faces move)"
  fi
  if [ -n "$lost" ]; then echo "$lost"; status=1; fi
done
if [ "$all" -eq 1 ] && [ "$status" -eq 0 ]; then
  for step in "${files[@]}"; do
    name=$(basename "$step" | sed 's/\.[^.]*$//; s/ /_/g')
    # Times only share the moves out: a move already kept keeps its time, so the file changes only where a count does.
    touch "$kept/$name.tsv"
    awk -F'\t' 'BEGIN { OFS = "\t" } NR == FNR { ms[$1 "\t" $2] = $4; next }
      { print $1, $2, $3, (($1 "\t" $2) in ms ? ms[$1 "\t" $2] : int(($4 + 50) / 100) * 100) }' \
      "$kept/$name.tsv" "$out/$name.tsv" > "$out/$name.kept.tsv"
    mv "$out/$name.kept.tsv" "$kept/$name.tsv"
  done
  echo "Kept counts written to $kept/: commit them with the change."
fi
[ "$status" -eq 0 ] && echo "FACE RECOUNT OK" || echo "FACE RECOUNT FAILED" >&2
exit "$status"
