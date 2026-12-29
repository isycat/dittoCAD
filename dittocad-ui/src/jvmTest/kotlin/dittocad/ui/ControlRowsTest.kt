package dittocad.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An on or off choice is one shared row everywhere it is offered: SwitchField in a panel or the inspector, the switches of
 * SettingRows in the settings, so every switch sits at one height and one gap from its label. A Switch written anywhere else is a row
 * of its own that drifts from the rest.
 */
class ControlRowsTest {
    @Test
    fun switchesComeOnlyFromTheSharedRows() {
        val root = File("src").canonicalFile
        val faults = root.walkTopDown()
            .filter { it.extension == "kt" && it.path.contains("Main") && it.name !in SHARED }
            .flatMap { file ->
                file.readLines().withIndex().filter { SWITCH.containsMatchIn(it.value) }
                    .map { "${file.relativeTo(root).path}:${it.index + 1}" }
            }
            .toList()
        assertEquals(emptyList(), faults)
    }

    /** A setting's label and control stand in a SettingRow, one height for every row, never in a row of their own. */
    @Test
    fun settingsAreLaidOutInSettingRows() {
        val root = File("src/commonMain/kotlin/dittocad/ui").canonicalFile
        val faults = root.listFiles().orEmpty().filter { it.name.endsWith("Settings.kt") || it.name == "SettingsPage.kt" }
            .flatMap { file ->
                file.readLines().withIndex().filter { LABEL.containsMatchIn(it.value) }.map { "${file.name}:${it.index + 1}" }
            }
        assertEquals(emptyList(), faults)
    }

    private companion object {
        val LABEL = Regex("""Text\("[^"]*", style = MaterialTheme\.typography\.bodyMedium, modifier = Modifier\.weight\(1f\)\)""")
        val SHARED = setOf("OnOffRow.kt", "SettingRows.kt", "ThreeDMouseSettings.kt")
        val SWITCH = Regex("""(?<![\w.])Switch\(""")
    }
}
