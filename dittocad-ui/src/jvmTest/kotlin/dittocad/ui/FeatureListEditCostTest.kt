package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetScope
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The reference priority #1, the feature list's own speed: on a native part of 30 elements (ten plates, each with a hole
 * and a pocket cut in it), each everyday edit computes and meshes what it changes and what follows from it alone, and
 * every other volume keeps its mesh. Counted, not timed.
 */
@OptIn(ExperimentalTestApi::class)
class FeatureListEditCostTest {
    private val plates = 10

    /** Ten plates 40 apart, the fourth as thick as `thickness`, each with a hole through it and a pocket in its top. */
    private fun part(): Part = (0 until plates).fold(Part().withParameter("thickness", "10 mm")) { part, index ->
        val x = index * 40
        part.adding(
            "plate $index",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("30 mm", "30 mm"),
                if (index == 3) "thickness" else "10 mm",
                origin = listOf("$x mm", "0 mm", "0 mm"),
            ),
        ).first.adding(
            "hole $index",
            ExtrudeFeature(
                ProfileDefinition.Circle("3 mm"),
                "40 mm",
                origin = listOf("${x + 8} mm", "8 mm", "-10 mm"),
                operation = Operation.Cut(TargetScope()),
            ),
        ).first.adding(
            "pocket $index",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("8 mm", "8 mm"),
                "3 mm",
                origin = listOf("${x + 15} mm", "15 mm", "7 mm"),
                operation = Operation.Cut(TargetScope()),
            ),
        ).first
    }

    private fun Session.id(name: String): FeatureId = part.features.single { it.name == name }.id

    /** What [edit] costs: features computed and volumes meshed. */
    private fun Session.costOf(edit: Session.() -> Unit): Pair<Int, Int> {
        val before = featuresComputed to bodiesMeshed
        edit()
        return (featuresComputed - before.first) to (bodiesMeshed - before.second)
    }

    @Test
    fun draggingAPlatesDepthComputesThatPlateAndItsCutsAndMeshesItAlone() {
        val session = Session(part(), "plates")
        assertEquals(plates * 3, session.part.features.size)
        val plate = session.id("plate 6")
        val cost = session.costOf {
            dragTo(plate, listOf(Change(Target.Size(SizeField.DISTANCE), "12 mm")))
        }
        assertEquals(3 to 1, cost, "the plate, its hole and its pocket; one volume meshed")
    }

    @Test
    fun aParameterOnePlateReadsComputesThatPlateAndItsCuts() {
        val session = Session(part(), "plates")
        assertEquals(3 to 1, session.costOf { setParameter("thickness", "12 mm") })
    }

    @Test
    fun aPriorityThatPutsAPlateAfterItsCutsComputesThoseCutsAndMeshesThatPlateAlone() {
        val session = Session(part(), "plates")
        val plate = session.id("plate 7")
        val (computed, meshed) = session.costOf { update(plate) { it.copy(priority = 5) } }
        // Placed after its hole and pocket, it is made whole: they now meet nothing; every other plate is as it was.
        assertEquals(2 to 1, computed to meshed)
    }

    @Test
    fun suppressingACutComputesWhatFollowsOnItsPlateAlone() {
        val session = Session(part(), "plates")
        val hole = session.id("hole 2")
        val (computed, meshed) = session.costOf { update(hole) { it.copy(suppressed = true) } }
        assertEquals(1 to 1, computed to meshed, "the pocket on the plate the hole left; that plate meshed again")
        val (back, again) = session.costOf { update(hole) { it.copy(suppressed = false) } }
        assertEquals(0, back, "applied again, the hole and the pocket after it are as they were before: taken as they were")
        assertEquals(1, again, "that plate meshed again")
    }

    @Test
    fun theListAndTheInspectorComposeOnlyTheRowsAnEditChanges() = uiTest {
        val session = Session(part(), "plates")
        session.view.select(Selection.Feature(session.id("plate 0")))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        // Each edit, and how many volume rows it composes again: those whose words it changed, never every row in view. A
        // depth dragged is shown in no row, nor a priority, which only moves the row.
        val edits = listOf<Triple<String, Int, Session.() -> Unit>>(
            Triple("drag", 0) { dragTo(id("plate 6"), listOf(Change(Target.Size(SizeField.DISTANCE), "12 mm"))) },
            Triple("parameter", 0) { setParameter("thickness", "12 mm") },
            Triple("priority", 1) { update(id("plate 7")) { it.copy(priority = 5) } },
            Triple("suppress", 2) { update(id("hole 2")) { it.copy(suppressed = true) } },
        )
        for ((name, rows, edit) in edits) {
            PanelWork.by.clear()
            session.edit()
            mainClock.advanceTimeByFrame()
            waitForIdle()
            assertEquals(rows, PanelWork.by["VolumeRow"] ?: 0, "$name: ${PanelWork.by}")
            assertEquals(null, PanelWork.by["FeatureInspector"], "$name: plate 0's inspector composed again for an edit elsewhere")
        }
    }
}
