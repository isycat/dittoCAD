package dittocad.ui

import com.isycat.compose.code.CodeThemes
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** dittoCAD's code theme (regression case 290): moonshine's themes, isycat at first, earlier choices carried over. */
class CodeThemeChoiceTest {
    @Test
    fun isycatIsTheThemeAtFirst() = runBlocking {
        val themes = CodeThemeChoice(RunPreferences())
        assertEquals(CodeThemes.ISYCAT_ID, themes.chosen)
        themes.load()
        assertEquals("isycat", themes.theme?.name)
    }

    @Test
    fun aChoiceFromTheEarlierSetIsCarriedOver() = runBlocking {
        val preferences = RunPreferences().apply { this["code.theme"] = "moonshine:one-dark-pro-night-flat" }
        val themes = CodeThemeChoice(preferences)
        assertEquals("moonshine:one-dark-pro", themes.chosen)
        themes.load()
        assertEquals("One Dark Pro", themes.theme?.name)
    }

    @Test
    fun aChoiceNoLongerThereGivesIsycat() = runBlocking {
        val preferences = RunPreferences().apply { this["code.theme"] = "vscode:Monokai" }
        val themes = CodeThemeChoice(preferences)
        assertEquals(CodeThemes.ISYCAT_ID, themes.chosen)
        val gone = CodeThemeChoice(RunPreferences().apply { this["code.theme"] = "jetbrains:/nowhere/gone.icls" })
        gone.load()
        assertEquals("isycat", gone.theme?.name)
    }

    @Test
    fun choosingAThemeKeepsIt() = runBlocking {
        val preferences = RunPreferences()
        val dracula = CodeThemes.builtIn.single { it.label == "Dracula" }
        CodeThemeChoice(preferences).choose(dracula)
        assertEquals(dracula.id, CodeThemeChoice(preferences).chosen)
    }
}
