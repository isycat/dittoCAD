package dittocad.ui

import com.isycat.compose.web.BrowserStorage

/** Choices kept in the browser's storage for this site, each key under dittoCAD's own prefix. */
class StoragePreferences : Preferences {
    override fun get(key: String): String? = BrowserStorage[PREFIX + key]

    override fun set(key: String, value: String?) {
        BrowserStorage[PREFIX + key] = value
    }

    private companion object {
        const val PREFIX = "dittocad."
    }
}
