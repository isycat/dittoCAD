package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A volume copied and pasted comes with what is its own, what acts on it alone after it, as a fillet or a face's
 * extension, in one composite element named for it, each naming the copies; what acts on other volumes too stays.
 */
class CopyVolumeWithItsOwnTest {
    private val part = Part()
        .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        .adding("raise", FaceMoveFeature(FaceReference("F1.top"), "5 mm")).first
        .adding(
            "round",
            BlendFeature(listOf(EdgeReference(FaceReference("F1.top"), FaceReference("F1.side0"))), "2 mm", BlendShape.FILLET),
        ).first
        .adding(
            "other",
            ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "30 mm"), "20 mm", origin = listOf("60 mm", "0 mm", "0 mm")),
        ).first
        .adding(
            "slot",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("80 mm", "4 mm"),
                "-30 mm",
                origin = listOf("-5 mm", "13 mm", "40 mm"),
                operation = Operation.Cut(),
            ),
        ).first
    private val session = Session(part, "copy")
    private val workspace = Workspace(session)

    @Test
    fun aVolumePastesWithItsOwnFeaturesInAnElementOfItsOwn() {
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(workspace.runCommand(Commands.COPY), "copied")
        assertTrue(workspace.runCommand(Commands.PASTE), "pasted")
        val element = (session.view.selection as? Selection.Element)?.id ?: error("pasted as ${session.view.selection}")
        assertTrue(session.part.elementsById.getValue(element).name.startsWith("block"), "named for the volume")
        val inside = session.part.features.filter { it.element == element }
        assertEquals(
            listOf("block", "raise", "round"),
            inside.map { it.name.substringBefore(" ") },
            "the volume with what acts on it alone; the slot cuts the other too",
        )
        val copy = inside.first().id
        val raise = inside[1].definition as FaceMoveFeature
        assertEquals("${copy.value}.top", raise.face.value, "the extension of the copy's top, not the original's")
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        assertEquals(2, session.evaluation.bodies.keys.count { it.creator == copy || it.creator == FeatureId("F1") }, "two blocks")
    }
}
