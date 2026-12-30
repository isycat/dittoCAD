#!/usr/bin/env bash
# Builds the portable Windows exe in a Linux cloud container, so a desktop PC only downloads, installs and checks it
# (tools/deploy/install-cloud-exe.ps1). The exe is the one deploy-exe.ps1 packs on Windows: the app's jar, a Java runtime
# linked for Windows from Azul's JDK (the build's JDK release, from foojay, on cdn.azul.com) and Portable.cs's stub
# compiled by Mono; wgpu's library is built for Windows with Rust's MinGW target.
#   tools/deploy/cloud-exe.sh             builds HEAD into build/cloud-exe/dittoCAD-<commit>.exe and its .sha256
#   tools/deploy/cloud-exe.sh --publish   then pushes both to the branch exe/<time>-<commit>: <time> the commit's own
#                                         (UTC, yyyymmdd-HHMMSS), <commit> its first 12 hex digits, so the newest
#                                         sorts last; the exe in parts under GitHub's 50 MB file warning
#                                         (dittoCAD-<commit>.exe.part00, part01...), joined in order; only the newest
#                                         three exe/ branches are kept
#   --version <x.y.z>                     the version the exe carries (a release's)
# Prints UNCHANGED and builds nothing when the branch for HEAD, or one whose commit differs from HEAD only in what the
# exe does not ship, is already published; PUBLISHED or BUILT on success. GitHub releases are not used: sessions here
# may not create them.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
publish=0
version=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --publish) publish=1; shift ;;
    --version) version=("-PreleaseVersion=$2"); shift 2 ;;
    *) echo "usage: tools/deploy/cloud-exe.sh [--publish] [--version <x.y.z>]" >&2; exit 2 ;;
  esac
done
say() { echo "cloud-exe: $*"; }

commit=$(git rev-parse HEAD)
short=${commit:0:12}
repo=$(git remote get-url origin | sed -E 's#^(https://github.com/|git@github.com:)##; s#\.git$##')
stamp=$(TZ=UTC git show -s --format=%cd --date=format-local:%Y%m%d-%H%M%S "$commit")
branch="exe/$stamp-$short"
# The exe branches on GitHub, newest first.
published() { git ls-remote origin 'refs/heads/exe/*' | sed 's#.*refs/heads/##' | sort -r; }
if [ "$publish" -eq 1 ]; then
  if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
    say "the worktree has changes: a published exe is built from a commit as it stands"; git status --short; exit 1
  fi
  latest=$(published | head -n 1)
  if [ -n "$latest" ]; then
    if [ "$latest" = "$branch" ]; then say "UNCHANGED $commit: $branch is published"; exit 0; fi
    # As deploy-exe.ps1 decides: web, docs, tools and tests ship nothing in the exe.
    latestCommit=$(git rev-parse -q --verify "${latest##*-}^{commit}" 2>/dev/null || true)
    if [ -n "$latestCommit" ] &&
      ! git diff --name-only "$latestCommit" "$commit" | grep -qvE '^(dittocad-web/|docs/|tools/)|\.md$|/src/(jvmTest|commonTest|test|wasmJsTest|jsTest)/'; then
      say "UNCHANGED nothing-shipped $commit: $latest ships the same"; exit 0
    fi
  fi
fi

# Tools the cross build needs: MinGW's linker for Rust's Windows target, Mono's C# compiler and its .NET reference
# assemblies for the stub.
missing=()
command -v x86_64-w64-mingw32-gcc > /dev/null || missing+=(mingw-w64)
command -v mcs > /dev/null && [ -f /usr/lib/mono/4.5/System.Windows.Forms.dll ] || missing+=(mono-mcs mono-devel)
if [ "${#missing[@]}" -gt 0 ]; then
  [ "$(id -u)" -eq 0 ] || { say "missing ${missing[*]}: apt-get install them"; exit 1; }
  say "installing ${missing[*]}"
  apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq "${missing[@]}" > /dev/null
fi
rustup target add x86_64-pc-windows-gnu > /dev/null 2>&1 || { say "rustup could not add the x86_64-pc-windows-gnu target"; exit 1; }

