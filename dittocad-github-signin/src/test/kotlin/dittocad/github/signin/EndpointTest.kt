package dittocad.github.signin

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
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

    /** The repositories the App was given, and whether GitHub makes a token of more than was wished for. */
    private var given = listOf(7L, 8L)
    private var ignoresTheWish = false

    /** The person's access and renewal GitHub takes now, by how often it gave some; 0 once they took it back. */
    private var round = 0
    private var now = 1_000_000L

    private val gitHub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val body = exchange.requestBody.readAllBytes().decodeToString()
            asked += "${exchange.requestMethod} ${exchange.requestURI.path} $body"
            val token = exchange.requestHeaders.getFirst("Authorization")?.removePrefix("Bearer ").orEmpty()
            val (status, answer) = answers(exchange.requestMethod, exchange.requestURI.path, body, token)
            exchange.sendResponseHeaders(status, if (answer.isEmpty()) -1 else answer.length.toLong())
            exchange.responseBody.use { if (answer.isNotEmpty()) it.write(answer.toByteArray()) }
        }
        start()
    }

    private fun answers(method: String, path: String, body: String, token: String): Pair<Int, String> {
        val only = token.removePrefix("only-").toLongOrNull()
        return when {
            path == "/login/oauth/access_token" -> 200 to when {
                "code=good" in body || (round > 0 && "refresh_token=renewal-$round" in body) -> {
                    round++
                    """{"access_token":"wide-$round","expires_in":28800,"refresh_token":"renewal-$round","token_type":"bearer"}"""
                }
                "code=" in body -> """{"error":"bad_verification_code"}"""
                else -> """{"error":"bad_refresh_token"}"""
            }
            path == "/applications/client/token/scoped" -> when {
                "\"wide-$round\"" !in body -> 404 to "{}"
                ignoresTheWish -> 200 to """{"token":"wide-$round"}"""
                else -> 200 to """{"token":"only-${Regex("repository_ids\":\\[(\\d+)]").find(body)!!.groupValues[1]}"}"""
            }
            method == "DELETE" -> 204 to ""
            only == null && token != "wide-$round" -> 401 to "{}"
            path == "/user/installations" -> 200 to """{"total_count":1,"installations":[{"id":3}]}"""
            path == "/user/installations/3/repositories" ->
                200 to
                    """{"repositories":[${(only?.let(::listOf) ?: given).joinToString {
                        """{"id":$it,"full_name":"somebody/part-$it","default_branch":"main","private":true,"owner":{"id":5}}"""
                    }}]}"""
            else -> 200 to ""
        }
    }

    private val settings =
        Settings(
            "https://sign.ours.example/cad/",
            "client",
            "app-secret",
            "app",
            listOf("https://one.example/cad/", "https://two.example/", "$OWN/cad/"),
        )
    private val other =
        Settings("https://sign.ours.example/other/", "other-client", "other-secret", "other-app", listOf("https://one.example/other/"))
    private val at = "http://127.0.0.1:${gitHub.address.port}"
    private val endpoint = Endpoint(mapOf("cad" to settings, "other" to other), Passes(listOf(ByteArray(32)))) {
        GitHub(it, site = at, api = at) { now }
    }.serve(0)

    @AfterTest
    fun stop() {
        endpoint.stop(0)
        gitHub.stop(0)
    }

    private fun ask(
        path: String,
        body: String? = null,
        origin: String? = null,
        type: String = "application/json",
        cookie: String? = null,
    ): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${endpoint.address.port}$path"))
        body?.let { request.header("Content-Type", type).POST(HttpRequest.BodyPublishers.ofString(it)) }
        origin?.let { request.header("Origin", it) }
        cookie?.let { request.header("Cookie", it) }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun code(repository: Long? = null, code: String = "good", redirect: String = "https://sign.ours.example/cad/callback") =
        """{"code":{"code":"$code","verifier":"half","redirect":"$redirect"}${repository?.let { ""","repository":$it""" }.orEmpty()}}"""

    private fun with(pass: String, repository: Long? = null, token: String? = null) =
        """{"pass":"$pass"${repository?.let { ""","repository":$it""" }.orEmpty()}${token?.let { ""","token":"$it"""" }.orEmpty()}}"""

    private fun HttpResponse<String>.said(name: String) = Regex("\"$name\":\"([^\"]*)\"").find(body())?.groupValues?.get(1)

    private fun HttpResponse<String>.pass() = checkNotNull(said("pass")) { body() }

    private fun HttpResponse<String>.cookie() = headers().firstValue("Set-Cookie").get()

    private fun tookBack(token: String) = asked.any { it.startsWith("DELETE /applications/client/token") && "\"$token\"" in it }

    @Test
    fun `an app gets a token of the chosen repository alone, and nothing of GitHub's that reaches more`() {
        val listed = ask("/cad/repositories", code())
        assertContains(listed.body(), "somebody/part-8")
        assertContains(asked.first(), "code_verifier=half")
        val answer = ask("/cad/token", with(listed.pass(), 7))
        assertEquals("only-7", answer.said("token"))
        assertContains(answer.body(), "\"seconds\":28800")
        assertEquals("no-store", answer.headers().firstValue("Cache-Control").get())
        listOf(listed, answer).forEach { assertFalse("wide" in it.body() || "renewal" in it.body()) }
        assertContains(asked.single { "scoped" in it }, """"permissions":{"contents":"write"}""")
    }

    @Test
    fun `a token that reaches more is taken back and never handed over`() {
        ignoresTheWish = true
        val answer = ask("/cad/token", code(repository = 7))
        assertEquals(403 to "REPOSITORY", answer.statusCode() to answer.said("reason"))
        assertFalse("wide" in answer.body())
        assertEquals(true, tookBack("wide-1"))
    }

    @Test
    fun `a repository the App was not given is refused, and one taken from it later as well`() {
        given = listOf(8)
        val refused = ask("/cad/token", code(repository = 7))
        assertEquals("REPOSITORY", refused.said("reason"))
        val connected = ask("/cad/token", with(refused.pass(), 8))
        given = listOf(9)
        assertEquals("REPOSITORY", ask("/cad/token", with(connected.pass(), 8)).said("reason"))
    }

    @Test
    fun `who is signed in stays so, and another repository is connected only by who just passed GitHub`() {
        val first = ask("/cad/token", code(repository = 7)).pass()
        now += 100_000
        val later = ask("/cad/token", with(first, 7))
        assertEquals("only-7", later.said("token"))
        assertEquals("SIGN_IN_FOR_THIS", ask("/cad/token", with(later.pass(), 8)).said("reason"))
        assertEquals("SIGN_IN_FOR_THIS", ask("/cad/repositories", with(later.pass())).said("reason"))
        // GitHub takes a renewal once: the pass before it opens nothing any more.
        assertEquals("SIGN_IN", ask("/cad/token", with(first, 7)).said("reason"))
        // Passing GitHub again with the pass held goes on with what was connected.
        val again = ask("/cad/token", """{"pass":"${later.pass()}",${code(repository = 8).drop(1)}""").pass()
        now += 10_000
        assertEquals("only-7", ask("/cad/token", with(again, 7)).said("token"))
    }

    @Test
    fun `a refusal hands on the pass that was renewed on the way`() {
        val first = ask("/cad/token", code(repository = 7)).pass()
        now += 100_000
        given = emptyList()
        val refused = ask("/cad/token", with(first, 7))
        assertEquals("REPOSITORY", refused.said("reason"))
        given = listOf(7)
        assertEquals("only-7", ask("/cad/token", with(refused.pass(), 7)).said("token"))
    }

    @Test
    fun `access taken back on GitHub signs out`() {
        val pass = ask("/cad/token", code(repository = 7)).pass()
        round = 0
        assertEquals("SIGN_IN", ask("/cad/token", with(pass, 7)).said("reason"))
        now += 100_000
        assertEquals("SIGN_IN", ask("/cad/token", with(pass, 7)).said("reason"))
    }

    @Test
    fun `a page on the endpoint's domain holds its pass as a cookie no script reads, and is told of none`() {
        val answer = ask("/cad/token", code(repository = 7), origin = OWN)
        assertEquals(null, answer.said("pass"))
        assertEquals("true", answer.headers().firstValue("Access-Control-Allow-Credentials").get())
        val cookie = answer.cookie()
        listOf("; Path=/cad/;", "Max-Age=15897600", "Secure", "HttpOnly", "SameSite=Strict").forEach { assertContains(cookie, it) }
        val held = cookie.substringBefore(';')
        assertEquals("only-7", ask("/cad/token", """{"repository":7}""", OWN, cookie = held).said("token"))
        // Another site is no holder of it, nor is another app that shares the endpoint.
        assertEquals("SIGN_IN", ask("/cad/token", """{"repository":7}""", "https://two.example", cookie = held).said("reason"))
        assertEquals(400, ask("/cad/token", """{"repository":7}""", "https://evil.example", cookie = held).statusCode())
        assertEquals("SIGN_IN", ask("/other/token", """{"repository":7}""", "https://one.example", cookie = held).said("reason"))
        assertContains(ask("/cad/leave", """{"repository":7}""", OWN, cookie = held).cookie(), "__session=; Path=/cad/; Max-Age=0")
    }

    @Test
    fun `disconnecting ends that repository's token, and everything with the last one`() {
        val first = ask("/cad/token", code(repository = 7)).pass()
        val both = ask("/cad/token", with(first, 8)).pass()
        val one = ask("/cad/leave", with(both, 7, "only-7")).pass()
        assertEquals(true, tookBack("only-7"))
        assertFalse(tookBack("wide-1"))
        assertEquals(null, ask("/cad/leave", with(one, 8, "only-8")).said("pass"))
        assertEquals(true, tookBack("only-8") && tookBack("wide-1"))
        assertFalse(asked.any { "/grant" in it }, "what the person has elsewhere stays")
    }

    @Test
    fun `a key is changed by putting a new one first, and a pass opens for its app alone`() {
        val old = ByteArray(32) { 1 }
        val new = ByteArray(32) { 2 }
        val pass = Pass("access", 1, "renewal", 1, listOf(7))
        val sealed = Passes(listOf(old)).seal(pass, "cad")
        assertEquals(pass, Passes(listOf(new, old)).open(sealed, "cad"))
        assertEquals(null, Passes(listOf(new)).open(sealed, "cad"))
        assertEquals(null, Passes(listOf(old)).open(sealed, "other"))
        assertEquals(null, Passes(listOf(old)).open(sealed.replaceRange(20, 21, if (sealed[20] == 'A') "B" else "A"), "cad"))
        listOf("", "x", "%").forEach { assertEquals(null, Passes(listOf(old)).open(it, "cad")) }
    }

    @Test
    fun `a used code says to connect again`() = assertEquals("CODE", ask("/cad/token", code(repository = 7, code = "used")).said("reason"))

    @Test
    fun `a desktop returns to its own computer on any port, and nothing else returns anywhere new`() {
        assertEquals(200, ask("/cad/repositories", code(redirect = "http://127.0.0.1:50123/callback")).statusCode())
        listOf(
            "https://other.example/callback",
            "http://127.0.0.1:1@other.example/callback",
            "http://sign.ours.example/cad/callback",
        ).forEach {
            assertEquals(400, ask("/cad/repositories", code(redirect = it)).statusCode(), it)
        }
    }

    @Test
    fun `another site's page gets nothing`() {
        assertEquals(400, ask("/cad/token", code(repository = 7), origin = "https://other.example").statusCode())
        assertEquals(400, ask("/cad/token", code(repository = 7), type = "text/plain").statusCode())
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `no answer names the secret or a hosting address`() = listOf("/cad/app", "/cad/connected").forEach { path ->
        val answer = ask(path)
        assertEquals(200, answer.statusCode())
        (Settings.HOSTING + settings.secret).forEach {
            assertFalse(it in answer.body() || it in answer.headers().map().toString(), "$it in $path")
        }
    }

    @Test
    fun `a hosting address is no address of ours`() {
        listOf("https://some.web.app/", "https://some.firebaseapp.com/", "https://x.run.app/").forEach {
            assertFailsWith<IllegalArgumentException>(it) {
                Settings("https://sign.ours.example/cad/", "client", "secret", "app", listOf(it))
            }
            assertFailsWith<IllegalArgumentException>(it) { Settings(it, "client", "secret", "app", listOf("https://one.example/")) }
        }
    }

    private fun back(page: String) =
        ask("/cad/callback?code=good&state=random." + Base64.getUrlEncoder().withoutPadding().encodeToString(page.toByteArray()))

    @Test
    fun `the person goes back to the domain they came from, and to no other`() {
        listOf("https://one.example/cad/github-return.html", "https://two.example/github-return.html").forEach { page ->
            val answer = back(page)
            assertEquals(302, answer.statusCode())
            assertEquals(true, answer.headers().firstValue("Location").get().startsWith("$page?code=good&state=random."))
        }
        listOf(
            "https://evil.example/github-return.html",
            "https://one.example/other/github-return.html",
            "https://one.example.evil.example/",
            "",
        ).forEach {
            assertEquals(400, back(it).statusCode(), it)
        }
        assertEquals(400, ask("/cad/callback?code=good").statusCode())
    }

    @Test
    fun `the app's own pages may read an answer, on each of its domains, and no other page`() {
        assertEquals(
            "https://two.example",
            ask("/cad/app", origin = "https://two.example").headers().firstValue("Access-Control-Allow-Origin").get(),
        )
        assertEquals(true, ask("/cad/app", origin = "https://evil.example").headers().firstValue("Access-Control-Allow-Origin").isEmpty)
    }

    @Test
    fun `each app that shares the endpoint signs in as itself alone`() {
        assertContains(ask("/cad/app").body(), "\"client\"")
        assertContains(ask("/other/app").body(), "\"other-client\"")
        assertEquals(404, ask("/unknown/app").statusCode())
        assertEquals(400, ask("/other/token", code(repository = 7)).statusCode(), "one app's return address is not another's")
    }

    @Test
    fun `the settings name each app's own`() {
        val told = Settings.from(
            mapOf(
                "ADDRESS" to "https://sign.ours.example",
                "APPS" to "cad",
                "CAD_CLIENT_ID" to "id",
                "CAD_CLIENT_SECRET" to "secret",
                "CAD_APP_SLUG" to "slug",
                "CAD_PAGES" to "https://one.example/cad/, https://two.example/",
            ),
        )
        assertEquals("https://sign.ours.example/cad/callback", told.getValue("cad").callback)
        assertEquals(true, told.getValue("cad").asksFrom("https://two.example"))
    }

    private companion object {
        /** A page on the domain the endpoint is under. */
        const val OWN = "https://ours.example"
    }
}
