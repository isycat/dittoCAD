"""Sets up the GitHub sign-in endpoint (dittocad-github-signin): its domain, an app's GitHub App, and the server. Run by
the account that owns the Google Cloud project, signed in to gcloud; each step may be run again.

    python tools/deploy/github-sign-in-setup.py domain       a Hosting site for its domain; prints the DNS records it needs
    python tools/deploy/github-sign-in-setup.py app cad      opens GitHub with the app's GitHub App filled in, for one click
    python tools/deploy/github-sign-in-setup.py service      builds the endpoint, runs it on Cloud Run, points the site at it

hosting.local.properties says where:
    signInAddress=https://<its domain>/   signInProject=<Google project>   signInSite=<Hosting site>
    signInRegion=<Cloud Run region>       europe-west1 where it is not said
    signInApps=cad                        the apps that sign in through it, a folder of the domain each
    signInName.cad=<the GitHub App's name>     signInPages.cad=<each address the app is served at, comma between, / last>

The GitHub App may read and write files (contents) and nothing else. Its secret goes from GitHub's answer into Secret
Manager and is neither shown nor written down; the private key and webhook secret GitHub sends with it are not used and
are dropped. The key that seals who stays signed in is made here and goes there too; the endpoint keeps nothing else, and
a new version of that key's secret, with the old key after a comma, changes it. The endpoint runs as an account of its own that can read these secrets and nothing else.
"""
import base64
import html
import http.server
import json
import secrets
import shutil
import subprocess
import sys
import tempfile
import urllib.parse
import urllib.request
import webbrowser
from pathlib import Path

from google_cloud import add_site, gcloud, hosting, settings

ROOT = Path(__file__).resolve().parents[2]
SERVICE = "ditto-github"
KEPT = settings()
PROJECT, ADDRESS, SITE = KEPT["signInProject"], KEPT["signInAddress"].rstrip("/"), KEPT["signInSite"]
DOMAIN = urllib.parse.urlparse(ADDRESS).hostname
REGION = KEPT.get("signInRegion", "europe-west1")
HERE = f"--project={PROJECT}"
ACCOUNT = f"{SERVICE}@{PROJECT}.iam.gserviceaccount.com"


PASS_KEYS = f"{SERVICE}-pass-keys"


def secret_of(app):
    return f"{SERVICE}-{app}"


def domain():
    gcloud("services", "enable", "firebasehosting.googleapis.com", HERE)
    add_site(PROJECT, SITE, "signInSite")
    domains = f"projects/{PROJECT}/sites/{SITE}/customDomains"
    hosting(PROJECT, "POST", f"{domains}?customDomainId={DOMAIN}", {}, there=(409,))
    known = hosting(PROJECT, "GET", f"{domains}/{DOMAIN}", there=(404,)) or {}
    print(f"{DOMAIN}: {known.get('hostState')}, {known.get('ownershipState')}, certificate {known.get('cert', {}).get('state')}")
    wanted = [known.get("requiredDnsUpdates"), known.get("cert", {}).get("verification", {}).get("dns")]
    records = {
        (record.get("requiredAction", "KEEP"), record["domainName"], record["type"], record["rdata"])
        for updates in wanted if updates
        for side in ("discovered", "desired") for group in updates.get(side, ()) for record in group.get("records", ())
    }
    for record in sorted(records):
        print("  ".join(record))
    if not records:
        print("Hosting has not said its DNS records yet, or needs none: run this again in a minute")


def manifest(app, back):
    """What GitHub is asked to make: a GitHub App any person can give one repository to, with files and nothing else."""
    return {
        "name": KEPT[f"signInName.{app}"],
        "url": KEPT[f"signInPages.{app}"].split(",")[0].strip(),
        "redirect_url": back,
        "callback_urls": [f"{ADDRESS}/{app}/callback", "http://127.0.0.1/callback"],
        "setup_url": f"{ADDRESS}/{app}/connected",
        "setup_on_update": True,
        "request_oauth_on_install": False,
        "public": True,
        "hook_attributes": {"url": f"{ADDRESS}/{app}/unused", "active": False},
        "default_events": [],
        "default_permissions": {"contents": "write", "metadata": "read"},
    }


