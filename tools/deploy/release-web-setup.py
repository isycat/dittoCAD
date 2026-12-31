"""Lets this repository's release tags deploy the web app to Firebase Hosting with no key stored, and tells GitHub
where to deploy. Run once by the account that owns the Google Cloud project, signed in to gcloud; running it again
changes nothing that is already there.

    python tools/deploy/release-web-setup.py             a release tag deploys the live site (release.yml)
    python tools/deploy/release-web-setup.py --preview   a push to main deploys the preview site (preview.yml)

The project and the site come from hosting.local.properties, as for `gradlew deployApp`; the preview's site is previewSite=
there, or the live one's name with -preview after it, and is added to the project. GitHub's own token for a run of that
one workflow, on a tag release-<x.y.z> or a push to main, is exchanged for a service account's that holds Firebase
Hosting Admin and the right to have its calls counted against the project, and no other role. The two have an account and
a pool each, so a push to main can never sign in as the release. The three secrets the workflow reads are set with
GitHub's gh where it is signed in, else printed to be set by hand.
"""
import json
import shutil
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

from google_cloud import add_site, gcloud, settings

ROLES = ("roles/firebasehosting.admin", "roles/serviceusage.serviceUsageConsumer")
PREVIEW = "--preview" in sys.argv[1:]
if PREVIEW:
    POOL, PROVIDER, ACCOUNT, SHOWN = "github-preview", "dittocad-preview", "web-preview", "Web preview from GitHub"
    WHEN, WORKFLOW = "assertion.event_name == 'push' && assertion.ref == 'refs/heads/main'", "preview.yml"
    SECRETS = ("PREVIEW_WORKLOAD_IDENTITY_PROVIDER", "PREVIEW_SERVICE_ACCOUNT", "PREVIEW_SITE")
else:
    POOL, PROVIDER, ACCOUNT, SHOWN = "github", "dittocad-release", "web-release", "Web release from GitHub"
    WHEN, WORKFLOW = "assertion.ref_type == 'tag' && assertion.ref.startsWith('refs/tags/release-')", "release.yml"
    SECRETS = ("GCP_WORKLOAD_IDENTITY_PROVIDER", "GCP_SERVICE_ACCOUNT", "HOSTING_SITE")

def repository():
    """This checkout's repository on GitHub: its name, and its number, which no other repository can take over."""
    origin = subprocess.run(["git", "-C", str(Path(__file__).parent), "remote", "get-url", "origin"],
                            capture_output=True, text=True, check=True).stdout.strip()
    name = "/".join(origin.removesuffix(".git").replace(":", "/").split("/")[-2:])
    with urllib.request.urlopen(f"https://api.github.com/repos/{name}") as answer:
        return name, str(json.load(answer)["id"])


def main():
    kept = settings()
    name_on_github, number_on_github = repository()
    condition = (
        f"assertion.repository_id == '{number_on_github}' && {WHEN} && "
        f"assertion.workflow_ref.contains('/.github/workflows/{WORKFLOW}@')"
    )
    project, site = kept["googleProject"], kept["hostingSite"]
    if PREVIEW:
        site = kept.get("previewSite") or f"{site}-preview"
        add_site(project, site, "previewSite")
    here = f"--project={project}"
    gcloud("services", "enable", "iam.googleapis.com", "iamcredentials.googleapis.com", "sts.googleapis.com", here)
    member = f"{ACCOUNT}@{project}.iam.gserviceaccount.com"
    if gcloud("iam", "service-accounts", "describe", member, here, check=False) is None:
        gcloud("iam", "service-accounts", "create", ACCOUNT, f"--display-name={SHOWN}", here)
        time.sleep(10)  # Google takes a moment to know a new account
    for role in ROLES:
        gcloud("projects", "add-iam-policy-binding", project, f"--member=serviceAccount:{member}", f"--role={role}",
               "--condition=None")
    pool = (f"--workload-identity-pool={POOL}", "--location=global", here)
    if gcloud("iam", "workload-identity-pools", "describe", POOL, "--location=global", here, check=False) is None:
        gcloud("iam", "workload-identity-pools", "create", POOL, "--location=global", here)
    if gcloud("iam", "workload-identity-pools", "providers", "describe", PROVIDER, *pool, check=False) is None:
        gcloud("iam", "workload-identity-pools", "providers", "create-oidc", PROVIDER, *pool,
               "--issuer-uri=https://token.actions.githubusercontent.com",
               "--attribute-mapping=google.subject=assertion.sub,attribute.repository_id=assertion.repository_id",
               f"--attribute-condition={condition}")
    number = gcloud("projects", "describe", project, "--format=value(projectNumber)")
    pools = f"projects/{number}/locations/global/workloadIdentityPools/{POOL}"
    gcloud("iam", "service-accounts", "add-iam-policy-binding", member, here, "--role=roles/iam.workloadIdentityUser",
           f"--member=principalSet://iam.googleapis.com/{pools}/attribute.repository_id/{number_on_github}")
    secrets = dict(zip(SECRETS, (f"{pools}/providers/{PROVIDER}", member, site)))
    gh = shutil.which("gh")
    for name, value in secrets.items():
        done = gh and subprocess.run([gh, "secret", "set", name, "--repo", name_on_github], input=value, text=True).returncode == 0
        print(f"{name}: set on GitHub" if done else f"{name}={value}")


main()
