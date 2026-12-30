#!/usr/bin/env bash
# Run before every push to dev (tools/check-submodules.sh runs it): where the commits about to be pushed add, remove or
# rename a stored kind of element (a FeatureDefinition's serial name), one of them must name the model rule it complies
# with on a line of its own, "Model: <name>", from AGENTS.md's model rules. The maintainer approves a change of kinds first.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
base=$(git merge-base HEAD origin/dev)
kinds() {
  python3 - "$1" <<'PY'
import re, subprocess, sys
rev = sys.argv[1]
files = subprocess.run(["git", "ls-tree", "-r", "--name-only", rev, "dittocad-model/src/commonMain/kotlin/dittocad/model/document/"],
                       capture_output=True, text=True, check=True).stdout.split()
kinds = set()
for path in files:
    if not path.endswith(".kt"):
        continue
    text = subprocess.run(["git", "show", f"{rev}:{path}"], capture_output=True, text=True, check=True).stdout
    for match in re.finditer(r'@SerialName\("([^"]+)"\)\s*data (?:class|object) \w+', text):
        rest = text[match.end():match.end() + 3000]
        depth, i = 0, 0
        if rest.startswith("("):
            for i, c in enumerate(rest):
                depth += (c == "(") - (c == ")")
                if depth == 0:
                    break
            rest = rest[i + 1:]
        if re.match(r'\s*:\s*FeatureDefinition\b', rest):
            kinds.add(match.group(1))
print("\n".join(sorted(kinds)))
PY
}
before=$(kinds "$base")
after=$(kinds HEAD)
[ "$before" = "$after" ] && exit 0
rules='things|operations|attributes|links|hierarchy|non-destructive|closed kinds|plain words'
if git log --format=%B "$base..HEAD" | grep -qE "^Model: ($rules)\$"; then
  exit 0
fi
echo "The kinds of element change between $base and HEAD:" >&2
diff <(echo "$before") <(echo "$after") >&2 || true
echo "Name the model rule it complies with in a commit message line, 'Model: <name>' (AGENTS.md, Model rules)," >&2
echo "and only once the owner has approved the change of kinds." >&2
exit 1
