@file:OptIn(ExperimentalWasmJsInterop::class)

package dittocad.github

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlin.io.encoding.Base64
import kotlin.js.Promise

/**
 * The page's requests, through the browser's fetch. Those to the sign-in [endpoint] alone take its cookie along, which
 * the page itself never sees.
 */
class BrowserHttp(private val endpoint: String) : Http {
    override suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): Answer {
        val answer: Fetched = try {
            fetched(method, url, Json.encodeToString(headers), body, url.startsWith(endpoint)).await()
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
    """(method, url, headers, body, itself) => fetch(url, {
        method, headers: JSON.parse(headers), body: body ?? undefined, credentials: itself ? 'include' : 'omit', cache: 'no-store', referrerPolicy: 'no-referrer',
    }).then(async (answer) => ({ status: answer.status, body: await answer.text() }))""",
)
private external fun fetched(method: String, url: String, headers: String, body: String?, itself: Boolean): Promise<Fetched>

/**
 * GitHub's pages in a window beside the page, so the page and what is open in it stay. The endpoint sends the window
 * back to the page's own domain, where it tells the page GitHub's answer on a channel no other domain hears.
 */
class BrowserPages : GitHubPages {
    private var window: JsAny? = null

    override suspend fun visit(signIn: SignIn, at: (back: String, page: String?) -> String): Returned {
        val returned = CompletableDeferred<String>()
        go(at(signIn.callback, besidePage(RETURN_PAGE))) { returned.complete(it) }
        return Returned(signIn.callback, Json.decodeFromString(returned.await()))
    }

    override fun open(address: String) = go(address) {}

    override fun done() {
        window?.let(::close)
        window = null
    }

    /** Opens the window at [address], in place of one still open; [on] takes what comes back. */
    private fun go(address: String, on: (String) -> Unit) {
        done()
        window = opened(address, CHANNEL, on) ?: throw NotConnected.Blocked()
    }

    private companion object {
        const val RETURN_PAGE = "github-return.html"
        const val CHANNEL = "dittocad-github"
    }
}

/** The address of [path] beside the page, whatever domain and folder it is served from. */
fun besidePage(path: String): String = resolved(path)

@JsFun("(path) => new URL(path, document.baseURI.split(/[?#]/)[0]).href")
private external fun resolved(path: String): String

// GitHub's pages may cut the window off from this page, so whether it is closed can't be seen, and it is asked to close
// on the channel too.
@JsFun(
    """(address, name, on) => {
        const window = globalThis.open(address, name, 'popup,width=960,height=780');
        if (!window) return null;
        const channel = new BroadcastChannel(name);
        channel.onmessage = ({ data }) => on(data);
        return { window, channel };
    }""",
)
private external fun opened(address: String, name: String, on: (String) -> Unit): JsAny?

@JsFun("({ window, channel }) => { channel.postMessage('close'); channel.close(); window.close(); }")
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

/**
 * Where the browser holds the endpoint's pass itself, only which repositories it is for is kept beside the page. A page
 * on any other domain is handed the pass, and holds it for as long as it is open: the next time GitHub is asked again.
 */
class SignedInBrowser : SignedIn {
    private var held: String? = null

    override suspend fun kept(): String? = held ?: stored(KEPT)

    override suspend fun keep(value: String?) {
        // Another tab may let go of repositories meanwhile, so what is stored is not held as well.
        val handed = value != null && Json.parseToJsonElement(value).jsonObject["pass"].let { it != null && it !is JsonNull }
        held = value.takeIf { handed }
        store(KEPT, value.takeIf { !handed })
    }

    private companion object {
        const val KEPT = "dittocad-github"
    }
}

@JsFun("(key) => localStorage.getItem(key)")
private external fun stored(key: String): String?

@JsFun("(key, value) => value === null || value === undefined ? localStorage.removeItem(key) : localStorage.setItem(key, value)")
private external fun store(key: String, value: String?)
