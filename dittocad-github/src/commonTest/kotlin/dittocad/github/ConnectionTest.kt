package dittocad.github

import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Signing in with GitHub's pages and the endpoint stood in for. */
class ConnectionTest {
    private val sent = mutableListOf<Pair<String, String?>>()
    private var answer = Answer(200, """{"token":"one","seconds":28800}""")
    private val http = Http { _, url, _, body ->
        sent += url to body
        if (url.endsWith("/app")) Answer(200, """{"client":"client","slug":"dittocad","callback":"$BACK","connected":"https://sign.example/cad/connected"}""") else answer
    }

    /** GitHub's page as a person passes it: what it returns with, by what it was opened with. */
    private var returns: (Map<String, String>) -> Map<String, String> = { mapOf("code" to "good", "state" to it.getValue("state")) }
    private val visited = mutableListOf<String>()
    private val pages = object : GitHubPages {
        override suspend fun visit(signIn: SignIn, at: (String, String?) -> String): Returned {
            val address = at(signIn.callback, "https://one.example/cad/github-return.html").also(visited::add)
            return Returned(signIn.callback, returns(address.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }))
        }

        override fun open(address: String) {
            visited += address
        }

        override fun done() = Unit
    }
    private var next = 0
    private val randomness = object : Randomness {
        override fun bytes(count: Int) = ByteArray(count) { (next++).toByte() }

        override suspend fun sha256(bytes: ByteArray) = ByteArray(32) { (bytes[it] + 1).toByte() }
    }
    private val connection = Connection(http, "https://sign.example/cad/", pages, randomness)

    @Test
    fun access_is_to_one_repository_and_the_secret_half_never_reaches_the_page() = runTest {
        connection.connect(7)
        assertEquals("one", connection.token(7))
        assertNull(connection.token(8))
        val asked = checkNotNull(sent.last().second)
        assertContains(asked, "\"repository\":7")
        val half = asked.substringAfter("\"verifier\":\"").substringBefore('"')
        assertEquals(43, half.length)
        assertFalse(half in visited.single())
        assertContains(visited.single(), "redirect_uri=https%3A%2F%2Fsign.example%2Fcad%2Fcallback")
        val page = visited.single().substringAfter("state=").substringBefore('&').substringAfter('.')
        assertEquals("https://one.example/cad/github-return.html", Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode(page).decodeToString())
    }

    @Test
    fun an_answer_to_another_question_is_not_taken() = runTest {
        returns = { mapOf("code" to "good", "state" to "another") }
        assertFailsWith<NotConnected.Stale> { connection.connect(7) }
        assertFalse(sent.any { it.first.endsWith("token") })
    }

    @Test
    fun saying_no_on_GitHub_is_said_as_such() = runTest {
        returns = { mapOf("error" to "access_denied", "state" to it.getValue("state")) }
        assertFailsWith<NotConnected.Declined> { connection.connect(7) }
    }

    @Test
    fun a_repository_without_access_is_said_as_such() = runTest {
        answer = Answer(403, """{"reason":"REPOSITORY"}""")
        assertFailsWith<NotConnected.NoAccess> { connection.connect(7) }
        assertNull(connection.token(7))
    }

    private companion object {
        const val BACK = "https://sign.example/cad/callback"
    }
}
