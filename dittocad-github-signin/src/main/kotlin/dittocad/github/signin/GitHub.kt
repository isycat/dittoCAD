package dittocad.github.signin

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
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

/** Why GitHub gave no access, in [reason]'s fixed word, which the app turns into words for a person. */
class Refused(val reason: Reason) : Exception(reason.name)

enum class Reason {
    /** The code is used, old or not for this request: the person connects again. */
    CODE,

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
)

/** A token that reaches one repository, and how many seconds it lasts. */
@Serializable
data class Access(val token: String, val seconds: Long)

/** GitHub's side of signing in: codes made tokens, what a token reaches, and tokens taken back. */
class GitHub(private val settings: Settings, private val site: String = "https://github.com", private val api: String = "https://api.github.com") {
    private val http = HttpClient.newBuilder().connectTimeout(PATIENCE).build()

    /** The repositories the person gave the App, by a token that is taken back before this answers. */
    fun repositories(code: Code): List<Repository> {
        val token = exchange(code, repository = null).token
        return try {
            reached(token)
        } finally {
            revoke(token)
        }
    }

    /**
     * Access to [repository] alone. GitHub ignores the wish for one repository where the App cannot reach it, so what the
     * token reaches is asked, and one that reaches anything else is taken back.
     */
    fun access(code: Code, repository: Long): Access {
        val access = exchange(code, repository)
        val only = runCatching { reached(access.token).map(Repository::id) == listOf(repository) }
        if (only.getOrDefault(false)) return access
        revoke(access.token)
        throw only.exceptionOrNull() ?: Refused(Reason.REPOSITORY)
    }

    /** Takes [token] back, so that it opens nothing from here on; one that is gone already is fine. */
    fun revoke(token: String) {
        val body = buildJsonObject { put("access_token", JsonPrimitive(token)) }.toString()
        val basic = Base64.getEncoder().encodeToString("${settings.clientId}:${settings.secret}".toByteArray())
        val answer = send(
            request("$api/applications/${settings.clientId}/token").header("Authorization", "Basic $basic")
                .method("DELETE", BodyPublishers.ofString(body)),
        )
        if (answer.statusCode() !in TAKEN_BACK) throw Refused(Reason.GITHUB)
    }

    // GitHub's renewal token is not read: a renewed token's limit to one repository is not promised, so none is renewed.
    private fun exchange(code: Code, repository: Long?): Access {
        val form = listOfNotNull(
            "client_id" to settings.clientId,
            "client_secret" to settings.secret,
            "code" to code.code,
            "code_verifier" to code.verifier,
            "redirect_uri" to code.redirect,
            repository?.let { "repository_id" to it.toString() },
        ).joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, Charsets.UTF_8)}" }
        val answer = send(
            request("$site/login/oauth/access_token").header("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString(form)),
        )
        val given = read<Exchanged>(answer)
        return Access(given.token ?: throw Refused(Reason.CODE), given.seconds ?: throw Refused(Reason.GITHUB))
    }

    private fun reached(token: String): List<Repository> =
        pages<Installations, Installation>("$api/user/installations", token) { it.installations }
            .flatMap { pages<Repositories, Repository>("$api/user/installations/${it.id}/repositories", token) { page -> page.repositories } }

    private inline fun <reified P, T> pages(address: String, token: String, crossinline read: (P) -> List<T>): List<T> =
        generateSequence(1) { it + 1 }
            .map { page -> read(read<P>(send(request("$address?per_page=$PAGE&page=$page").header("Authorization", "Bearer $token").GET()))) }
            .let { all -> buildList { for (page in all) { addAll(page); if (page.size < PAGE) break } } }

    private fun request(address: String): HttpRequest.Builder =
        HttpRequest.newBuilder(URI(address)).timeout(PATIENCE).header("Accept", "application/json").header("User-Agent", "dittoCAD")

    private fun send(request: HttpRequest.Builder): HttpResponse<String> = try {
        http.send(request.build(), BodyHandlers.ofString())
    } catch (_: java.io.IOException) {
        throw Refused(Reason.GITHUB)
    }

    private inline fun <reified T> read(answer: HttpResponse<String>): T {
        if (answer.statusCode() != OK) throw Refused(Reason.GITHUB)
        return runCatching { JSON.decodeFromString<T>(answer.body()) }.getOrElse { throw Refused(Reason.GITHUB) }
    }

    @Serializable
    private class Exchanged(@SerialName("access_token") val token: String? = null, @SerialName("expires_in") val seconds: Long? = null)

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
        val TAKEN_BACK = setOf(204, 404, 422)
    }
}
