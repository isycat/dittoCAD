package dittocad.github.signin

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/** A code GitHub sent a person back with, the secret half of the pair the app asked with, and where GitHub sent it. */
@Serializable
data class Code(val code: String, val verifier: String, val redirect: String, val repository: Long? = null)

@Serializable
private class Token(val token: String)

/** What the app needs to open GitHub's pages: the App's public number and its name in GitHub's addresses. */
@Serializable
private class App(val client: String, val slug: String, val home: String)

@Serializable
private class Failure(val reason: String)

/**
 * The endpoint's requests, each the last step of its address under any folder, so it stands behind any domain and any
 * subfolder of it. It keeps nothing between two requests, sets no cookie and writes no code or token anywhere.
 */
class Endpoint(private val settings: Settings, private val gitHub: GitHub) {
    fun serve(port: Int): HttpServer = HttpServer.create(InetSocketAddress(port), 0).apply {
        executor = Executors.newVirtualThreadPerTaskExecutor()
        createContext("/") { exchange -> exchange.use(::answer) }
        start()
    }

    private fun answer(exchange: HttpExchange) {
        val asked = exchange.requestURI.path.substringAfterLast("/github/", "")
        try {
            when ("${exchange.requestMethod} $asked") {
                "GET app" -> exchange.json(App(settings.clientId, settings.slug, settings.returns.first().removeSuffix("callback") + "connected"))
                "GET callback" -> exchange.page(CALLBACK_PAGE)
                "GET connected" -> exchange.page(CONNECTED_PAGE)
                "POST repositories" -> exchange.json(gitHub.repositories(exchange.code()))
                "POST token" -> exchange.code().let { exchange.json(gitHub.access(it, it.repository ?: throw Unreadable())) }
                "POST revoke" -> exchange.asked<Token>().let {
                    gitHub.revoke(it.token)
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

    private class Unreadable : Exception()

    private fun HttpExchange.code(): Code = asked<Code>().also { if (!settings.returnsTo(it.redirect)) throw Unreadable() }

    // A page of another site cannot send this type without asking first, and is never told yes.
    private inline fun <reified T> HttpExchange.asked(): T {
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

    private fun HttpExchange.page(page: Page) {
        responseHeaders["Content-Security-Policy"] =
            "default-src 'none'; style-src 'unsafe-inline'; script-src '${page.scriptHash}'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"
        send(OK, "text/html; charset=utf-8", page.html)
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
        const val BAD_REQUEST = 400
        const val FORBIDDEN = 403
        const val NOT_FOUND = 404
        const val BAD_GATEWAY = 502

        /** More than a code, its pair's secret half and an address together ever take. */
        const val LONGEST = 8192
    }
}
