#!/usr/bin/env python3
"""
Updates dittoCAD from one release to the next off a server of its own that answers as GitHub does, signed with keys of its
own: the updater, as dittoCAD's window runs it (dittocad.desktop.NewVersions), and the next version's own start, which has
to say what it is before it may take the program's place. On Linux, where the program's one file is a script that starts
the app's jar as the portable exe does on Windows.

    tools/deploy/update-check.py <jar of 1.0.0> <jar of 1.1.0> <the desktop module's test classes>

The jars are :dittocad-desktop:fatJar built with -Pdittocad.version=1.0.0 -PreleaseVersion=1.0.0, and the same with 1.1.0.
Checked:
  - For next launch: the new version is run once unseen, says it is dittoCAD 1.1.0, and takes the program's place.
  - Now: the same, then the new version starts by itself on the file that was open.
  - A release signed with another key is not offered, and the program stays as it was.
  - A repository GitHub shows no releases of (a private one): nothing is asked, nothing is said but in the log, at once.
"""
import atexit, base64, hashlib, http.server, json, os, pathlib, re, shutil, subprocess, sys, tempfile, threading, time

old_jar, new_jar, tests = (pathlib.Path(a).resolve() for a in sys.argv[1:4])
OLD, NEW = "1.0.0", "1.1.0"
java = str(pathlib.Path(os.environ["JAVA_HOME"]) / "bin/java") if "JAVA_HOME" in os.environ else "java"
work = pathlib.Path(tempfile.mkdtemp(prefix="dittocad-update-check-")).resolve()
atexit.register(shutil.rmtree, work, True)
pages, asked = {}, []


class GitHub(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        path = self.path.split("?")[0]
        asked.append(path)
        body = pages.get(path.removeprefix("/stored"))
        part = re.fullmatch(r"bytes=(\d+)-(\d+)", self.headers.get("Range") or "")
        status, location = (404, None) if body is None else (200, None)
        if body is not None and path.startswith("/isycat/"):
            status, location, body = 302, "/stored" + path, b""
        elif body is not None and part:
            status, body = 206, body[int(part[1]):int(part[2]) + 1]
        self.send_response(status)
        if location:
            self.send_header("Location", location)
        self.send_header("Content-Length", str(len(body or b"")))
        self.end_headers()
        self.wfile.write(body or b"")

    def log_message(self, *args):
        pass


server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), GitHub)
threading.Thread(target=server.serve_forever, daemon=True).start()
address = f"http://127.0.0.1:{server.server_port}"


def new_key():
    """A key to sign with, as one line (its private half, PKCS#8 in base64, a dot, its public half in hex), and its public half."""
    pem = subprocess.run(["openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout"], check=True, capture_output=True).stdout
    private = subprocess.run(["openssl", "pkcs8", "-topk8", "-nocrypt", "-outform", "DER"], input=pem, check=True, capture_output=True).stdout
    public = subprocess.run(["openssl", "ec", "-pubout", "-outform", "DER"], input=pem, check=True, capture_output=True).stdout[-64:].hex()
    return base64.b64encode(private).decode() + "." + public, public


def sign(folder, public_keys, signing_key):
    """The release's update.json, as the release job signs it: by :dittocad-desktop:signRelease, the key in RELEASE_KEY alone."""
    gradle = ["./gradlew", "-q", *os.environ.get("UPDATE_CHECK_GRADLE_ARGS", "").split(), ":dittocad-desktop:signRelease",
              f"-PreleaseVersion={NEW}", f"-Prelease.dir={folder}", f"-Prelease.publicKeys={','.join(public_keys)}"]
    made = subprocess.run(gradle, env={**os.environ, "RELEASE_KEY": signing_key}, capture_output=True, text=True)
    if made.returncode != 0:
        raise SystemExit(f"signRelease: {made.stdout}{made.stderr}")


