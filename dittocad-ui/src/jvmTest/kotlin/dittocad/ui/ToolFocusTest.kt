package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Datum
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPointId
import dittocad.model.document.SweepFeature
import dittocad.model.document.sphere
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Every tool made around a value opens that value with the keyboard as it is made, through the one way all tools open
 * ([made]): what is typed next replaces it, and Enter takes it and closes the tool, as Enter with nothing typed does.
 * Each kind [leadingSize] gives a value is made here, on the model where its size is drawn there, in the inspector
 * where not.
 */
@OptIn(ExperimentalTestApi::class)
class ToolFocusTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)

    /** A sketch on XZ of one 30 mm line up from the origin: a path square to XY, for a sweep. */
    private val path = SketchDefinition(plane = SketchPlane.XZ).addingPoint(0.0, 0.0).let { (drawn, from) ->
        drawn.addingPoint(0.0, 30.0).let { (with, to) -> with.addingCurve { SketchCurve.Line(it, from, to) }.first }
    }

    /** A 4 mm square on XY with its corner at ([x], [y]). */
    private fun square(x: Double, y: Double) = listOf(x to y, x + 4.0 to y, x + 4.0 to y + 4.0, x to y + 4.0)
        .fold(SketchDefinition() to emptyList<SketchPointId>()) { (drawn, ids), (px, py) ->
            drawn.addingPoint(px, py).let { (with, id) -> with to ids + id }
        }.let { (drawn, corners) ->
            corners.indices.fold(drawn) { next, i ->
                next.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % corners.size]) }.first
            }
        }

    /** One of each kind of tool made around a value, with the value typed into it, each on the 40 mm block. */
    private fun kinds(pathSketch: FeatureId, ringSketch: FeatureId, section: FeatureId): List<Pair<FeatureDefinition, String>> {
        val top = FaceReference("F1.top")
        val box = ProfileDefinition.Rectangle("4 mm", "4 mm")
        val edge = EdgeReference(top, FaceReference("F1.side0"))
        val curves = session.part.feature(pathSketch).let { (it.definition as SketchFeature).sketch.curves.map { c -> c.id } }
        return listOf(
            ExtrudeFeature(box, "5 mm") to "7",
            FaceMoveFeature(top, "1 mm") to "3",
            PatternFeature(FeatureId("F1"), Placement.Along()) to "3",
            RevolveFeature(ProfileDefinition.Sketched(ringSketch)) to "90",
            ShellFeature("2 mm", open = listOf(top)) to "3",
            DraftFeature(listOf(FaceReference("F1.side0"))) to "5",
            BlendFeature(listOf(edge), "2 mm", BlendShape.FILLET) to "3",
            BlendFeature(listOf(edge), "2 mm", BlendShape.CHAMFER) to "3",
            sphere("5 mm") to "6",
            ConstructionFeature(Datum.Plane()) to "4",
            SweepFeature(ProfileDefinition.Sketched(section), PathReference.Curves(pathSketch, curves)) to "0.5",
        )
    }

    /** [id] made as a command makes it: its value open, and, the command ended, open as a tool. */
    private fun open(id: FeatureId) {
        session.made(id)
        session.openMadeAsTool()
    }

    private fun ComposeUiTest.focusedField(label: String) = onAllNodes(textOf(hasTestTag("$NUMBER_FIELD:$label")) and isFocused())

    @Test
    fun everyToolMadeAroundAValueOpensItWithTheKeyboardAndTypingSetsIt() = uiTest {
        session.change(session.part.adding("path", SketchFeature(path)).first)
        val pathSketch = session.part.features.last().id
        // A square 50 mm along x, to turn about the sketch's y axis; one round the path's start, to sweep along it.
        session.change(session.part.adding("ring", SketchFeature(square(50.0, 0.0))).first)
        val ringSketch = session.part.features.last().id
        session.change(session.part.adding("section", SketchFeature(square(-2.0, -2.0))).first)
        val section = session.part.features.last().id
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val made = kinds(pathSketch, ringSketch, section)
        made.forEach { (definition, typed) ->
            val before = session.document
            fun make() {
                if (definition is ConstructionFeature) {
                    assertNotNull(session.addConstruction("made", ConstructionPick.OnFace(FaceLink(BodyId("F1"), "F1.top"))))
                } else {
                    session.change(session.part.adding("made", definition).first)
                }
            }
            make()
            val id = session.part.features.last().id
            val field = assertNotNull(leadingSize(session.part.feature(id).definition))
            open(id)
            waitForIdle()
            val focused = focusedField(field.label).fetchSemanticsNodes()
            assertEquals(1, focused.size, "${definition::class.simpleName}: its ${field.label} has the keyboard as it opens")
            focusedField(field.label).onFirst().performTextInput(typed)
            focusedField(field.label).onFirst().performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            // A face move of a face its own volume holds is that face's own place moved once applied (report 166).
            val written = session.part.featureOrNull(id)?.let { leadingValue(it.definition) }
                ?: session.part.feature(FeatureId("F1")).faceLocations.single().location.single { !it.startsWith("0") }
            assertTrue(written.startsWith(typed), "${definition::class.simpleName}: typing $typed and Enter wrote $written")
            assertEquals(null, session.openTool(), "${definition::class.simpleName}: Enter in its value closes its tool")
            session.undo()
            session.view.select(Selection.Empty)
            waitForIdle()
            assertEquals(before, session.document, "${definition::class.simpleName}: one undo takes it back")
            // Made again, Enter with nothing typed keeps it as made and closes its tool.
            make()
            val kept = session.part.features.last().id
            open(kept)
            waitForIdle()
            focusedField(field.label).onFirst().performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(null, session.openTool(), "${definition::class.simpleName}: Enter with nothing typed closes its tool")
            val placed = definition is FaceMoveFeature && session.part.feature(FeatureId("F1")).faceLocations.isNotEmpty()
            assertTrue(
                session.part.featureOrNull(kept) != null || placed,
                "${definition::class.simpleName}: Enter with nothing typed keeps it",
            )
            session.undo()
            session.view.select(Selection.Empty)
            waitForIdle()
            assertEquals(before, session.document, "${definition::class.simpleName}: kept as made, one undo takes it back")
            // Made again, one Escape in the value it opens takes the tool back, with nothing left to undo.
            make()
            open(session.part.features.last().id)
            waitForIdle()
            focusedField(field.label).onFirst().performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertEquals(null, session.openTool(), "${definition::class.simpleName}: Escape closes its tool")
            assertEquals(before, session.document, "${definition::class.simpleName}: Escape takes it back")
        }
    }
}
