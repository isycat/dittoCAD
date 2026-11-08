package dittocad.ui

/** What the user chose, kept between runs: a file on the desktop, the browser's storage on the web. */
interface Preferences {
    operator fun get(key: String): String?

    /** Keeps [value] under [key], or forgets [key] when [value] is null. */
    operator fun set(key: String, value: String?)
}

/** Choices kept for this run alone, where nothing should outlive it: an off-screen picture, a test. */
class RunPreferences : Preferences {
    private val values = HashMap<String, String>()

    override fun get(key: String): String? = values[key]

    override fun set(key: String, value: String?) {
        if (value == null) values -= key else values[key] = value
    }
}
