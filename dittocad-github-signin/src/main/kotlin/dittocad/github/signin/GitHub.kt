package dittocad.github.signin

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse
import java.net.http.HttpResponse.BodyHandlers
import java.time.Duration
import java.util.Base64
import kotlin.time.Duration.Companion.milliseconds

/** Why GitHub gave no access, in [reason]'s fixed word, which the app turns into words for a person. */
class Refused(val reason: Reason) : Exception(reason.name)

enum class Reason {
    /** The code is used, old or not for this request: the person connects again. */
    CODE,

    /** The pass opens nothing any more: the person passes GitHub again. */
    SIGN_IN,

    /** The person signed in too long ago to connect another repository: they pass GitHub again, and what is connected stays. */
    SIGN_IN_FOR_THIS,

    /** The app is not allowed to reach the chosen repository, or the person is not. */
    REPOSITORY,

    /** GitHub did not answer, or not as documented. */
    GITHUB,
}

@Serializable
data class Repository(
    val id: Long,
    @SerialName("full_name") val name: String,
    @SerialName("default_branch") val branch: String = "",
    val private: Boolean = false,
    val owner: Owner = Owner(),
)

/** Whose repository it is. */
@Serializable
data class Owner(val id: Long = 0)

/** A token that reaches one repository, and how many seconds it lasts. */
@Serializable
data class Access(val token: String, val seconds: Long)

/**
 * GitHub's side of signing in: codes made passes, passes renewed, and one repository's access made from a pass.
 * [now] is the time in seconds.
 */
