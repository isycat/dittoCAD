@file:OptIn(ExperimentalWasmJsInterop::class)

package dittocad.github

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.await
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.js.Promise

/** The page's requests, through the browser's fetch; GitHub's own, and the endpoint's beside the page. */
class BrowserHttp : Http {
    override suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): Answer {
        val answer: Fetched = try {
            fetched(method, url, Json.encodeToString(headers), body).await()
        } catch (away: JsException) {
            throw Unreachable(away)
        }
        return Answer(answer.status, answer.body)
    }
}

private external interface Fetched : JsAny {
    val status: Int
    val body: String
}

@JsFun(
    """(method, url, headers, body) => fetch(url, {
        method, headers: JSON.parse(headers), body: body ?? undefined, credentials: 'omit', cache: 'no-store', referrerPolicy: 'no-referrer',
    }).then(async (answer) => ({ status: answer.status, body: await answer.text() }))""",
)
private external fun fetched(method: String, url: String, headers: String, body: String?): Promise<Fetched>

/**
 * GitHub's pages in a window beside the page, so the page and what is open in it stay. The window comes back to the
 * page's own domain, where it and the page speak on a channel no other domain hears; it is one window throughout.
 */
class BrowserPages : GitHubPages {
    private var window: JsAny? = null

    override suspend fun visit(at: (back: String) -> String): Returned {
        val back = besidePage(CALLBACK)
        return Returned(back, wait(at(back)))
    }

    override suspend fun open(address: String) {
        wait(address)
    }

    override fun done() {
        window?.let(::close)
        window = null
    }

    private suspend fun wait(address: String): Map<String, String> {
        val returned = CompletableDeferred<String>()
        val open = window?.also { goOn(it, address) } ?: opened(address, CHANNEL).also { window = it }
        listen(open) { returned.complete(it) }
        return Json.decodeFromString(returned.await())
    }

    private companion object {
        const val CALLBACK = "github/callback"
        const val CHANNEL = "dittocad-github"
    }
}

/** The address of [path] beside the page, whatever domain and folder it is served from. */
fun besidePage(path: String): String = resolved(path)

@JsFun("(path) => new URL(path, document.baseURI.split(/[?#]/)[0]).href")
private external fun resolved(path: String): String

@JsFun(
    """(address, name) => {
        const channel = new BroadcastChannel(name);
        return { channel, window: window.open(address, name, 'popup,width=960,height=780') };
    }""",
)
private external fun opened(address: String, name: String): JsAny

// A window that came back to this domain goes on by the channel; one still on GitHub's pages, or closed, is opened anew.
@JsFun(
    """(open, address) => {
        open.channel.postMessage('go ' + address);
        if (!open.window || open.window.closed) open.window = window.open(address, open.channel.name, 'popup,width=960,height=780');
    }""",
)
private external fun goOn(open: JsAny, address: String)

@JsFun("(open, on) => { open.channel.onmessage = ({ data }) => { if (typeof data === 'string' && data.startsWith('{')) on(data); }; }")
private external fun listen(open: JsAny, on: (String) -> Unit)

@JsFun("(open) => { open.channel.postMessage('close'); open.channel.close(); open.window?.close(); }")
private external fun close(open: JsAny)

object BrowserRandomness : Randomness {
    override fun bytes(count: Int): ByteArray = Base64.decode(random(count))

    override suspend fun sha256(bytes: ByteArray): ByteArray = Base64.decode(digest(Base64.encode(bytes)).await<JsString>().toString())
}

@JsFun("(count) => btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(count))))")
private external fun random(count: Int): String

@JsFun(
    """(base64) => crypto.subtle.digest('SHA-256', Uint8Array.from(atob(base64), (char) => char.charCodeAt(0)))
        .then((hash) => btoa(String.fromCharCode(...new Uint8Array(hash))))""",
)
private external fun digest(base64: String): Promise<JsString>
