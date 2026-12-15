#!/usr/bin/env bash
# The edit-and-measure loop of kernel work, in a cloud container, never on the owner's PC: a kernel change compiled
# incrementally and a sample of the face-move corpora's cases made with it, in seconds rather than minutes.
#
#   tools/kernel-loop.sh start <folder of corpus yamls> <folder of STEP files> [heap]
#     (KERNEL_LOOP_JAVA_ARGS: more options for its JVM, as -Dbench.quality=1; KERNEL_LOOP_GRADLE_ARGS: for Gradle)
#   tools/kernel-loop.sh run <sample> <out folder> [lanes] [limit ms]
#   tools/kernel-loop.sh stop
#
# `start` builds once and starts a JVM that is kept running (dittocad.bench.CaseLoopKt): it reads the STEP files and
# parses the corpora once, for every run. `run` compiles what changed since the last run (only the changed files, and
# only the modules whose classes they change), puts the classes compiled again into that JVM in place of the running
# ones, and makes the sample's cases there on lanes side by side, one a processor unless named, writing
# <out folder>/l0/<corpus>/r1.tsv as tools/face-move-corpus.sh's runner writes them. A sample lists cases one a line
# as <corpus>#<case index> in its first column. Where the change adds or takes away a method or a field, which the
# JVM cannot put in place, `run` starts the JVM again and reads the files again before it makes the cases.
#
# Kotlin compiles a multiplatform module whole after any change unless its incremental compilation is let run there
# (kotlin.internal.incremental.enableUnsafeOptimizationsForMultiplatform; KT-62686): the loop lets it, as a change
# to an expect or actual declaration can then leave a stale class. tools/check.sh, before a push, compiles without it.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
home=dittocad-bench/build/kernel-loop
mkdir -p "$home"
gradle=(./gradlew ${KERNEL_LOOP_GRADLE_ARGS:-} -q --console=plain -Pkotlin.internal.incremental.enableUnsafeOptimizationsForMultiplatform=true)
modules=(numbers kernel exchange model constraints code code-kotlin drawing viewport)
folders=$(printf "%s:" "${modules[@]/#/$PWD/dittocad-}" | sed 's#:#/build/classes/kotlin/jvm/main:#g')$PWD/dittocad-bench/build/classes/kotlin/main
port=$(cat "$home/port" 2>/dev/null || echo $((40000 + RANDOM % 20000)))
echo "$port" > "$home/port"

ms() { echo $(( ($(date +%s%N) - $1) / 1000000 )); }

ask() {
  exec 3<>"/dev/tcp/127.0.0.1/$port"
  printf '%s\n' "$1" >&3
  cat <&3
  exec 3>&-
}

alive() { [ -f "$home/pid" ] && kill -0 "$(cat "$home/pid")" 2>/dev/null; }

launch() {
  local since
  since=$(date +%s%N)
  local yamls steps heap javaArgs
  read -r yamls steps heap javaArgs < "$home/args"
  local java jars
  java=$(cat dittocad-bench/build/bench-install/java.txt)
  jars=$(find dittocad-bench/build/bench-install/lib -name '*.jar' ! -name 'dittocad-*' -printf "$PWD/%p:")
  unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
  # shellcheck disable=SC2086
  nohup "$java" "-Xmx$heap" -XX:+UseParallelGC $javaArgs "-javaagent:$home/agent.jar=$folders" -cp "$folders:$jars" \
    dittocad.bench.CaseLoopKt "$port" "$yamls" "$steps" > "$home/jvm.log" 2>&1 &
  echo $! > "$home/pid"
  until (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; do
    alive || { echo "the loop's JVM ended as it started: see $home/jvm.log" >&2; exit 1; }
    sleep 0.1
  done
  exec 3>&- 2>/dev/null || true
  echo "JVM started in $(ms "$since") ms"
}

case "${1:-}" in
  start)
    yamls=$(realpath "${2:?usage: tools/kernel-loop.sh start <folder of corpus yamls> <folder of STEP files> [heap]}")
    steps=$(realpath "${3:?usage: tools/kernel-loop.sh start <folder of corpus yamls> <folder of STEP files> [heap]}")
    echo "$yamls $steps ${4:-6g} ${KERNEL_LOOP_JAVA_ARGS:-}" > "$home/args"
    alive && ask stop > /dev/null || true
    since=$(date +%s%N)
    "${gradle[@]}" :dittocad-bench:classes :dittocad-bench:benchInstall
    echo "built in $(ms "$since") ms"
    python3 -I -c "
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], 'w') as jar:
    jar.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\nPremain-Class: dittocad.bench.ClassReloads\nCan-Redefine-Classes: true\n\n')
" "$home/agent.jar"
    launch
    ;;
  run)
    sample=$(realpath "${2:?usage: tools/kernel-loop.sh run <sample> <out folder> [lanes] [limit ms]}")
    out=$(realpath -m "${3:?usage: tools/kernel-loop.sh run <sample> <out folder> [lanes] [limit ms]}")
    [ -f "$home/args" ] || { echo "start the loop first: tools/kernel-loop.sh start <yamls> <STEP files>" >&2; exit 1; }
    since=$(date +%s%N)
    "${gradle[@]}" :dittocad-bench:classes
    echo "compiled in $(ms "$since") ms"
    alive || launch
    request=$(printf 'run\t%s\t%s\t%s\t%s' "$sample" "$out" "${4:-$(nproc)}" "${5:-10000}")
    since=$(date +%s%N)
    answer=$(ask "$request")
    echo "$answer"
    if grep -q '^restart' <<< "$answer"; then
      while alive; do sleep 0.1; done
      launch
      answer=$(ask "$request")
      echo "$answer"
    fi
    if ! grep -q '^written to' <<< "$answer"; then
      alive || echo "the loop's JVM ended during the run (out of memory? see $home/jvm.log and dmesg): start it again" >&2
      exit 1
    fi
    echo "asked and answered in $(ms "$since") ms"
    ;;
  stop)
    alive && ask stop || echo "not running"
    ;;
  *)
    sed -n '2,19p' "$0" | sed 's/^# \{0,1\}//'
    exit 1
    ;;
esac
