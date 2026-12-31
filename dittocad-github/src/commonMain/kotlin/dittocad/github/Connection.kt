package dittocad.github

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64

/** A repository the person gave dittoCAD access to on GitHub. */
@Serializable
data class Given(val id: Long, @SerialName("full_name") val name: String, @SerialName("default_branch") val branch: String = "", val private: Boolean = false)

/**
 * GitHub's pages opened for a person, in a window of the browser's own, and what they come back with. Each platform's:
 * a page's window beside it, or the system's browser and an address on this computer.
 */
interface GitHubPages {
    /**
     * Opens the page at the address [at] makes of the one GitHub is to return to, and waits until it does: that address,
     * and what came with it. Cancelling the wait closes what it opened.
     */
    suspend fun visit(at: (back: String) -> String): Returned

    /** Opens [address], where the person chooses what dittoCAD may reach, and waits until that is done where it can be told. */
    suspend fun open(address: String)

    /** Closes the window, once nothing more is asked in it. */
    fun done()
}

/** What GitHub returned to [back] with. */
class Returned(val back: String, val values: Map<String, String>)

/** Bytes nobody can guess, and the SHA-256 of others, as each platform makes them. */
interface Randomness {
    fun bytes(count: Int): ByteArray

    suspend fun sha256(bytes: ByteArray): ByteArray
}

/** Why the person is not connected. */
sealed class NotConnected(message: String) : Exception(message) {
    /** They said no on GitHub's page. */
    class Declined : NotConnected("declined on GitHub")

    /** What came back does not belong to what was asked, or is too old: connect again. */
    class Stale : NotConnected("the answer does not fit the question")

    /** GitHub gives access to no such repository, or would give more than that one. */
    class NoAccess : NotConnected("no access to this repository")

    /** The sign-in endpoint or GitHub did not answer as it should. */
    class Unavailable : NotConnected("signing in is not available")
}

/**
 * Access to GitHub for this session, through the sign-in endpoint at [endpoint] (`.../github/`). It is held in memory
 * alone, one token for each repository, and written nowhere: another session asks GitHub again.
 */
class Connection(
    private val http: Http,
    private val endpoint: String,
    private val pages: GitHubPages,
    private val randomness: Randomness,
    private val site: String = "https://github.com",
) {
    private val tokens = mutableMapOf<Long, String>()
    private var known: App? = null

    /** The token that reaches the repository [number]; null while there is none. */
    fun token(number: Long): String? = tokens[number]

    /** The repositories the person gave dittoCAD access to, asked of GitHub by them. */
    suspend fun repositories(): List<Given> = JSON.decodeFromString(ask("repositories", signedIn(null)))

    /** Gets access to the repository [number] alone, for this session. */
    suspend fun connect(number: Long) {
        tokens[number] = JSON.decodeFromString<Access>(ask("token", signedIn(number))).token
        pages.done()
    }

    /** Opens GitHub's page where the person chooses the repositories dittoCAD may reach. */
    suspend fun choose() = pages.open("$site/apps/${app().slug}/installations/new")

    /** Forgets the access to [number], and has GitHub end it. */
    suspend fun disconnect(number: Long) {
        val token = tokens.remove(number) ?: return
        ask("revoke", JSON.encodeToString(Token(token)))
    }

    /** Forgets the access to [number], as GitHub no longer takes it. */
    fun ended(number: Long) {
        tokens -= number
    }

    /** Stops asking: the window closes. */
    fun cancel() = pages.done()

    private suspend fun app(): App = known ?: JSON.decodeFromString<App>(sent("GET", "app", null)).also { known = it }

    private suspend fun signedIn(repository: Long?): String {
        val state = secret()
        val verifier = secret()
        val challenge = URL_SAFE.encode(randomness.sha256(verifier.encodeToByteArray()))
        val client = app().client
        val returned = pages.visit { back ->
            "$site/login/oauth/authorize?client_id=$client&redirect_uri=${asked(back)}&state=$state&code_challenge=$challenge&code_challenge_method=S256"
        }
        if (returned.values["state"] != state) throw NotConnected.Stale()
        if (returned.values["error"] == "access_denied") throw NotConnected.Declined()
        val code = returned.values["code"] ?: throw NotConnected.Stale()
        return JSON.encodeToString(Code(code, verifier, returned.back, repository))
    }

    private fun secret() = URL_SAFE.encode(randomness.bytes(SECRET_BYTES))

    private suspend fun ask(what: String, body: String): String = sent("POST", what, body)

    private suspend fun sent(method: String, what: String, body: String?): String {
        val answer = try {
            http.send(method, endpoint + what, if (body == null) emptyMap() else mapOf("Content-Type" to "application/json"), body)
        } catch (away: Unreachable) {
            throw GitHubFailure.Offline(away)
        }
        if (answer.status in DONE) return answer.body
        throw when (runCatching { JSON.decodeFromString<Failure>(answer.body).reason }.getOrNull()) {
            "CODE" -> NotConnected.Stale()
            "REPOSITORY" -> NotConnected.NoAccess()
            else -> NotConnected.Unavailable()
        }
    }

    @Serializable
    private class App(val client: String, val slug: String)

    @Serializable
    private class Code(val code: String, val verifier: String, val redirect: String, val repository: Long? = null)

    @Serializable
    private class Token(val token: String)

    @Serializable
    private class Access(val token: String)

    @Serializable
    private class Failure(val reason: String)

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
        val URL_SAFE = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        val DONE = 200..299

        /** The 256 bits RFC 7636 recommends for the secret half, 43 characters as text. */
        const val SECRET_BYTES = 32

        fun asked(address: String) = escaped(address).replace("/", "%2F")
    }
}