def program(at, jar, main):
    """dittoCAD's one file, as the portable exe is on Windows: it names itself to the app, and starts the app's jar."""
    at.write_text(
        "#!/bin/sh\n"
        f'echo "$$ $*" >> "{work}/started.log"\n'
        'export TOOLKIT_SINGLE_FILE="$0"\n'
        f'exec "{java}" -Djava.awt.headless=true -Djpackage.app-path="$0" -cp "{jar}:{tests}" {main} "$@"\n'
    )
    at.chmod(0o755)
    return at


(_, first), (key, second) = new_key(), new_key()
stranger_key, stranger = new_key()
keys = f"{first},{second}"
built = work / "built"
built.mkdir()
old = program(built / "old", old_jar, "dittocad.desktop.UpdateCheckRunKt")
# The new version is the app itself: its own start answers the old version's trial run.
asset = program(built / "dittoCAD-linux-x64", new_jar, "dittocad.desktop.MainKt")


def release(signed_with):
    pages.clear()
    asked.clear()
    signing = work / "signing"
    shutil.rmtree(signing, ignore_errors=True)
    (signing / "linux-x64").mkdir(parents=True)
    shutil.copy2(asset, signing / "linux-x64")
    sign(signing, [first, second if signed_with == key else stranger], signed_with)
    at = f"/isycat/dittoCAD/releases/download/release-{NEW}"
    pages["/repos/isycat/dittoCAD/releases"] = json.dumps([{"tag_name": f"release-{NEW}", "assets": [{"name": "update.json"}]}]).encode()
    pages[f"{at}/update.json"] = (signing / "update.json").read_bytes()
    pages[f"{at}/{asset.name}"] = asset.read_bytes()


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(case, answer, *files):
    place = work / case
    place.mkdir()
    file = shutil.copy2(old, place / "dittoCAD")
    preferences = place / "preferences"
    started = time.time()
    done = subprocess.run([str(file), answer, address, keys, OLD, str(preferences), *map(str, files)], capture_output=True, text=True, timeout=600)
    took = time.time() - started
    print(f"--- {case} ({took:.1f} s, ended {done.returncode})\n{done.stdout}{done.stderr}", flush=True)
    return pathlib.Path(file), done, took


failed = []


def check(what, holds):
    print(("ok   " if holds else "FAIL ") + what, flush=True)
    if not holds:
        failed.append(what)


release(key)
file, done, _ = run("for next launch", "next")
check("for next launch: 1.1.0 was asked about", "asked: 1.1.0" in done.stdout)
check("for next launch: 1.1.0 is in the program's place", sha(file) == sha(asset))
check("for next launch: the one before is kept until the new one runs well", any(".prev" in p.name for p in file.parent.iterdir()))
check("for next launch: the new one said it is dittocad 1.1.0 (its trial run)", done.returncode == 0)

release(key)
opened = work / "open part.dittocad"
opened.write_text("part")
(work / "started.log").write_text("")
file, done, _ = run("now", "now", opened)
check("now: 1.1.0 is in the program's place", sha(file) == sha(asset))
time.sleep(3)
again = [line for line in (work / "started.log").read_text().splitlines() if line.split(" ", 1)[-1] == str(opened)]
check("now: the new version started by itself on the file that was open", bool(again))
for line in again:
    try:
        os.kill(int(line.split()[0]), 9)
    except OSError:
        pass

release(stranger_key)
file, done, _ = run("signed with another key", "next")
check("another key: nothing is asked", "asked: nothing" in done.stdout)
check("another key: the program is as it was", sha(file) == sha(old))
check("another key: nothing was downloaded", not any(asset.name in path for path in asked))

pages.clear()
asked.clear()
file, done, took = run("no releases shown", "none")
check("no releases: nothing is asked", "asked: nothing" in done.stdout and done.returncode == 0)
check("no releases: nothing is said on the error stream", not done.stderr.strip() or all(l.startswith("Picked up") for l in done.stderr.strip().splitlines()))
check("no releases: GitHub was asked once, and answered 404", asked == ["/repos/isycat/dittoCAD/releases"])
check(f"no releases: done at once ({took:.1f} s)", took < 15)

server.shutdown()
print("UPDATE CHECK OK" if not failed else f"UPDATE CHECK FAILED: {len(failed)}")
sys.exit(1 if failed else 0)
