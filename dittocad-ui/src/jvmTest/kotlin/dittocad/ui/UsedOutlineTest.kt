package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchFeature
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Report 352, as a user works: a sketch on a face uses the face's outline, extrudes it, follows the face, and unlinks. */
class UsedOutlineTest {
    private val plate = FeatureId("F1")
    private val part = Session(
        Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm")).first,
        "plate",
    )
    private val workspace = Workspace(part)

    private fun sketch() = checkNotNull(part.view.sketch.feature)

    private fun definition() = (part.part.feature(sketch()).definition as SketchFeature).sketch

    private fun widen(width: String) = part.change(
        part.part.updating(plate) { feature: Feature ->
            feature.copy(
                definition = (feature.definition as ExtrudeFeature).copy(profile = ProfileDefinition.Rectangle(width, "30 mm")),
            )
        },
    )

    @Test
    fun theFacesOutlineIsUsedOnceExtrudesFollowsTheFaceAndUnlinks() {
        part.newSketch(faceLink = FaceLink(BodyId(plate.value), "${plate.value}.top"))
        val sketch = sketch()
        assertTrue(workspace.runCommand(SketchCommands.USE_OUTLINE), "a sketch on a face can use its outline")
        assertEquals(4, definition().curves.size)
        assertEquals(4, definition().constraints.count { it is SketchConstraint.UsesEdge })
        assertFalse(
            workspace.commands.first {
                it.id == SketchCommands.USE_OUTLINE
            }.available(workspace),
            "every edge is used: nothing more to use",
        )
        assertEquals(0, part.evaluation.sketches.getValue(sketch).freedom.count, "the face holds the outline fully")
        part.sweepSketch(sketch, Sweep.EXTRUDE)
        val raised = part.part.features.last().id
        fun volume() = MassProperties.of(
            part.evaluation.bodies.values.first {
                it.faces.any { face -> face.name.value.startsWith(raised.value) }
            },
        ).volume
        val first = volume()
        widen("50 mm")
        assertTrue(abs(volume() / first - 50.0 / 40.0) < 1e-9, "what the outline extrudes grew with the face: $first, ${volume()}")
        // Unlinked, the outline stays where the face left it.
        part.openSketch(sketch)
        part.view.sketch.picked = definition().curves.map { SketchItem.Curve(it.id) }
        assertTrue(workspace.runCommand(SketchCommands.UNLINK_CURVES))
        assertTrue(definition().constraints.none { it is SketchConstraint.UsesEdge })
        val unlinked = volume()
        widen("60 mm")
        assertTrue(abs(volume() - unlinked) < 1e-9, "the unlinked outline no longer follows the face")
        assertEquals(emptyList(), part.evaluation.problems)
    }
}
