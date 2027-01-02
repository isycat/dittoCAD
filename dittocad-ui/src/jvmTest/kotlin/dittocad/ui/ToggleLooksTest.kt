package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A command that does one thing or its opposite is called and drawn as what it does now, never as both (report 360). */
class ToggleLooksTest {
    private val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
    private val session = checkNotNull(workspace.front)

    private fun look(id: String) = workspace.commands.first { it.id == id }.lookIn(workspace)

    @Test
    fun suppressReadsSuppressThenUnsuppressWithItsOwnIcon() {
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertEquals(Look(SUPPRESS, Icons.Outlined.Block), look(Commands.SUPPRESS_FEATURE))
        assertTrue(workspace.runCommand(Commands.SUPPRESS_FEATURE))
        assertEquals(Look(UNSUPPRESS, Icons.Outlined.CheckCircle), look(Commands.SUPPRESS_FEATURE))
        assertTrue(workspace.runCommand(Commands.SUPPRESS_FEATURE))
        assertEquals(Look(SUPPRESS, Icons.Outlined.Block), look(Commands.SUPPRESS_FEATURE))
    }

    @Test
    fun hideReadsHideThenShowWithItsOwnIcon() {
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertEquals(Look("Hide", Icons.Outlined.VisibilityOff), look(Commands.HIDE))
        assertTrue(workspace.runCommand(Commands.HIDE))
        assertEquals(Look("Show", Icons.Outlined.Visibility), look(Commands.HIDE))
    }

    @Test
    fun noCommandIsNamedAsTwoActionsInOne() {
        val both = Regex("^\\w+ or \\w+")
        val axis = SketchCommands.constraintCommand(ConstraintKind.HORIZONTAL)
        fun checkNames(title: (Command) -> String) {
            val named = workspace.commands.map { it.id to title(it) }
            assertEquals(listOf(axis to "Level or upright"), named.filter { both.containsMatchIn(it.second) })
        }
        checkNames { it.title }
        checkNames { it.lookIn(workspace).title }
    }
}