# The build's JDK release for Linux (the build and jlink) and for Windows (the jmods the runtime is linked from): one
# release, which jlink requires.
major=$(sed -n 's/^jdk = "\(.*\)"/\1/p' gradle/libs.versions.toml)
tools=build/tools/cloud-exe
mkdir -p "$tools"
package() { # <os> <archive type> <libc>: "<java version> <file name>" of Azul's newest JDK for it
  curl -sf "https://api.foojay.io/disco/v3.0/packages?version=$major&distribution=zulu&os=$1&architecture=x64&archive_type=$2&package_type=jdk&latest=available&javafx_bundled=false&lib_c_type=$3" |
    python3 -c 'import json, sys; p = json.load(sys.stdin)["result"][0]; print(p["java_version"], p["filename"])'
}
read -r linuxVersion linuxFile <<< "$(package linux tar.gz glibc)"
read -r windowsVersion windowsFile <<< "$(package windows zip c_std_lib)"
[ "$linuxVersion" = "$windowsVersion" ] || { say "Azul's newest JDK $major differs: Linux $linuxVersion, Windows $windowsVersion"; exit 1; }
fetch() { # <file name>: downloaded once into $tools and unpacked beside it; prints the JDK's folder
  local file=$1 folder="$tools/${1%.tar.gz}"
  folder=${folder%.zip}
  if [ ! -f "$folder/release" ]; then
    curl -sfL -o "$tools/$file" "https://cdn.azul.com/zulu/bin/$file"
    rm -rf "$folder" && mkdir -p "$folder"
    case "$file" in
      *.zip) unzip -q "$tools/$file" -d "$folder.unpacked" ;;
      *) mkdir -p "$folder.unpacked" && tar xzf "$tools/$file" -C "$folder.unpacked" ;;
    esac
    rm -rf "$folder" && mv "$folder.unpacked"/* "$folder" && rmdir "$folder.unpacked" && rm "$tools/$file"
  fi
  realpath "$folder"
}
linuxJdk=$(fetch "$linuxFile")
windowsJdk=$(fetch "$windowsFile")
say "JDK $linuxVersion: $linuxJdk, Windows runtime from $windowsJdk"

say "building $commit"
log=build/cloud-exe.log
./gradlew -I tools/deploy/cloud-maven.init.gradle.kts --console=plain \
  -Porg.gradle.java.installations.paths="$linuxJdk" -Porg.gradle.java.installations.auto-download=false \
  -PtargetOs=windows -PruntimeJdk="$windowsJdk" "${version[@]}" :dittocad-desktop:portableExe > "$log" 2>&1 ||
  { say "BUILD FAILED $commit, log $log"; grep -E '^e: |What went wrong' -A3 "$log" | head -20; exit 1; }
./gradlew --stop > /dev/null 2>&1

out=build/cloud-exe
mkdir -p "$out"
rm -f "$out"/dittoCAD-*.exe "$out"/dittoCAD-*.exe.sha256
exe="$out/dittoCAD-$short.exe"
cp dittocad-desktop/build/portable/dittoCAD.exe "$exe"
# What the exe carries: Portable.cs's trailer and the commit its jar's manifest names.
python3 - "$exe" "$commit" << 'EOF'
import io, struct, sys, zipfile
data = open(sys.argv[1], "rb").read()
trailer = data[-80:]
if trailer[72:] != b"DCADPK01":
    sys.exit("the exe has no app appended")
length = struct.unpack("<q", trailer[64:72])[0]
app = zipfile.ZipFile(io.BytesIO(data[len(data) - 80 - length:len(data) - 80]))
names = app.namelist()
jar = next(n for n in names if n.startswith("app/") and n.endswith(".jar"))
for needed in ("runtime/bin/java.exe", "runtime/bin/jli.dll", "dittoCAD.launch"):
    if needed not in names:
        sys.exit(f"the exe has no {needed}")
if not any(n.startswith("runtime/bin/WGPU-") and n.endswith(".dll") for n in names):
    sys.exit("the exe's runtime has no wgpu library")
manifest = zipfile.ZipFile(io.BytesIO(app.read(jar))).read("META-INF/MANIFEST.MF").decode()
if f"Git-Commit: {sys.argv[2]}" not in manifest:
    sys.exit(f"the exe's jar names another commit: {manifest}")
EOF
(cd "$out" && sha256sum "$(basename "$exe")" > "$(basename "$exe").sha256")
size=$(( $(stat -c %s "$exe") / 1048576 ))
if [ "$publish" -eq 0 ]; then say "BUILT $exe ($size MB) for $commit"; exit 0; fi

# The branch holds one commit with no parent: the parts and the hash, nothing of the repository's history.
parts="$out/parts"
rm -rf "$parts" && mkdir -p "$parts"
split -b 49M -d -a 2 "$exe" "$parts/$(basename "$exe").part"
cp "$exe.sha256" "$parts/"
tree=$(for file in "$parts"/*; do printf '100644 blob %s\t%s\n' "$(git hash-object -w "$file")" "$(basename "$file")"; done | git mktree)
built=$(git -c user.name="cloud-exe" -c user.email="noreply@anthropic.com" commit-tree "$tree" \
  -m "dittoCAD exe for $commit" -m "Built in the cloud by tools/deploy/cloud-exe.sh; join the parts in order.")
git -c push.negotiate=true push -q origin "$built:refs/heads/$branch"
rm -rf "$parts"
published | tail -n +4 | while read -r old; do
  git push -q origin --delete "$old" && say "removed $old"
done
say "PUBLISHED $branch ($size MB): https://github.com/$repo/tree/$branch"
