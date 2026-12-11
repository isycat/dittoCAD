#!/usr/bin/env bash
# Run before every push to dev: fails where a submodule HEAD points at is not on its remote, or where it moves a
# submodule back from what origin/dev points at (a stale submodule staged with `git add -A`), or where the kinds of
# element change without a commit naming the model rule (tools/check-model-rules.sh).
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
git fetch -q origin dev
status=0
while read -r _ _ sha path; do
  url=$(git config -f .gitmodules "submodule.$path.url")
  # Only a commit some branch of the remote holds can be fetched by a fresh clone.
  probe=$(mktemp -d)
  git -C "$probe" init -q
  if ! git -C "$probe" fetch -q --depth 1 "$url" "$sha" 2>/dev/null; then
    echo "$path: $sha is not on $url: push it to a branch there first" >&2
    status=1
  fi
  rm -rf "$probe"
  theirs=$(git ls-tree origin/dev "$path" | awk '{print $3}')
  if [ -n "$theirs" ] && [ "$theirs" != "$sha" ] && [ -d "$path/.git" -o -f "$path/.git" ]; then
    if git -C "$path" cat-file -e "$theirs" 2>/dev/null && ! git -C "$path" merge-base --is-ancestor "$theirs" "$sha"; then
      echo "$path: HEAD points at $sha, which does not hold origin/dev's $theirs: run git submodule update after rebasing" >&2
      status=1
    fi
  fi
done < <(git ls-tree -r HEAD | awk '$2 == "commit"')
# A change of the kinds of element names the model rule it complies with.
tools/check-model-rules.sh || status=1
# The backlog is kept with the work, and every report has its task.
python3 tools/backlog/check.py || status=1
exit $status
