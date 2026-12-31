package dittocad.github.signin

/** The one page the endpoint shows, once GitHub has what it needs: it holds no script and says to go back to the app. */
internal const val CONNECTED_PAGE = """<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Connected to GitHub</title><style>body{margin:0;min-height:100vh;display:grid;place-items:center;background:#111118;color:#e4e2ea;font:15px/1.5 system-ui,sans-serif;text-align:center}
h1{font-size:21px;font-weight:600;margin:0 0 8px}p{margin:0;color:#c7c5d0}</style></head>
<body><main><h1>Connected to GitHub</h1><p>Go back to the app to carry on.</p></main></body></html>"""
