package dittocad.github.signin

import com.sun.net.httpserver.Headers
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
data class Code(val code: String, val verifier: String, val redirect: String)

/**
 * What an app asks with: a [code] where the person was just on GitHub, or else its [pass], which a page on the endpoint's
 * own domain sends as a cookie and never sees; the [repository] meant, and its [token] where that is given back.
 */
@Serializable
private class Asked(val code: Code? = null, val pass: String? = null, val repository: Long? = null, val token: String? = null)

/** The repositories to choose from, and the new pass of an app that keeps it itself. */
@Serializable
private class Offered(val repositories: List<Repository>, val pass: String?)

/** One repository's access, and the pass as it is from now on. */
@Serializable
private class Opened(val token: String, val seconds: Long, val pass: String?)

@Serializable
private class Left(val pass: String?)

/** What the app needs to open GitHub's pages: the GitHub App's public number and name, where GitHub returns, and where a desktop's browser ends. */
@Serializable
private class App(val client: String, val slug: String, val callback: String, val connected: String)

@Serializable
private class Failure(val reason: String, val pass: String? = null)

/** What was asked can't be read, or comes from where nothing may be asked. */
private class Unreadable : Exception()

private operator fun Headers.set(name: String, value: String) = set(name, listOf(value)).let { }

/**
 * The person who asks [exchange], and the pass they hold: a page on the endpoint's own domain as a cookie, which its
 * scripts never see, and any other app as what an answer hands it and it keeps.
 */
private class Holder(private val exchange: HttpExchange, private val settings: Settings, private val passes: Passes) {
    private val byCookie = settings.keepsCookie(exchange.requestHeaders.getFirst("Origin"))

    /** The pass the answer hands an app that keeps it itself; null where it has none from now on, or the cookie holds it. */
    var keeps: String? = null
        private set

    /** The pass [said] names, or its code opens, with access that lasts. Renewed, the old one is worth nothing: they hold the new. */
    fun pass(said: Asked, gitHub: GitHub): Pass {
        val held = held(said)
        val code = said.code ?: return gitHub.lasting(held ?: throw Refused(Reason.SIGN_IN)).also(::hold)
        if (!settings.returnsTo(code.redirect)) throw Unreadable()
        // Who signs in again while others are connected goes on with those too, and the access before is ended.
        val pass = gitHub.signIn(code).copy(repositories = held?.repositories.orEmpty()).also(::hold)
        held?.let { runCatching { gitHub.revoke(it.access) } }
        return pass
    }

    private fun held(said: Asked): Pass? {
        val cookies = exchange.requestHeaders["Cookie"].orEmpty().flatMap { it.split(';') }.map(String::trim)
        val sealed = if (byCookie) cookies.firstOrNull { it.startsWith("$COOKIE=") }?.substringAfter('=') else said.pass
        return sealed?.let { passes.open(it, settings.address) }
    }

    /** Has them hold [pass] from now on, null for none. */
    fun hold(pass: Pass?) {
        val sealed = pass?.let { passes.seal(it, settings.address) }
        if (byCookie) {
            val lasts = if (sealed == null) 0 else LASTS
            exchange.responseHeaders["Set-Cookie"] =
                "$COOKIE=${sealed.orEmpty()}; Path=${settings.path}; Max-Age=$lasts; Secure; HttpOnly; SameSite=Strict"
        } else {
            keeps = sealed
        }
    }

    /** Lets go of the repository [said] names, or of everything where it names none, and of the pass with the last one. */
    fun leave(said: Asked, gitHub: GitHub) {
        val pass = held(said)
        val left = if (said.repository == null) emptyList() else pass?.repositories.orEmpty() - said.repository
        // Let go of here whatever GitHub answers next.
        hold(pass?.copy(repositories = left)?.takeIf { left.isNotEmpty() })
        said.token?.let(gitHub::revoke)
        if (left.isEmpty()) pass?.let { gitHub.revoke(it.access) }
    }

    private companion object {
        /** The one name of a cookie that Firebase Hosting hands on to a server behind it. */
        const val COOKIE = "__session"

        /** As long as GitHub's renewal does, in seconds. */
        const val LASTS = 15_897_600
    }
}