class GitHub(
    private val settings: Settings,
    private val site: String = "https://github.com",
    private val api: String = "https://api.github.com",
    private val now: () -> Long = { System.currentTimeMillis().milliseconds.inWholeSeconds },
) {
    private val http = HttpClient.newBuilder().connectTimeout(PATIENCE).build()

    /** The pass a person who just came back from GitHub with [code] gets. */
    fun signIn(code: Code): Pass = given("code" to code.code, "code_verifier" to code.verifier, "redirect_uri" to code.redirect)
        ?.let { Pass(it.token, now() + it.seconds, it.renewal, signedIn = now()) } ?: throw Refused(Reason.CODE)

    /**
     * [pass] with access that lasts. GitHub takes a renewal once: of two asked for with the same pass one is refused, and
     * the person who asked it has the newer pass by then, or signs in again.
     */
    fun lasting(pass: Pass): Pass {
        if (pass.until - now() > SPARE) return pass
        val renewed = given("grant_type" to "refresh_token", "refresh_token" to pass.renewal) ?: throw Refused(Reason.SIGN_IN)
        return pass.copy(access = renewed.token, until = now() + renewed.seconds, renewal = renewed.renewal)
    }

    /** The repositories the person gave the App. */
    fun repositories(pass: Pass): List<Repository> {
        if (!fresh(pass)) throw Refused(Reason.SIGN_IN_FOR_THIS)
        return reached(pass.access)
    }

    /** Whether the person just signed in, so that this is them choosing. */
    private fun fresh(pass: Pass) = now() - pass.signedIn <= CONNECTING

    /**
     * Access to [repository] alone, which is connected with [pass], or is being as the person just signed in. What the
     * token reaches is asked of GitHub before it is handed over, and one that reaches anything else is taken back.
     */
    fun access(pass: Pass, repository: Long): Access {
        if (repository !in pass.repositories && !fresh(pass)) throw Refused(Reason.SIGN_IN_FOR_THIS)
        val token = narrowed(pass.access, given(pass, repository))
        val only = runCatching { reached(token).map(Repository::id) == listOf(repository) }
        if (only.getOrDefault(false)) return Access(token, pass.until - now())
        revoke(token)
        throw only.exceptionOrNull() ?: Refused(Reason.REPOSITORY)
    }

    /** The [repository] as GitHub says the person gave it to the app. */
    private fun given(pass: Pass, repository: Long): Repository =
        reached(pass.access).associateBy(Repository::id)[repository] ?: throw Refused(Reason.REPOSITORY)

    /** A token made of [access] that reads and writes [repository]'s files and reaches nothing else. */
    private fun narrowed(access: String, repository: Repository): String {
        val body = buildJsonObject {
            put("access_token", JsonPrimitive(access))
            put("target_id", JsonPrimitive(repository.owner.id))
            put("repository_ids", buildJsonArray { add(JsonPrimitive(repository.id)) })
            put("permissions", buildJsonObject { put("contents", JsonPrimitive("write")) })
        }
        val answer = send(asApp("token/scoped").POST(BodyPublishers.ofString(body.toString())))
        if (answer.statusCode() == NOT_FOUND) throw Refused(Reason.SIGN_IN)
        return read<Scoped>(answer).token
    }

    /** Takes [token] back, so that it opens nothing from here on; one that is gone already is fine. */
    fun revoke(token: String) {
        val body = buildJsonObject { put("access_token", JsonPrimitive(token)) }.toString()
        val answer = send(asApp("token").method("DELETE", BodyPublishers.ofString(body)))
        if (answer.statusCode() !in TAKEN_BACK) throw Refused(Reason.GITHUB)
    }

    /** What GitHub gives for [asked]; null where it takes it no more. */
    private fun given(vararg asked: Pair<String, String>): Lasting? {
        val form = listOf("client_id" to settings.clientId, "client_secret" to settings.secret, *asked)
            .joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, Charsets.UTF_8)}" }
        val answer = send(
            request("$site/login/oauth/access_token").header("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString(form)),
        )
        val given = read<Exchanged>(answer)
        if (given.error in OVER) return null
        // Access that never ends comes without its renewal: the App is not set up as it should be.
        return Lasting(given.token ?: unexpected(), given.seconds ?: unexpected(), given.renewal ?: unexpected())
    }

    private fun unexpected(): Nothing = throw Refused(Reason.GITHUB)

    private fun asApp(what: String): HttpRequest.Builder {
        val basic = Base64.getEncoder().encodeToString("${settings.clientId}:${settings.secret}".toByteArray())
        return request("$api/applications/${settings.clientId}/$what").header("Authorization", "Basic $basic")
    }

    private fun reached(token: String): List<Repository> =
        pages<Installations, Installation>("$api/user/installations", token) { it.installations }
            .flatMap {
                pages<Repositories, Repository>("$api/user/installations/${it.id}/repositories", token) { page -> page.repositories }
            }

    private inline fun <reified P, T> pages(address: String, token: String, crossinline read: (P) -> List<T>): List<T> =
        generateSequence(1) { it + 1 }
            .map { page ->
                read(read<P>(send(request("$address?per_page=$PAGE&page=$page").header("Authorization", "Bearer $token").GET())))
            }
            .let { all ->
                buildList {
                    for (page in all) {
                        addAll(page)
                        if (page.size < PAGE) break
                    }
                }
            }

    private fun request(address: String): HttpRequest.Builder =
        HttpRequest.newBuilder(URI(address)).timeout(PATIENCE).header("Accept", "application/json").header("User-Agent", "dittoCAD")

    private fun send(request: HttpRequest.Builder): HttpResponse<String> = try {
        http.send(request.build(), BodyHandlers.ofString())
    } catch (_: java.io.IOException) {
        throw Refused(Reason.GITHUB)
    }

    private inline fun <reified T> read(answer: HttpResponse<String>): T {
        when (answer.statusCode()) {
            OK -> Unit
            // Taken back on GitHub, or the App is gone there.
            UNAUTHORIZED -> throw Refused(Reason.SIGN_IN)
            else -> throw Refused(Reason.GITHUB)
        }
        return runCatching { JSON.decodeFromString<T>(answer.body()) }.getOrElse { unreadable() }
    }

    private fun unreadable(): Nothing = throw Refused(Reason.GITHUB)

    private class Lasting(val token: String, val seconds: Long, val renewal: String)

    @Serializable
    private class Exchanged(
        @SerialName("access_token") val token: String? = null,
        @SerialName("expires_in") val seconds: Long? = null,
        @SerialName("refresh_token") val renewal: String? = null,
        val error: String? = null,
    )

    @Serializable
    private class Scoped(val token: String)

    @Serializable
    private class Installations(val installations: List<Installation>)

    @Serializable
    private class Installation(val id: Long)

    @Serializable
    private class Repositories(val repositories: List<Repository>)

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
        val PATIENCE: Duration = Duration.ofSeconds(20)

        /** GitHub's own most for a page of a list. */
        const val PAGE = 100
        const val OK = 200
        const val UNAUTHORIZED = 401
        const val NOT_FOUND = 404

        /** How GitHub says that a code or a renewal is used, ended or taken back. */
        val OVER = setOf("bad_verification_code", "bad_refresh_token")

        /** Access that ends within these seconds is renewed first. */
        const val SPARE = 600L

        /** How many seconds after signing in a repository can be connected. */
        const val CONNECTING = 900L
        val TAKEN_BACK = setOf(204, 404, 422)
    }
}
