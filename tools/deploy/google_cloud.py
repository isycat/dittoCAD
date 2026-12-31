"""What the set-up scripts beside this one share: this checkout's hosting settings, the signed-in gcloud, and Hosting."""
import json
import shutil
import subprocess
import urllib.error
import urllib.request
from pathlib import Path

HOSTING = "https://firebasehosting.googleapis.com/v1beta1"


def settings():
    file = Path(__file__).resolve().parents[2] / "hosting.local.properties"
    lines = (line.split("=", 1) for line in file.read_text().splitlines() if "=" in line and not line.startswith("#"))
    return {name.strip(): value.strip() for name, value in lines}


def gcloud(*arguments, check=True, said=None):
    """What gcloud answers; None where it fails and [check] is off. [said] is handed to it unseen, on its input."""
    ran = subprocess.run([shutil.which("gcloud") or "gcloud", *arguments, "--quiet"], capture_output=True, text=True, input=said)
    if check and ran.returncode:
        raise SystemExit(f"gcloud {' '.join(arguments[:3])}: {ran.stderr}")
    return ran.stdout.strip() if not ran.returncode else None


def hosting(project, method, path, body=None, there=()):
    """Hosting's answer to one call; None where it refuses with a status in [there]."""
    request = urllib.request.Request(
        f"{HOSTING}/{path}", None if body is None else json.dumps(body).encode(), method=method,
        headers={"Authorization": f"Bearer {gcloud('auth', 'print-access-token')}", "x-goog-user-project": project,
                 "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(request) as answer:
            return json.load(answer)
    except urllib.error.HTTPError as refused:
        if refused.code in there:
            return None
        raise SystemExit(f"Hosting refused {method} {path}: {refused.read().decode()}") from refused


def add_site(project, site, setting):
    """Adds the Hosting site to the project; one that is there already is fine."""
    if hosting(project, "POST", f"projects/{project}/sites?siteId={site}", {}, there=(409,)) is not None:
        return
    if hosting(project, "GET", f"projects/{project}/sites/{site}", there=(403, 404)) is None:
        raise SystemExit(f"The site's name {site} is taken by another project: say {setting}= in hosting.local.properties")