def code_from_github(app, show=webbrowser.open):
    """Shows GitHub's page for the new GitHub App and waits for the code GitHub comes back with after the click."""
    state, codes = secrets.token_urlsafe(24), []

    class Page(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            asked = urllib.parse.urlparse(self.path)
            query = dict(urllib.parse.parse_qsl(asked.query))
            if asked.path == "/":
                filled = html.escape(json.dumps(manifest(app, f"http://127.0.0.1:{server.server_port}/made")))
                self.answer(f'<form method="post" action="https://github.com/settings/apps/new?state={state}">'
                            f'<input type="hidden" name="manifest" value="{filled}"></form>'
                            "<script>document.forms[0].submit()</script>")
            elif asked.path == "/made" and secrets.compare_digest(query.get("state", ""), state) and query.get("code"):
                codes.append(query["code"])
                self.answer("<p>The GitHub App is made. You can close this tab.</p>")
            else:
                self.send_error(404)

        def answer(self, body):
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.end_headers()
            self.wfile.write(f"<!DOCTYPE html><title>GitHub App</title>{body}".encode())

        def log_message(self, *_):
            """The code is worth the secret for an hour, so no address is logged."""

    server = http.server.HTTPServer(("127.0.0.1", 0), Page)
    print("Press Create GitHub App on the page that opens. It asks for: files (contents) read and write, nothing else.")
    show(f"http://127.0.0.1:{server.server_port}/")
    while not codes:
        server.handle_request()
    server.server_close()
    return codes[0]


def app(name):
    gcloud("services", "enable", "secretmanager.googleapis.com", HERE)
    secret = secret_of(name)
    if gcloud("secrets", "describe", secret, HERE, check=False) is not None:
        raise SystemExit(f"{name} has its GitHub App already ({secret} in Secret Manager)")
    code = urllib.parse.quote(code_from_github(name), safe="")
    request = urllib.request.Request(f"https://api.github.com/app-manifests/{code}/conversions", b"", method="POST",
                                     headers={"Accept": "application/vnd.github+json", "User-Agent": SERVICE})
    with urllib.request.urlopen(request) as answer:
        made = json.load(answer)
    # Its id and its name in GitHub's addresses are no secrets: they are kept as notes on the secret they belong to.
    gcloud("secrets", "create", secret, "--replication-policy=automatic", "--data-file=-",
           f"--set-annotations=client-id={made['client_id']},slug={made['slug']}", HERE, said=made["client_secret"])
    print(f"{made['html_url']} is made, and its secret is in Secret Manager as {secret}")


def allow(secret):
    """Lets the endpoint read [secret]."""
    gcloud("secrets", "add-iam-policy-binding", secret, f"--member=serviceAccount:{ACCOUNT}",
           "--role=roles/secretmanager.secretAccessor", HERE)


def service():
    gcloud("services", "enable", "run.googleapis.com", "cloudbuild.googleapis.com", "artifactregistry.googleapis.com",
           "secretmanager.googleapis.com", "iam.googleapis.com", HERE)
    if gcloud("iam", "service-accounts", "describe", ACCOUNT, HERE, check=False) is None:
        gcloud("iam", "service-accounts", "create", SERVICE, "--display-name=GitHub sign-in endpoint", HERE)
    apps = [name.strip() for name in KEPT["signInApps"].split(",")]
    if gcloud("secrets", "describe", PASS_KEYS, HERE, check=False) is None:
        gcloud("secrets", "create", PASS_KEYS, "--replication-policy=automatic", "--data-file=-", HERE,
               said=base64.b64encode(secrets.token_bytes(32)).decode())
    allow(PASS_KEYS)
    told, hidden = {"ADDRESS": ADDRESS, "APPS": ",".join(apps)}, [f"PASS_KEYS={PASS_KEYS}:latest"]
    for name in apps:
        kept = json.loads(gcloud("secrets", "describe", secret_of(name), HERE, "--format=json"))["annotations"]
        allow(secret_of(name))
        its = name.upper()
        told |= {f"{its}_CLIENT_ID": kept["client-id"], f"{its}_APP_SLUG": kept["slug"], f"{its}_PAGES": KEPT[f"signInPages.{name}"]}
        hidden.append(f"{its}_CLIENT_SECRET={secret_of(name)}:latest")
    gradle = ROOT / ("gradlew.bat" if sys.platform == "win32" else "gradlew")
    subprocess.run([str(gradle), ":dittocad-github-signin:installDist"], cwd=ROOT, check=True)
    with tempfile.TemporaryDirectory() as folder:
        shutil.copytree(ROOT / "dittocad-github-signin/build/install/dittocad-github-signin/lib", Path(folder, "lib"))
        shutil.copy(ROOT / "dittocad-github-signin/Dockerfile", folder)
        gcloud("run", "deploy", SERVICE, f"--source={folder}", f"--region={REGION}", f"--service-account={ACCOUNT}",
               "--allow-unauthenticated", "--min-instances=0", "--max-instances=2", "--memory=512Mi",
               "--set-env-vars=^@^" + "@".join(f"{name}={value}" for name, value in told.items()),
               "--set-secrets=" + ",".join(hidden), HERE)
    version = hosting(PROJECT, "POST", f"sites/{SITE}/versions",
                      {"config": {"rewrites": [{"glob": "**", "run": {"serviceId": SERVICE, "region": REGION}}]}})["name"]
    hosting(PROJECT, "PATCH", f"{version}?updateMask=status", {"status": "FINALIZED"})
    hosting(PROJECT, "POST", f"sites/{SITE}/releases?versionName={version}", {})
    print(f"{SERVICE} runs in {REGION}, and {SITE} hands it every request")
    for name in apps:
        print(f"{ADDRESS}/{name}/ is the address of githubSignIn and of the repository variable SIGN_IN_ADDRESS")


if __name__ == "__main__":
    steps = {"domain": domain, "app": app, "service": service}
    if len(sys.argv) < 2 or sys.argv[1] not in steps or len(sys.argv) != (3 if sys.argv[1] == "app" else 2):
        raise SystemExit(__doc__)
    steps[sys.argv[1]](*sys.argv[2:])
