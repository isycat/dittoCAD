package dittocad.ui

import toolkit.appshell.InterfaceSettings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LanguageTest {
    @AfterTest
    fun backToEnglish() = Language.speak(Language.English)

    @Test
    fun `the words are in the language spoken`() {
        val saves = Language.entries.associateWith { Language.speak(it).let { Language.spoken.save() } }
        assertEquals("Save", saves.getValue(Language.English))
        assertEquals("Speichern", saves.getValue(Language.German))
        assertEquals("保存", saves.getValue(Language.SimplifiedChinese))
        assertEquals("儲存", saves.getValue(Language.TraditionalChinese))
    }

    @Test
    fun `every language names itself`() {
        assertEquals(
            listOf("English", "Deutsch", "Svenska", "简体中文", "繁體中文", "日本語", "한국어"),
            Language.entries.map { it.strings().languageName() },
        )
    }

    @Test
    fun `a message with a variable keeps it in every language`() {
        Language.entries.forEach { language ->
            val line = language.strings().deleteVolumes(3)
            assertEquals(true, "3" in line, "${language.tag}: $line")
        }
    }

    @Test
    fun `the language is the host's choice, and one kept before is carried over to it`() {
        offerLanguages()
        val settings = InterfaceSettings(null)
        settings.chooseLanguage("sv")
        Workspace(interfaceSettings = settings)
        assertEquals(Language.Swedish, Language.current)
        val preferences = RunPreferences()
        preferences["language"] = "ja"
        Workspace(preferences = preferences, interfaceSettings = settings)
        assertEquals(Language.Japanese, Language.current)
        assertEquals("ja" to null, settings.language to preferences["language"])
        settings.chooseLanguage(null)
    }

    @Test
    fun `command titles, lists and search words follow the language at once`() {
        val english = Commands.STANDARD.associate { it.id to it.title }
        val words = Commands.STANDARD.associate { it.id to it.keywords }
        Language.speak(Language.German)
        val german = Commands.STANDARD.associate { it.id to it.title }
        assertEquals("Speichern", german.getValue("document.save"))
        assertEquals(english.keys, german.keys)
        assertEquals(true, Commands.STANDARD.first { it.id == "feature.fillet" }.keywords.containsAll(words.getValue("feature.fillet")))
        assertEquals(true, "Kante runden" in Commands.STANDARD.first { it.id == "feature.fillet" }.keywords)
        Language.speak(Language.English)
        assertEquals(english, Commands.STANDARD.associate { it.id to it.title })
    }
}
