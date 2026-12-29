package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dittocad.ui.l10n.Strings
import dittocad.ui.l10n.StringsDe
import dittocad.ui.l10n.StringsEn
import dittocad.ui.l10n.StringsJa
import dittocad.ui.l10n.StringsKo
import dittocad.ui.l10n.StringsSv
import dittocad.ui.l10n.StringsZhHans
import dittocad.ui.l10n.StringsZhHant
import toolkit.appshell.InterfaceSettings
import toolkit.text.Languages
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
 * The language the person chose for every program on the host, or the computer's, where dittoCAD speaks it; else English.
 */
internal fun Language.Companion.of(settings: InterfaceSettings): Language = withTag(settings.shownLanguage.code) ?: Language.English

/** Lists the languages dittoCAD speaks among those the host offers to choose from, each named in itself. */
internal fun offerLanguages() = (Language.entries - Language.English).forEach { language ->
    Languages.add(language.tag, listOf("language-name = ${language.strings().languageName()}"))
}

/** Speaks the language chosen in [settings], and from now on each other one as it is chosen. */
@Composable
internal fun SpeaksAsChosen(settings: InterfaceSettings) =
    LaunchedEffect(settings) { snapshotFlow { Language.of(settings) }.collect(Language::speak) }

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
