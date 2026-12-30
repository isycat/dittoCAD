"""Lets this repository's release tags deploy the web app to Firebase Hosting with no key stored, and tells GitHub
where to deploy. Run once by the account that owns the Google Cloud project, signed in to gcloud; running it again
changes nothing that is already there.

    python tools/deploy/release-web-setup.py

The project and the site come from hosting.local.properties, as for `gradlew deployApp`. GitHub's own token for a run
of release.yml on a tag release-<x.y.z> is exchanged for a service account's that holds Firebase Hosting Admin and the
right to have its calls counted against the project, and no other role. The three secrets release.yml reads are set with
GitHub's gh where it is signed in, else printed to be set by hand.
"""
import shutil
import subprocess
import time
from pathlib import Path

# The repository by its number, which no other can take over.
REPOSITORY, REPOSITORY_ID = "isycat/dittoCAD", "1449013855"
POOL, PROVIDER, ACCOUNT = "github", "dittocad-release", "web-release"
ROLES = ("roles/firebasehosting.admin", "roles/serviceusage.serviceUsageConsumer")
CONDITION = (
    f"assertion.repository_id == '{REPOSITORY_ID}' && assertion.ref_type == 'tag' && "
    "assertion.ref.startsWith('refs/tags/release-') && assertion.workflow_ref.contains('/.github/workflows/release.yml@')"
)


def settings():
    file = Path(__file__).resolve().parents[2] / "hosting.local.properties"
    lines = (line.split("=", 1) for line in file.read_text().splitlines() if "=" in line and not line.startswith("#"))
    return {name.strip(): value.strip() for name, value in lines}


def gcloud(*arguments, check=True):
    ran = subprocess.run([shutil.which("gcloud") or "gcloud", *arguments, "--quiet"], capture_output=True, text=True)
    if check and ran.returncode:
        raise SystemExit(f"gcloud {' '.join(arguments[:3])}: {ran.stderr}")
    return ran.stdout.strip() if not ran.returncode else None


def main():
    kept = settings()
    project, site = kept["googleProject"], kept["hostingSite"]
    here = f"--project={project}"
    gcloud("services", "enable", "iam.googleapis.com", "iamcredentials.googleapis.com", "sts.googleapis.com", here)
    member = f"{ACCOUNT}@{project}.iam.gserviceaccount.com"
    if gcloud("iam", "service-accounts", "describe", member, here, check=False) is None:
        gcloud("iam", "service-accounts", "create", ACCOUNT, "--display-name=Web release from GitHub", here)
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
               f"--attribute-condition={CONDITION}")
    number = gcloud("projects", "describe", project, "--format=value(projectNumber)")
    pools = f"projects/{number}/locations/global/workloadIdentityPools/{POOL}"
    gcloud("iam", "service-accounts", "add-iam-policy-binding", member, here, "--role=roles/iam.workloadIdentityUser",
           f"--member=principalSet://iam.googleapis.com/{pools}/attribute.repository_id/{REPOSITORY_ID}")
    secrets = {
        "GCP_WORKLOAD_IDENTITY_PROVIDER": f"{pools}/providers/{PROVIDER}",
        "GCP_SERVICE_ACCOUNT": member,
        "HOSTING_SITE": site,
    }
    gh = shutil.which("gh")
    for name, value in secrets.items():
        done = gh and subprocess.run([gh, "secret", "set", name, "--repo", REPOSITORY], input=value, text=True).returncode == 0
        print(f"{name}: set on GitHub" if done else f"{name}={value}")


main()
