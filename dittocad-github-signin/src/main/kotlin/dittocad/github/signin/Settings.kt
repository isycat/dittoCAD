package dittocad.github.signin

import java.net.URI
import java.util.Base64

/**
 * What the endpoint is told where it runs of one app that signs in through it: its own [address] (`https://.../cad/`),
 * the GitHub App's [clientId], its [secret] and its [slug] in GitHub's addresses, and the addresses the app is served
 * at ([pages], each ending in `/`). GitHub knows [address] alone, so the app comes to another domain by these settings,
 * and the endpoint moves with its own domain.
 */
class Settings(val address: String, val clientId: String, val secret: String, val slug: String, pages: List<String>) {
    private val returns = pages.map { it + RETURN_PAGE }.toSet()
    private val origins = pages.map { originOf(URI(it)) }.toSet()

    /** Where GitHub sends a person back to, the same for every domain. */
    val callback: String = address + "callback"

    init {
        require(pages.isNotEmpty()) { "no address the app is served at is named" }
        (pages + address).forEach { said ->
            val uri = URI(said)
            require(uri.scheme == "https" && uri.host != null && uri.query == null && said.endsWith("/")) {
                "$said is no https address ending in /"
            }
            require(HOSTING.none { uri.host == it || uri.host.endsWith(".$it") }) { "$said is a hosting address, not a domain of our own" }
        }
    }

    /** Whether GitHub may have returned to [redirect]: the endpoint, or a desktop's own computer, on any port. */
    fun returnsTo(redirect: String): Boolean = redirect == callback || LOOPBACK.matches(redirect)

    /**
     * Whether a page from [origin] can stay signed in by a cookie of the endpoint's: one on the domain the endpoint is
     * under. Browsers keep no cookie of another site's.
     */
    fun keepsCookie(origin: String?): Boolean {
        val under = URI(address).host.substringAfter('.')
        return origin != null && origin in origins && URI(origin).host.let { it == under || it.endsWith(".$under") }
    }

    /** The path the app's cookie is sent to, and no other app's requests. */
    val path: String = URI(address).path

    /** Whether a page from [origin] may ask; a desktop, which is no page, names none. */
    fun asksFrom(origin: String?): Boolean = origin == null || origin in origins

    /**
     * The page the person came from, on whichever domain, as [state] names it after its first dot; null for one that is
     * not the app's, so that no link made up elsewhere takes anybody, or a code, anywhere else.
     */
    fun pageIn(state: String?): String? = runCatching {
        Base64.getUrlDecoder().decode(state.orEmpty().substringAfter('.', "")).decodeToString()
    }.getOrNull()?.takeIf { it in returns }

    companion object {
        /** The app's page that takes GitHub's answer, beside its own on each domain. */
        const val RETURN_PAGE = "github-return.html"
        private val LOOPBACK = Regex("""http://127\.0\.0\.1:\d{1,5}/callback""")

        /** The addresses hosting gives a site of its own, which nobody is to see. */
        val HOSTING = listOf("firebaseapp.com", "web.app", "run.app")

        /**
         * Every app [environment] names in `APPS`, by the folder of `ADDRESS` it has, each told by variables that start
         * with its name in capitals.
         */
        fun from(environment: Map<String, String>): Map<String, Settings> {
            fun said(name: String) = environment[name]?.trim()?.ifEmpty { null } ?: error("$name is not set")
            fun listed(name: String) = said(name).split(',').map(String::trim).filter(String::isNotEmpty)
            return listed("APPS").associateWith { app ->
                val its = app.uppercase()
                Settings(
                    "${said("ADDRESS").trimEnd('/')}/$app/",
                    said("${its}_CLIENT_ID"),
                    said("${its}_CLIENT_SECRET"),
                    said("${its}_APP_SLUG"),
                    listed("${its}_PAGES"),
                )
            }
        }

        /** What seals passes: the keys in `PASS_KEYS`, in base64 with a comma between, the one in use first. */
        fun passes(environment: Map<String, String>) =
            Passes((environment["PASS_KEYS"] ?: error("PASS_KEYS is not set")).split(',').map { Base64.getDecoder().decode(it.trim()) })

        private fun originOf(uri: URI) = "${uri.scheme}://${uri.authority}"
    }
}
