#!/usr/bin/env bash
# The check before a push, run in a cloud container, never on a desktop PC: lint and the JVM tests of the modules this
# branch changed since origin/dev and of every module that depends on them, the Wasm compile of the common ones, and,
# when the kernel's own code changed, the kernel gate and the face recount. Green: push.
#   tools/check.sh                what this branch changed (committed or not)
#   tools/check.sh --full         everything: lint unitTests wasmTests, the desktop snapshot, the optimised site started, the
#                                 kernel gate and the face recount; the daily check of dev, in four Gradle runs (compile
#                                 and lint, the site, JVM tests, V8 tests) with the daemons stopped between them
#   --dry-run shows what it would run; --since <commit> checks what changed since that commit; --workers N sets Gradle's
#   workers (default gradle.properties' two: a 16 GB container ran out of memory at four)
# A change to the build itself checks every module, a moved submodule the modules
# that use it; the V8 tests and the browser link run only for browser code; config/daily-tests.txt runs only with --full.
# The kernel gate's cut files are public (FreeCAD library, CC-BY-3.0) and are fetched into dittocad-bench/build/cut-bench
# once; the door stop is ${DITTOCAD_DOOR_STEP:-${DITTOCAD_CORPUS_DIR:-build/corpus}/door-stop.step}. Ends with tools/check-submodules.sh and
# a count of the work done: Gradle tasks executed and tests run. Exits 0 only when green.
set -uo pipefail
cd "$(git rev-parse --show-toplevel)"
full=0 dry=0 since="" workers=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --full) full=1; shift ;;
    --dry-run) dry=1; shift ;;
    --since) since="$2"; shift 2 ;;
    --workers) workers="$2"; shift 2 ;;
    *) echo "usage: tools/check.sh [--full] [--dry-run] [--since <commit>] [--workers N]" >&2; exit 2 ;;
  esac
done
say() { echo "check: $*"; }

