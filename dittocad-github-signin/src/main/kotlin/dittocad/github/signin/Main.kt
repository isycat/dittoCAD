package dittocad.github.signin

/** The endpoint on the port its host names. */
fun main() {
    Endpoint(Settings.from(System.getenv()), Settings.passes(System.getenv())).serve(System.getenv("PORT")?.toInt() ?: 8080)
}
