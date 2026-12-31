package dittocad.github.signin

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** The endpoint asked over HTTP as the app asks it, with a stand-in for GitHub that answers as its documentation says. */
class EndpointTest {
    /** What the stand-in was asked, as `METHOD path body`. */
    private val asked = CopyOnWriteArrayList<String>()

    /** The repositories the App was given, and whether GitHub ignores the wish for one of them. */
    private var given = listOf(7L, 8L)
    private var ignoresTheWish = false

    private val gitHub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val body = exchange.requestBody.readAllBytes().decodeToString()
            asked += "${exchange.requestMethod} ${exchange.requestURI.path} $body"
            val token = exchange.requestHeaders.getFirst("Authorization")?.removePrefix("Bearer ").orEmpty()
            val reached = token.removePrefix("only-").toLongOrNull()?.let(::listOf) ?: given
            val answer = when {
                exchange.requestURI.path == "/login/oauth/access_token" -> {
                    val only = Regex("repository_id=(\\d+)").find(body)?.groupValues?.get(1)?.toLong()?.takeIf { it in given && !ignoresTheWish }
                    if ("code=good" !in body) """{"error":"bad_verification_code"}"""
                    else """{"access_token":"${only?.let { "only-$it" } ?: "wide"}","expires_in":28800,"refresh_token":"renewal","token_type":"bearer"}"""
                }
                exchange.requestURI.path == "/user/installations" -> """{"total_count":1,"installations":[{"id":3}]}"""
                exchange.requestURI.path == "/user/installations/3/repositories" ->
                    """{"repositories":[${reached.joinToString { """{"id":$it,"full_name":"somebody/part-$it","default_branch":"main","private":true}""" }}]}"""
                else -> ""
            }
            exchange.sendResponseHeaders(if (exchange.requestMethod == "DELETE") 204 else 200, if (answer.isEmpty()) -1 else answer.length.toLong())
            exchange.responseBody.use { if (answer.isNotEmpty()) it.write(answer.toByteArray()) }
        }
        start()
    }
    private val settings = Settings("client", "app-secret", "app", listOf("https://one.example/cad/github/callback", "https://two.example/github/callback"))
    private val at = "http://127.0.0.1:${gitHub.address.port}"
    private val endpoint = Endpoint(settings, GitHub(settings, site = at, api = at)).serve(0)

    @AfterTest
    fun stop() {
        endpoint.stop(0)
        gitHub.stop(0)
    }

    private fun ask(path: String, body: String? = null, origin: String? = null, type: String = "application/json"): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${endpoint.address.port}$path"))
        body?.let { request.header("Content-Type", type).POST(HttpRequest.BodyPublishers.ofString(it)) }
        origin?.let { request.header("Origin", it) }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun code(repository: Long? = null, code: String = "good", redirect: String = "https://one.example/cad/github/callback") =
        """{"code":"$code","verifier":"half","redirect":"$redirect"${repository?.let { ""","repository":$it""" }.orEmpty()}}"""

    private fun tookBack(token: String) = asked.any { it.startsWith("DELETE /applications/client/token") && token in it }

    @Test
    fun `a token reaches the chosen repository alone and comes without its renewal`() {
        val answer = ask("/cad/github/token", code(repository = 7))
        assertEquals("""{"token":"only-7","seconds":28800}""", answer.body())
        assertEquals("no-store", answer.headers().firstValue("Cache-Control").get())
        assertContains(asked.first(), "code_verifier=half")
        assertFalse(tookBack("only-7"))
    }

    @Test
    fun `a token that reaches more is taken back and never handed over`() {
        ignoresTheWish = true
        val answer = ask("/cad/github/token", code(repository = 7))
        assertEquals(403 to """{"reason":"REPOSITORY"}""", answer.statusCode() to answer.body())
        assertEquals(true, tookBack("wide"))
    }

    @Test
    fun `a repository the App was not given is refused, even where the token reaches just one`() {
        given = listOf(8)
        assertEquals("""{"reason":"REPOSITORY"}""", ask("/cad/github/token", code(repository = 7)).body())
        assertEquals(true, tookBack("wide"))
    }

    @Test
    fun `the list of repositories comes without a token, which is taken back`() {
        val answer = ask("/github/repositories", code(), origin = "https://two.example")
        assertContains(answer.body(), "somebody/part-8")
        assertFalse("wide" in answer.body())
        assertEquals(true, tookBack("wide"))
    }

    @Test
    fun `a used code says to connect again`() =
        assertEquals("""{"reason":"CODE"}""", ask("/github/token", code(repository = 7, code = "used")).body())

    @Test
    fun `a desktop returns to its own computer on any port, and nothing else returns anywhere new`() {
        assertEquals(200, ask("/github/repositories", code(redirect = "http://127.0.0.1:50123/github/callback")).statusCode())
        listOf("https://other.example/github/callback", "http://127.0.0.1:1@other.example/github/callback", "http://one.example/cad/github/callback").forEach {
            assertEquals(400, ask("/github/repositories", code(redirect = it)).statusCode(), it)
        }
    }

    @Test
    fun `another site's page gets nothing`() {
        assertEquals(400, ask("/github/token", code(repository = 7), origin = "https://other.example").statusCode())
        assertEquals(400, ask("/github/token", code(repository = 7), type = "text/plain").statusCode())
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `disconnecting takes the token back`() {
        assertEquals(204, ask("/github/revoke", """{"token":"only-7"}""").statusCode())
        assertEquals(true, tookBack("only-7"))
    }

    @Test
    fun `no answer names the secret or a hosting address`() = listOf("/github/app", "/github/callback", "/github/connected").forEach { path ->
        val answer = ask(path)
        assertEquals(200, answer.statusCode())
        (Settings.HOSTING + settings.secret).forEach { assertFalse(it in answer.body() || it in answer.headers().map().toString(), "$it in $path") }
    }

    @Test
    fun `a hosting address is no address to return to`() {
        listOf("https://some.web.app/github/callback", "https://some.firebaseapp.com/github/callback", "https://x.run.app/github/callback").forEach {
            assertFailsWith<IllegalArgumentException>(it) { Settings("client", "secret", "app", listOf(it)) }
        }
    }
}
