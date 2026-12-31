package dittocad.github.signin

/** Where a host that names no port finds it, as Cloud Run does. */
private const val PORT = 8080

/** The endpoint on the port its host names. */
fun main() {
    Endpoint(Settings.from(System.getenv()), Settings.passes(System.getenv())).serve(System.getenv("PORT")?.toInt() ?: PORT)
}
