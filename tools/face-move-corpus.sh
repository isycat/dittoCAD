#!/usr/bin/env bash
# Makes again the drags of a face-move corpus (tools/face-move-corpus.md) as the app drags a face, and reports
# per refusal class what is made now, what is still refused where a reference kernel made it, and what a made drag
# changed unlike the reference (FaceMoveCorpusRun.kt, FaceMoveCorpusReport.kt). Fails naming each drag the corpus holds
# as made that is refused now. Shared out among one JVM a core, each JVM opening the STEP file once.
#
#   tools/face-move-corpus.sh [--all] [--write] [--jobs N] [--limit ms] [--resume run folder] <corpus> [STEP file]
#
# Without --all only the representatives run, one a group of drags alike (refusal class, surface, direction, the
# reference's outcome); --all runs every drag. --write writes each drag made now into the corpus as made, so it is held
# from then on. The corpora and their STEP files stay out of the repository: name a corpus by its path, or by its name
# where it is ${DITTOCAD_CORPUS_DIR:-build/corpus}/face-move-corpus/<name>.yaml, and the STEP file by its path, or leave
# it to be found in any matching zip under ${DITTOCAD_CORPUS_DIR:-build/corpus}. Each drag that runs
# past the limit (10 s unless given) is written as over, as is one that runs on long past it without stopping. --resume
# takes the folder of a run that stopped (a long --all run): the cases it wrote are not made again, and its lines are
# joined with this run's.
set -euo pipefail
shopt -s nullglob
cd "$(git rev-parse --show-toplevel)"
which=rep
write=""
jobs=""
limit=10000
resume=()
while [ "$#" -gt 1 ]; do
  case "$1" in
    --all) which=all; shift ;;
    --write) write=write; shift ;;
    --jobs) jobs="$2"; shift 2 ;;
    --limit) limit="$2"; shift 2 ;;
    --resume) resume+=("$2"/part.*.tsv "$2"/done.*.tsv); shift 2 ;;
    *) break ;;
  esac
done
corpus="${1:?usage: tools/face-move-corpus.sh [--all] [--write] [--jobs N] [--limit ms] [--resume run folder] <corpus> [STEP file]}"
[ -f "$corpus" ] || corpus="${DITTOCAD_CORPUS_DIR:-build/corpus}/face-move-corpus/$(basename "$corpus" .yaml).yaml"
[ -f "$corpus" ] || { echo "no corpus $corpus: name its file, or set DITTOCAD_CORPUS_DIR" >&2; exit 2; }
name=$(sed -n 's/^step: "\(.*\)"$/\1/p' "$corpus")
out=dittocad-bench/build/face-move-corpus/$(basename "$corpus" .yaml)-$(date +%Y%m%d-%H%M%S)
mkdir -p "$out"
# The stopped run's lines are kept in this run's folder, so a run resumed again finds them all.
# A line cut short where the run was stopped is left out: that case runs again.
for ((i = 0; i < ${#resume[@]}; i++)); do awk -F'\t' 'NF >= 7' "${resume[$i]}" > "$out/done.$i.tsv"; done
step="${2:-}"
if [ -z "$step" ]; then
  for zip in "${DITTOCAD_CORPUS_DIR:-build/corpus}"/*.zip; do
    if unzip -l "$zip" 2>/dev/null | grep -qF "$name"; then
      unzip -o -q -j "$zip" "*$name" -d dittocad-bench/build/face-move-corpus/steps
      step="dittocad-bench/build/face-move-corpus/steps/$name"
      break
    fi
  done
fi
[ -f "$step" ] || { echo "no STEP file $name: name it after the corpus" >&2; exit 2; }
./gradlew -q :dittocad-bench:benchInstall
# The run reads a copy of what was built, so building again while it runs changes nothing it reads.
mkdir -p "$out/lib" && cp dittocad-bench/build/bench-install/lib/* "$out/lib/"
java=$(cat dittocad-bench/build/bench-install/java.txt)
unset JAVA_TOOL_OPTIONS
# One JVM a core, as many as memory holds: each takes up to about 3.6 GB with its 3 GB heap.
if [ -z "$jobs" ]; then
  fit=$(awk '/MemAvailable/ { print int($2 / 3700000) }' /proc/meminfo 2>/dev/null || echo 1)
  jobs=$(nproc)
  [ "$fit" -lt "$jobs" ] && jobs=$fit
  [ "$jobs" -ge 1 ] || jobs=1
fi
# A share ended by a case that ran on past its limit without stopping (status 3) starts again on the cases it has left.
share() {
  local i=$1 n=0 code
  while :; do
    code=0
    "$java" -Xmx3g -cp "$out/lib/*" dittocad.bench.FaceMoveCorpusRunKt "$out/part.$i.$n.tsv" "$corpus" "$step" "$i/$jobs" "$which" \
      "$limit" "$out"/done.*.tsv "$out"/part."$i".*.tsv > "$out/part.$i.$n.log" 2>&1 || code=$?
    [ "$code" -eq 3 ] || break
    n=$((n + 1))
  done
  [ "$code" -eq 0 ] || echo "share $i stopped early, see $out/part.$i.$n.log" >&2
}
for ((i = 0; i < jobs; i++)); do share "$i" & done
wait
cat "$out"/part.*.tsv "$out"/done.*.tsv > "$out/run.tsv"
"$java" -cp "$out/lib/*" dittocad.bench.FaceMoveCorpusReportKt "$corpus" "$out/run.tsv" "$out/report.md" "$which" $write
rm -rf "$out/lib"
