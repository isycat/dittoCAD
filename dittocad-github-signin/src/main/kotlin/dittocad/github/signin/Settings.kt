package dittocad.github.signin

import java.net.URI

/**
 * What the endpoint is told where it runs: the GitHub App's [clientId], its [secret] and its [slug] in GitHub's
 * addresses, and the addresses GitHub may send people back to ([returns]), the preferred domain's first. A domain is
 * added in these settings alone.
 */
class Settings(val clientId: String, val secret: String, val slug: String, val returns: List<String>) {
    init {
        require(returns.isNotEmpty()) { "$RETURNS names no address to return to" }
        returns.forEach { address ->
            val uri = URI(address)
            require(uri.scheme == "https" && uri.host != null && uri.path.endsWith(CALLBACK)) { "$address is no https address ending in $CALLBACK" }
            require(HOSTING.none { uri.host == it || uri.host.endsWith(".$it") }) { "$address is a hosting address, not the site's own domain" }
        }
    }

    private val origins = returns.map { originOf(URI(it)) }.toSet()

    /** Whether GitHub may return to [address]: one of the domains', or a desktop's own on this computer, on any port. */
    fun returnsTo(address: String): Boolean = address in returns || LOOPBACK.matches(address)

    /** Whether a page from [origin] may ask; a desktop, which is no page, names none. */
    fun asksFrom(origin: String?): Boolean = origin == null || origin in origins

    companion object {
        const val CALLBACK = "/github/callback"
        private const val RETURNS = "RETURN_ADDRESSES"
        private val LOOPBACK = Regex("""http://127\.0\.0\.1:\d{1,5}/github/callback""")

        /** The addresses hosting gives a site of its own, which nobody is to see. */
        val HOSTING = listOf("firebaseapp.com", "web.app", "run.app")

        fun from(environment: Map<String, String>): Settings {
            fun said(name: String) = environment[name]?.trim()?.ifEmpty { null } ?: error("$name is not set")
            return Settings(
                said("GITHUB_CLIENT_ID"),
                said("GITHUB_CLIENT_SECRET"),
                said("GITHUB_APP_SLUG"),
                said(RETURNS).split(',').map(String::trim).filter(String::isNotEmpty),
            )
        }

        private fun originOf(uri: URI) = "${uri.scheme}://${uri.authority}"
    }
}
