package dittocad.github.signin

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.Executors

/** A code GitHub sent a person back with, the secret half of the pair the app asked with, and where GitHub sent it. */
@Serializable
data class Code(val code: String, val verifier: String, val redirect: String, val repository: Long? = null)

@Serializable
private class Token(val token: String)

/** What the app needs to open GitHub's pages: the GitHub App's public number and name, where GitHub returns, and where a desktop's browser ends. */
@Serializable
private class App(val client: String, val slug: String, val callback: String, val connected: String)

@Serializable
private class Failure(val reason: String)

/**
 * The endpoint's requests, `/<app>/<request>`: several apps share it, each with a GitHub App of its own, so none reaches
 * what another was given. It keeps nothing between two requests, sets no cookie and writes no code or token anywhere.
 */
class Endpoint(private val apps: Map<String, Settings>, private val gitHub: (Settings) -> GitHub = ::GitHub) {
    fun serve(port: Int): HttpServer = HttpServer.create(InetSocketAddress(port), 0).apply {
        executor = Executors.newVirtualThreadPerTaskExecutor()
        createContext("/") { exchange -> exchange.use(::answer) }
        start()
    }

    private fun answer(exchange: HttpExchange) {
        val path = exchange.requestURI.path.removePrefix("/")
        val settings = apps[path.substringBefore('/')] ?: return exchange.send(NOT_FOUND, TEXT, "")
        val asked = path.substringAfter('/', "")
        val gitHub = gitHub(settings)
        // The app's own pages alone read an answer, on whichever of its domains.
        exchange.requestHeaders.getFirst("Origin")?.takeIf(settings::asksFrom)?.let { exchange.responseHeaders["Access-Control-Allow-Origin"] = it }
        exchange.responseHeaders["Vary"] = "Origin"
        try {
            when ("${exchange.requestMethod} $asked") {
                "GET app" -> exchange.json(App(settings.clientId, settings.slug, settings.callback, settings.address + "connected"))
                "GET callback" -> exchange.goBack(settings)
                "GET connected" -> exchange.page(CONNECTED_PAGE)
                "POST repositories" -> exchange.json(gitHub.repositories(exchange.code(settings)))
                "POST token" -> exchange.code(settings).let { exchange.json(gitHub.access(it, it.repository ?: throw Unreadable())) }
                "POST revoke" -> exchange.asked<Token>(settings).let {
                    gitHub.revoke(it.token)
                    exchange.send(NO_CONTENT, null, "")
                }
                "OPTIONS $asked" -> {
                    exchange.responseHeaders["Access-Control-Allow-Headers"] = "content-type"
                    exchange.send(NO_CONTENT, null, "")
                }
                else -> exchange.send(NOT_FOUND, TEXT, "")
            }
        } catch (refused: Refused) {
            exchange.send(if (refused.reason == Reason.GITHUB) BAD_GATEWAY else FORBIDDEN, JSON_TYPE, JSON.encodeToString(Failure(refused.reason.name)))
        } catch (_: Unreadable) {
            exchange.send(BAD_REQUEST, TEXT, "")
        }
    }

    /** Sends the person on to the app's page they came from, with what GitHub sent them back with. */
    private fun HttpExchange.goBack(settings: Settings) {
        val query = requestURI.rawQuery.orEmpty()
        val state = query.split('&').firstOrNull { it.startsWith("state=") }?.substringAfter('=')
        val page = settings.pageIn(state?.let { URLDecoder.decode(it, Charsets.UTF_8) }) ?: throw Unreadable()
        responseHeaders["Location"] = "$page?$query"
        send(FOUND, null, "")
    }

    private class Unreadable : Exception()

    private fun HttpExchange.code(settings: Settings): Code = asked<Code>(settings).also { if (!settings.returnsTo(it.redirect)) throw Unreadable() }

    // A page of another site cannot send this type without asking first, and is told yes for no origin.
    private inline fun <reified T> HttpExchange.asked(settings: Settings): T {
        val typed = requestHeaders.getFirst("Content-Type")?.substringBefore(';')?.trim() == JSON_TYPE
        if (!typed || !settings.asksFrom(requestHeaders.getFirst("Origin"))) throw Unreadable()
        val body = requestBody.readNBytes(LONGEST + 1)
        if (body.size > LONGEST) throw Unreadable()
        return try {
            JSON.decodeFromString<T>(body.decodeToString())
        } catch (_: SerializationException) {
            throw Unreadable()
        }
    }

    private inline fun <reified T> HttpExchange.json(value: T) = send(OK, JSON_TYPE, JSON.encodeToString(value))

    private fun HttpExchange.page(html: String) {
        responseHeaders["Content-Security-Policy"] = "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"
        send(OK, "text/html; charset=utf-8", html)
    }

    private fun HttpExchange.send(status: Int, type: String?, body: String) {
        type?.let { responseHeaders["Content-Type"] = it }
        responseHeaders["Cache-Control"] = "no-store"
        responseHeaders["Referrer-Policy"] = "no-referrer"
        responseHeaders["X-Content-Type-Options"] = "nosniff"
        responseHeaders["X-Robots-Tag"] = "noindex"
        val bytes = body.encodeToByteArray()
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.write(bytes)
    }

    private operator fun com.sun.net.httpserver.Headers.set(name: String, value: String) = set(name, listOf(value)).let { }

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
        const val JSON_TYPE = "application/json"
        const val TEXT = "text/plain"
        const val OK = 200
        const val NO_CONTENT = 204
        const val FOUND = 302
        const val BAD_REQUEST = 400
        const val FORBIDDEN = 403
        const val NOT_FOUND = 404
        const val BAD_GATEWAY = 502

        /** More than a code, its pair's secret half and an address together ever take. */
        const val LONGEST = 8192
    }
}
