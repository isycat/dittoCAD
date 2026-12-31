package dittocad.github.signin

import java.security.MessageDigest
import java.util.Base64

/** A page the endpoint answers with, and the hash its one script runs by. */
internal class Page(title: String, line: String, script: String) {
    val scriptHash = "sha256-" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(script.encodeToByteArray()))

    val html = """<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>$title</title><style>body{margin:0;min-height:100vh;display:grid;place-items:center;background:#111118;color:#e4e2ea;font:15px/1.5 system-ui,sans-serif;text-align:center}
h1{font-size:21px;font-weight:600;margin:0 0 8px}p{margin:0;color:#c7c5d0}</style></head>
<body><main><h1>$title</h1><p>$line</p></main><script>$script</script></body></html>"""
}

/** The channel the page GitHub returns to hands its code over on: pages of the same domain alone hear it. */
private const val CHANNEL = "dittocad-github"

/**
 * Hands [back], what this page came with, to the app's own page on the same domain, and does what that says next: opens
 * GitHub's page again for the chosen repository, or closes.
 */
private fun handing(back: String) = "const app = new BroadcastChannel('$CHANNEL');" +
    "app.onmessage = ({ data }) => {" +
    "if (data === 'close') window.close();" +
    "else if (typeof data === 'string' && data.startsWith('go https://github.com/')) location.href = data.slice(3); };" +
    "app.postMessage(JSON.stringify($back));"

/** Where GitHub returns once a person has signed in; the address is cleared at once. */
internal val CALLBACK_PAGE = Page(
    "Connected to GitHub",
    "You can close this window and go back to dittoCAD.",
    "const back = Object.fromEntries(new URLSearchParams(location.search)); history.replaceState(null, '', location.pathname);" + handing("back"),
)

/** Where GitHub sends a person once the App may reach a repository, and a desktop's browser once it has its answer. */
internal val CONNECTED_PAGE = Page("Connected to GitHub", "Go back to dittoCAD to carry on.", handing("{ chosen: 'yes' }"))
