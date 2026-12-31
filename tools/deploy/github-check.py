"""Tries on the real GitHub what signing in to it rests on and its documentation leaves open. Run by the account that owns
the Google Cloud project, once `github-sign-in-setup.py app` has made the app's GitHub App and before anything runs:

    python tools/deploy/github-check.py cad

It opens GitHub in the browser and says what to press there: give the App two repositories, one of them for trying. It
commits nothing (it writes one loose text that no commit holds, to see that it may), prints no token and keeps none, and
ends every token it was given. The last part has you take a repository back, then the whole App.
"""
import base64
import hashlib
import http.server
import json
import secrets
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import webbrowser

SITE, API = "https://github.com", "https://api.github.com"
# A page that asks nothing is through in less; a person takes longer to find a button.
UNASKED = 6.0
FAILED = []


def say(good, what, more=""):
    print(f"{'ok  ' if good else 'NO  ' if good is False else 'told'}  {what}{': ' + str(more) if more != '' else ''}")
    if good is False:
        FAILED.append(what)
    return good


def call(method, address, token=None, body=None, basic=None, form=None):
    """The status and what was answered."""
    headers = {"Accept": "application/json", "User-Agent": "ditto-github-check"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if basic:
        headers["Authorization"] = "Basic " + base64.b64encode(":".join(basic).encode()).decode()
    data = urllib.parse.urlencode(form).encode() if form else json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(urllib.request.Request(address, data, headers, method=method), timeout=30) as answer:
            text = answer.read()
            return answer.status, json.loads(text) if text else {}
    except urllib.error.HTTPError as refused:
        return refused.code, {}


class Checks:
    def __init__(self, client, secret, slug):
        self.client, self.secret, self.slug = client, secret, slug
        self.given = []

    def visit(self):
        """Has the browser pass GitHub: the code it comes back with, and how long that took."""
        state, half, back = secrets.token_urlsafe(24), secrets.token_urlsafe(32), []

        class Page(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                query = dict(urllib.parse.parse_qsl(urllib.parse.urlparse(self.path).query))
                mine = secrets.compare_digest(query.get("state", ""), state)
                if mine:
                    back.append(query)
                self.send_response(200 if mine else 404)
                self.send_header("Content-Type", "text/html")
                self.end_headers()
                self.wfile.write(b"<!DOCTYPE html><title>Back</title><p>Go back to the terminal.")

            def log_message(self, *_):
                """The code is worth access, so no address is logged."""

        server = http.server.HTTPServer(("127.0.0.1", 0), Page)
        returns = f"http://127.0.0.1:{server.server_port}/callback"
        challenge = base64.urlsafe_b64encode(hashlib.sha256(half.encode()).digest()).decode().rstrip("=")
        started = time.monotonic()
        webbrowser.open(f"{SITE}/login/oauth/authorize?" + urllib.parse.urlencode({
            "client_id": self.client, "redirect_uri": returns, "state": state, "code_challenge": challenge,
            "code_challenge_method": "S256"}))
        while not back:
            server.handle_request()
        server.server_close()
        if "code" not in back[0]:
            raise SystemExit(f"GitHub gave no code: {back[0].get('error')}")
        return {"code": back[0]["code"], "code_verifier": half, "redirect_uri": returns}, time.monotonic() - started

    def tokens(self, **asked):
        """What GitHub gives for [asked]: a code, or a renewal."""
        _, given = call("POST", f"{SITE}/login/oauth/access_token",
                        form={"client_id": self.client, "client_secret": self.secret, **asked})
        if "access_token" in given:
            self.given.append(given["access_token"])
        return given

    def renewed(self, given):
        return self.tokens(grant_type="refresh_token", refresh_token=given.get("refresh_token", ""))

    def narrowed(self, token, repository):
        status, made = call("POST", f"{API}/applications/{self.client}/token/scoped", basic=(self.client, self.secret), body={
            "access_token": token, "target_id": repository["owner"]["id"], "repository_ids": [repository["id"]],
            "permissions": {"contents": "write"}})
        if "token" in made:
            self.given.append(made["token"])
        return status, made.get("token")

    def ended(self, token):
        return call("DELETE", f"{API}/applications/{self.client}/token", basic=(self.client, self.secret), body={"access_token": token})[0]

    @staticmethod
    def reached(token):
        """The repositories [token] reaches; null where GitHub takes it no more."""
        status, installed = call("GET", f"{API}/user/installations?per_page=100", token)
        if status != 200:
            return None
        found = []
        for one in installed["installations"]:
            found += call("GET", f"{API}/user/installations/{one['id']}/repositories?per_page=100", token)[1].get("repositories", [])
        return found

    @staticmethod
    def lives(token):
        return call("GET", f"{API}/user", token)[0] == 200

    def run(self):
        print("\nGitHub opens. Press its green button, and look what it asks for: files (contents), nothing else.")
        code, _ = self.visit()
        wide = self.tokens(**code)
        say("refresh_token" in wide and "expires_in" in wide, "a sign-in lasts and is renewed",
            f"{wide.get('expires_in')} s, renewal {wide.get('refresh_token_expires_in')} s")
        if not self.reached(wide["access_token"]):
            webbrowser.open(f"{SITE}/apps/{self.slug}/installations/new")
        input("Tick two repositories on GitHub's page (Only select repositories), save there, then press Enter here. ")
        all_given = self.reached(wide["access_token"])
        if not say(len(all_given or ()) >= 2, "the sign-in from before the ticking reaches what was ticked", len(all_given or ())):
            raise SystemExit("Two repositories are needed: run this again")
        one, other = all_given[:2]
        print(f"      tried with {one['full_name']}, beside {other['full_name']}")

        self.narrow(wide, one, other)

        print("\nGitHub opens again: press nothing, and see whether it asks.")
        code, took = self.visit()
        say(took < UNASKED, "a second visit passes unasked", f"{took:.1f} s")
        self.named_in_the_exchange(code, one)
        self.renewing(wide, one)

        input("\nTake one repository away from the App on GitHub's page that opens, save there, then press Enter. "
              if webbrowser.open(f"{SITE}/apps/{self.slug}/installations/new") else "Take one repository away on GitHub, then press Enter. ")
        left = {repository["id"] for repository in self.reached(self.last["access_token"]) or ()}
        gone = next((repository for repository in (one, other) if repository["id"] not in left), None)
        if say(gone is not None, "a repository taken away is reached no more", gone and gone["full_name"]):
            say(self.narrowed(self.last["access_token"], gone)[1] is None, "and no token is made for it")
        webbrowser.open(f"{SITE}/settings/apps/authorizations")
        input("Revoke the App on GitHub's page that opens (Authorized GitHub Apps), then press Enter. ")
        say(not self.lives(self.last["access_token"]), "revoked on GitHub, the sign-in ends")
        say("access_token" not in self.renewed(self.last), "and is not renewed")

    def narrow(self, wide, one, other):
        status, narrow = self.narrowed(wide["access_token"], one)
        if not say(narrow is not None, "a token for one repository is made of the sign-in", status):
            return
        say([repository["id"] for repository in self.reached(narrow) or ()] == [one["id"]], "it reaches that one alone")
        mine, others = f"{API}/repos/{one['full_name']}", f"{API}/repos/{other['full_name']}"
        say(call("POST", f"{mine}/git/blobs", narrow, {"content": "tried", "encoding": "utf-8"})[0] == 201, "it may write files there")
        say(call("POST", f"{others}/git/blobs", narrow, {"content": "tried", "encoding": "utf-8"})[0] in (403, 404), "and none in the other")
        say(call("GET", f"{mine}/hooks", narrow)[0] in (403, 404), "it may not see the repository's settings")

    def named_in_the_exchange(self, code, one):
        """The other way to a narrow token, which the endpoint does not use: told, whatever comes of it."""
        named = self.tokens(**code, repository_id=one["id"])
        say(None, "repository_id in the exchange reaches", len(self.reached(named.get("access_token")) or ()))
        again = self.renewed(named)
        say(None, "and renewed it reaches", len(self.reached(again["access_token"]) or ()) if "access_token" in again else "nothing, not renewed")

    def renewing(self, wide, one):
        _, narrow = self.narrowed(wide["access_token"], one)
        new = self.renewed(wide)
        if not say("access_token" in new, "the sign-in is renewed"):
            raise SystemExit(1)
        say(None, "the access before it is", "still taken" if self.lives(wide["access_token"]) else "ended")
        say(None, "the one-repository token made of that is", "still taken" if narrow and self.reached(narrow) is not None else "ended")
        say(self.narrowed(new["access_token"], one)[1] is not None, "a new one is made of the renewed sign-in")
        say("access_token" not in self.renewed(wide), "a renewal is taken once")
        say(self.lives(new["access_token"]), "asking twice, as two windows may, leaves the new sign-in alone")

        # Disconnecting ends one sign-in, not those of other computers: that is another sign-in of the same person.
        print("\nGitHub opens once more, as on another computer.")
        code, _ = self.visit()
        self.last = self.tokens(**code)
        say(self.ended(new["access_token"]) == 204, "disconnecting ends the access")
        say("access_token" not in self.renewed(new), "and its renewal with it")
        say(self.lives(self.last["access_token"]), "and leaves another computer's alone")

    def end(self):
        for token in self.given:
            self.ended(token)


def main(app):
    from google_cloud import gcloud, settings
    here, secret = f"--project={settings()['signInProject']}", f"ditto-github-{app}"
    notes = json.loads(gcloud("secrets", "describe", secret, here, "--format=json"))["annotations"]
    checks = Checks(notes["client-id"], gcloud("secrets", "versions", "access", "latest", f"--secret={secret}", here), notes["slug"])
    try:
        checks.run()
    finally:
        checks.end()
    print(f"\n{len(FAILED)} not as it should be" + "".join(f"\n  {what}" for what in FAILED) if FAILED else "\nAll as it should be")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    main(sys.argv[1])