/**
 * The endpoint's requests, `/<app>/<request>`: several apps share it, each with a GitHub App of its own, so none reaches
 * what another was given. It keeps nothing between two requests and writes no code or token anywhere: who stays signed in
 * holds a pass that [passes] sealed, a page on the endpoint's domain as a cookie its scripts can't read.
 */
class Endpoint(private val apps: Map<String, Settings>, private val passes: Passes, private val gitHub: (Settings) -> GitHub = ::GitHub) {
    fun serve(port: Int): HttpServer = HttpServer.create(InetSocketAddress(port), 0).apply {
        executor = Executors.newVirtualThreadPerTaskExecutor()
        createContext("/") { exchange -> exchange.use(::answer) }
        start()
    }

    private fun answer(exchange: HttpExchange) {
        val path = exchange.requestURI.path.removePrefix("/")
        val settings = apps[path.substringBefore('/')] ?: return exchange.send(NOT_FOUND, TEXT, "")
        val asked = path.substringAfter('/', "")
        val holder = Holder(exchange, settings, passes)
        val gitHub = gitHub(settings)
        // The app's own pages alone read an answer, on whichever of its domains.
        exchange.requestHeaders.getFirst("Origin")?.takeIf(settings::asksFrom)?.let {
            exchange.responseHeaders["Access-Control-Allow-Origin"] = it
            exchange.responseHeaders["Access-Control-Allow-Credentials"] = "true"
        }
        exchange.responseHeaders["Vary"] = "Origin"
        try {
            when ("${exchange.requestMethod} $asked") {
                "GET app" -> exchange.json(App(settings.clientId, settings.slug, settings.callback, settings.address + "connected"))
                "GET callback" -> exchange.goBack(settings)
                "GET connected" -> exchange.page(CONNECTED_PAGE)
                "POST repositories" -> exchange.asked(settings).let { said ->
                    val pass = holder.pass(said, gitHub)
                    exchange.json(Offered(gitHub.repositories(pass), holder.keeps))
                }
                "POST token" -> exchange.asked(settings).let { said ->
                    val repository = said.repository ?: throw Unreadable()
                    val pass = holder.pass(said, gitHub)
                    val access = gitHub.access(pass, repository)
                    holder.hold(pass.copy(repositories = (pass.repositories + repository).distinct()))
                    exchange.json(Opened(access.token, access.seconds, holder.keeps))
                }
                "POST leave" -> exchange.asked(settings).let { said ->
                    holder.leave(said, gitHub)
                    exchange.json(Left(holder.keeps))
                }
                "OPTIONS $asked" -> {
                    exchange.responseHeaders["Access-Control-Allow-Headers"] = "content-type"
                    exchange.send(NO_CONTENT, null, "")
                }
                else -> exchange.send(NOT_FOUND, TEXT, "")
            }
        } catch (refused: Refused) {
            exchange.send(
                if (refused.reason ==
                    Reason.GITHUB
                ) {
                    BAD_GATEWAY
                } else {
                    FORBIDDEN
                },
                JSON_TYPE,
                JSON.encodeToString(Failure(refused.reason.name, holder.keeps)),
            )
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

    // A page of another site cannot send this type without asking first, and is told yes for no origin.
    private fun HttpExchange.asked(settings: Settings): Asked {
        val typed = requestHeaders.getFirst("Content-Type")?.substringBefore(';')?.trim() == JSON_TYPE
        val body = if (typed && settings.asksFrom(requestHeaders.getFirst("Origin"))) requestBody.readNBytes(LONGEST + 1) else null
        if (body == null || body.size > LONGEST) throw Unreadable()
        return try {
            JSON.decodeFromString<Asked>(body.decodeToString())
        } catch (_: SerializationException) {
            throw Unreadable()
        }
    }

    private inline fun <reified T> HttpExchange.json(value: T) = send(OK, JSON_TYPE, JSON.encodeToString(value))

    private fun HttpExchange.page(html: String) {
        responseHeaders["Content-Security-Policy"] =
            "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"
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

        /** More than a code or a pass ever takes. */
        const val LONGEST = 16_384
    }
}
