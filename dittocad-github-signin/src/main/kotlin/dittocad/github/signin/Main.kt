package dittocad.github.signin

/** The endpoint on the port its host names. */
fun main() {
    val settings = Settings.from(System.getenv())
    Endpoint(settings, GitHub(settings)).serve(System.getenv("PORT")?.toInt() ?: 8080)
}
