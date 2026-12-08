package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.ui.l10n.Strings
import dittocad.ui.l10n.StringsDe
import dittocad.ui.l10n.StringsEn
import dittocad.ui.l10n.StringsJa
import dittocad.ui.l10n.StringsKo
import dittocad.ui.l10n.StringsSv
import dittocad.ui.l10n.StringsZhHans
import dittocad.ui.l10n.StringsZhHant
import kotlin.reflect.KProperty

/** The languages the interface is translated into, each with the compiled strings that speak it. */
enum class Language(val tag: String, val strings: () -> Strings) {
    English("en", ::StringsEn),
    German("de", ::StringsDe),
    Swedish("sv", ::StringsSv),
    SimplifiedChinese("zh-Hans", ::StringsZhHans),
    TraditionalChinese("zh-Hant", ::StringsZhHant),
    Japanese("ja", ::StringsJa),
    Korean("ko", ::StringsKo),
    ;

    companion object {
        /** The language the interface speaks now; reading it in a composable redraws that composable when it changes. */
        var spoken: Strings by mutableStateOf(StringsEn())
            private set

        /** The language the interface speaks now. */
        var current: Language = English
            private set

        fun speak(language: Language) {
            // The same language again changes nothing, so every list made from it stays the one in use.
            if (language == current) return
            spoken = language.strings()
            current = language
        }

        fun withTag(tag: String?): Language? = entries.firstOrNull { it.tag == tag }
    }
}

/**
 * Which language the interface speaks, as chosen in the settings and kept in [preferences]. A new choice is spoken at
 * once: every list of words is made again from the language spoken.
 */
class LanguageChoice(private val preferences: Preferences) {
    /** The language chosen: the one spoken from the next start. */
    var chosen: Language by mutableStateOf(Language.withTag(preferences[KEY]) ?: Language.English)
        private set

    init {
        Language.speak(chosen)
    }

    fun choose(language: Language) {
        preferences[KEY] = language.tag
        chosen = language
        Language.speak(language)
    }

    private companion object {
        const val KEY = "language"
    }
}

/**
 * A value made from the words spoken, made again when the language changes and the same one until then, for what is found
 * by its identity (a hold menu's tools, a cube's faces): `val TOOL by spoken { makeTool() }`.
 */
fun <T> spoken(make: () -> T): SpokenValue<T> = SpokenValue(make)

class SpokenValue<T>(private val make: () -> T) {
    private var made: Pair<Strings, T>? = null

    operator fun getValue(owner: Any?, property: KProperty<*>): T {
        val said = Language.spoken
        return made?.takeIf { it.first === said }?.second ?: make().also { made = said to it }
    }
}