# Every module and the modules it uses, read from its build script's project(":...") references.
declare -A uses
for script in dittocad-*/build.gradle.kts; do
  uses[${script%%/*}]=$(grep -o 'project(":[A-Za-z0-9-]*")' "$script" | sed 's/project(":\(.*\)")/\1/' | sort -u | tr '\n' ' ')
done

kernel=0
stages=()
if [ "$full" -eq 1 ]; then
  # Four Gradle runs, the daemons stopped between them, so the compilers and the tests never hold memory at once: run as
  # one, the Gradle daemon (4 GB), the Kotlin daemon (6 GB), two test JVMs and d8 (4 GB) together ran a 15 GB container
  # out of memory three days running (2026-12-12 to 12-14), and the kernel killed the Gradle daemon. The first run
  # compiles everything and lints; the second builds the optimised site on its own, because Binaryen's wasm-opt beside
  # a full Kotlin daemon ran out of memory too (2026-12-16 and 12-17), and opens it in a headless browser; the third runs
  # the JVM tests and the fourth the V8 tests, both with nothing to compile.
  tasks=(lint :dittocad-desktop:snapshot testClasses jvmTestClasses compileTestDevelopmentExecutableKotlinWasmJs)
  stages=(:dittocad-web:startCheck unitTests wasmTests)
  kernel=1
else
  git fetch -q origin dev
  base=${since:-$(git merge-base HEAD origin/dev)}
  mapfile -t changed < <({ git diff --name-only "$base"; git ls-files --others --exclude-standard; } | sort -u)
  declare -A affected
  if printf '%s\n' "${changed[@]}" | grep -qE '^(build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties|gradle/|config/)'; then
    say "the build itself changed: checking every module"
    for m in "${!uses[@]}"; do affected[$m]=1; done
  else
    for path in "${changed[@]}"; do
      top=${path%%/*}
      case "$top" in
        compose-lib) pattern='libs\.compose\.lib\b' ;;
        kotl) pattern='libs\.kotl\.' ;;
        kool) pattern='de\.fabmax\.kool:' ;;
        *) pattern="" ;;
      esac
      if [ -n "$pattern" ]; then
        for m in "${!uses[@]}"; do grep -qE "$pattern" "$m/build.gradle.kts" && affected[$m]=1; done
      elif [ -n "${uses[$top]+set}" ]; then
        affected[$top]=1
      fi
    done
    # Everything that uses a changed module, however indirectly.
    grew=1
    while [ "$grew" -eq 1 ]; do
      grew=0
      for m in "${!uses[@]}"; do
        [ -n "${affected[$m]+set}" ] && continue
        for dep in ${uses[$m]}; do
          if [ -n "${affected[$dep]+set}" ]; then affected[$m]=1; grew=1; break; fi
        done
      done
    done
  fi
  mapfile -t modules < <(printf '%s\n' "${!affected[@]}" | sort)
  if [ "${#modules[@]}" -eq 0 ] || [ -z "${modules[0]}" ]; then
    say "no module changed: no Gradle check"
    modules=()
  else
    say "modules: ${modules[*]}"
  fi
  web=0
  printf '%s\n' "${changed[@]}" | grep -qE '^(dittocad-web|dittocad-exchange-worker)/|/src/wasmJs' && web=1
  [ "$web" -eq 1 ] && say "browser code changed: its V8 tests and link too"
  printf '%s\n' "${changed[@]}" | grep -qE '^dittocad-kernel/src/(commonMain|jvmMain|wasmJsMain)/' && kernel=1
  tasks=()
  for m in "${modules[@]}"; do
    if [ "$web" -eq 1 ]; then
      tasks+=(":$m:moduleCheck")
    else
      tasks+=(":$m:jvmCheck")
      # Common code that compiles for the JVM can still fail to compile for Wasm (JVM-only calls): compile it there too.
      [ -d "$m/src/commonMain" ] && tasks+=(":$m:compileKotlinWasmJs")
      [ -d "$m/src/commonTest" ] && tasks+=(":$m:compileTestKotlinWasmJs")
    fi
  done
  if [ "$web" -eq 1 ] && [ -n "${affected[dittocad-web]+set}" ]; then tasks+=(:dittocad-web:link); fi
  # The browser app opened: what it is made of changed (its own code, the versions it is built with, compose-lib).
  if printf '%s\n' "${changed[@]}" | grep -qE '^(dittocad-web/|gradle/|compose-lib$|build\.gradle\.kts|settings\.gradle\.kts|tools/cdp/)'; then
    say "the browser app's own code or its libraries changed: it is built and opened in a headless browser"
    stages+=(:dittocad-web:startCheck)
  fi
  [ -n "${affected[dittocad-desktop]+set}" ] && tasks+=(:dittocad-desktop:snapshot)
  [ "${#tasks[@]}" -gt 0 ] && tasks+=(slowestTests)
  [ "${#tasks[@]}" -eq 0 ] && tasks=("${stages[@]}") && stages=()
fi

gradleArgs=(--console=plain --continue)
[ -n "$workers" ] && gradleArgs+=(--max-workers="$workers")
[ "$full" -eq 0 ] && gradleArgs+=(-PlandingCheck)
if [ "$dry" -eq 1 ]; then
  [ "${#tasks[@]}" -gt 0 ] && say "would run ./gradlew ${gradleArgs[*]} ${tasks[*]}"
  for stage in "${stages[@]}"; do say "then, the daemons stopped, ./gradlew ${gradleArgs[*]} $stage"; done
  [ "$kernel" -eq 1 ] && say "would run tools/kernel-gate.sh and tools/face-recount.sh"
  say "would run tools/check-submodules.sh"
  exit 0
fi

# Tests that draw need a GPU adapter: a container without one gets the software one, so they run instead of failing.
if [ "$(uname)" = Linux ] && ! ls /usr/share/vulkan/icd.d/*.json > /dev/null 2>&1 && command -v apt-get > /dev/null; then
  say "installing the software GPU adapter (mesa-vulkan-drivers)"
  { apt-get update -qq && apt-get install -y -qq mesa-vulkan-drivers; } > /dev/null 2>&1 || say "could not install mesa-vulkan-drivers"
fi

status=0
log=build/check.log
mkdir -p build
: > "$log"
started=$(mktemp)
# One Gradle run of [tasks], appended to the log; red unless it ends BUILD SUCCESSFUL.
gradle() {
  local before ran=0
  before=$(wc -l < "$log")
  say "./gradlew ${gradleArgs[*]} $*, log in $log"
  ./gradlew "${gradleArgs[@]}" "$@" >> "$log" 2>&1 || ran=1
  tail -n +"$((before + 1))" "$log" | grep -q '^BUILD SUCCESSFUL' || ran=1
  [ "$ran" -eq 0 ] || { status=1; tail -n +"$((before + 1))" "$log" | grep -A6 'What went wrong'; }
}

# Stops this build's Gradle daemon and the Kotlin daemon it started, freeing their memory before the next run.
stopDaemons() {
  ./gradlew --stop >> "$log" 2>&1
  local daemon='org.jetbrains.kotlin.daemon.KotlinCompileDaemon' tries=0
  pkill -f "$daemon" 2>/dev/null
  while pgrep -f "$daemon" > /dev/null && [ "$tries" -lt 30 ]; do sleep 1; tries=$((tries + 1)); done
  pkill -9 -f "$daemon" 2>/dev/null
}

if [ "${#tasks[@]}" -gt 0 ]; then
  gradle "${tasks[@]}"
  for stage in "${stages[@]}"; do
    stopDaemons
    gradle "$stage"
  done
fi

if [ "$kernel" -eq 1 ]; then
  cuts=dittocad-bench/build/cut-bench
  door=${DITTOCAD_DOOR_STEP:-${DITTOCAD_CORPUS_DIR:-build/corpus}/door-stop.step}
  mkdir -p "$cuts"
  library=https://raw.githubusercontent.com/FreeCAD/FreeCAD-library/master
  for file in "Electrical%20Parts/Motors/DC%20motor/Mabuchi-Encoder/DCMotorEncoder.step" "Generic%20objects/beer_bottle.step" \
    "Generic%20objects/cup.step" "Generic%20objects/key-ring-18_9mm.step"; do
    [ -s "$cuts/${file##*/}" ] || curl -sSfLo "$cuts/${file##*/}" "$library/$file" || { say "could not fetch ${file##*/}"; status=1; }
  done
  if [ -f "$door" ]; then
    say "kernel code changed: kernel gate"
    tools/kernel-gate.sh "$cuts" "$door" > build/kernel-gate.log 2>&1
    cat build/kernel-gate.log >> "$log"
    grep -q 'KERNEL GATE OK' build/kernel-gate.log || { say "KERNEL GATE FAILED, see build/kernel-gate.log"; status=1; }
    say "kernel code changed: face recount"
    tools/face-recount.sh "$cuts"/*.step "$door" > build/face-recount.log 2>&1
    cat build/face-recount.log >> "$log"
    grep -q 'FACE RECOUNT OK' build/face-recount.log || { say "FACE RECOUNT FAILED, see build/face-recount.log"; status=1; }
  else
    say "kernel code changed but $door is missing: kernel gate and face recount not run"
    status=1
  fi
fi

[ "$full" -eq 1 ] || tools/check-submodules.sh || status=1

# The work done, counted: Gradle tasks that ran (not up to date or from the cache) and tests run.
executed=$(grep -cE '^> Task [^ ]+$' "$log" || true)
tests=$(find . -path '*/build/test-results/*' -name '*.xml' -newer "$started" -not -path './kool/*' -not -path './compose-lib/*' -not -path './kotl/*' -print0 2>/dev/null \
  | xargs -0 -r grep -ho '<testcase' | wc -l)
rm -f "$started"
say "work: $executed Gradle tasks executed, $tests tests run"
say "$([ "$status" -eq 0 ] && echo green || echo RED)"
exit "$status"
