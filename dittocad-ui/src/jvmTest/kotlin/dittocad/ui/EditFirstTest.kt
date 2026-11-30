package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

/**
 * A drag edits what already defines the thing before it adds anything (owner reports 281, 283): for each kind of
 * element, a picked face of it drags that element's own number, and the elements list keeps what it had.
 */
class EditFirstTest {
    /** [session]'s picked [face] dragged 3 mm out: the feature its handle edits, and whether the elements list grew. */
    private fun dragged(session: Session, face: FaceKey): Pair<FeatureId?, Boolean> {
        session.view.select(face)
        val (key, handles) = assertNotNull(handlesShown(session), "the face has a handle")
        val handle = handles.first()
        val before = session.part.features.size
        session.dragTo(key, checkNotNull(handle.drag(handle.length + 3.0)))
        return key to (session.part.features.size > before)
    }

    private fun Session.face(body: String, where: (FaceKey) -> Boolean) = scene.faces.first {
        (it.body == body || makerOf(it.face.name).value == body) && where(it)
    }

    private fun FaceKey.facing(direction: Vec3) =
        face.surface is Plane && face.normalAt(face.edges.first().startVertex.position).dot(direction) > 0.99

    @Test
    fun anExtrusionsTopDragsItsDepthThoughALaterCutTrimmedIt() {
        val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)
        val (key, grew) = dragged(sample, sample.face("F1") { it.facing(Vec3.Z) && it.face.name.value == "F1.top" })
        assertEquals(FeatureId("F1"), key, "the plate's own depth, though the hole notches its top")
        assertEquals(false, grew, "no element added")
        assertEquals("23 mm", sample.part.parameters.single { it.name == "thickness" }.expression, "the plate alone reads it")
    }

    @Test
    fun anExtrusionsSideDragsItsSize() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val (key, grew) = dragged(sample, sample.face("F1") { it.face.name.value == "F1.side0" })
        assertEquals(FeatureId("F1") to false, key to grew)
    }

    @Test
    fun aCirclesWallDragsItsRadius() {
        val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)
        val (key, grew) = dragged(sample, sample.face("F1") { it.face.surface is Cylinder })
        assertEquals(FeatureId("F3") to false, key to grew, "the hole's radius")
        assertEquals("11 mm", sample.part.parameters.single { it.name == "hole" }.expression)
    }

    @Test
    fun aCodeVolumesFaceDragsItsOwnHandle() {
        val source = "val width by param(40.mm)\nvolume(\"b\", box(width, 30.mm, 20.mm))\n"
        val (part, id) = Part().adding("b", CodeFeature(source))
        val session = Session(part, "code")
        val (key, grew) = dragged(session, session.face(id.value) { it.facing(Vec3.X) })
        assertEquals(id to false, key to grew)
        assertEquals(true, "param(43" in (session.part.feature(id).definition as CodeFeature).source)
    }

    @Test
    fun aSketchedWallDragsItsSketch() {
        val corners = listOf(20.0 to 0.0, 20.0 to 10.0, 0.0 to 10.0)
        val ids = listOf(SketchPointId.ORIGIN) + (2..4).map { SketchPointId("P$it") }
        val lines = (0..3).map { SketchCurve.Line(SketchCurveId("C${it + 5}"), ids[it], ids[(it + 1) % 4]) }
        val sketch = SketchDefinition(
            SketchPlane.XY,
            points = corners.mapIndexed { i, (x, y) -> SketchPoint(ids[i + 1], x, y) },
            curves = lines,
            constraints = listOf(
                SketchConstraint.Horizontal(lines[0].id),
                SketchConstraint.Vertical(lines[1].id),
                SketchConstraint.Horizontal(lines[2].id),
                SketchConstraint.Vertical(lines[3].id),
                SketchConstraint.VerticalDistance(ids[0], ids[3], "10 mm"),
                SketchConstraint.HorizontalDistance(ids[0], ids[1], "20 mm"),
            ),
            nextId = 9,
        )
        val (withSketch, drawn) = Part().adding("profile", SketchFeature(sketch))
        val (part, extrusion) = withSketch.adding("box", ExtrudeFeature(ProfileDefinition.Sketched(drawn), "10 mm"))
        val session = Session(part, "sketched")
        val before = session.part.feature(drawn)
        val (key, grew) = dragged(session, session.face(extrusion.value) { it.facing(Vec3.X) })
        assertEquals(extrusion to false, key to grew)
        assertNotEquals(before, session.part.feature(drawn), "the sketch's wall moved")
    }

    @Test
    fun aParameterOthersReadStaysAndTheElementsOwnNumberIsSet() {
        val part = Part().withParameter("t", "10 mm")
            .adding("first", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "t")).first
            .adding(
                "second",
                ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "t", origin = listOf("50 mm", "0 mm", "0 mm")),
            ).first
        val session = Session(part.unlocking("t"), "shared")
        val (key, grew) = dragged(session, session.face("F1") { it.face.name.value == "F1.top" })
        assertEquals(FeatureId("F1") to false, key to grew)
        assertEquals("10 mm", session.part.parameters.single().expression, "the shared parameter as it was")
        assertEquals("13 mm", (session.part.feature(FeatureId("F1")).definition as ExtrudeFeature).distance)
        assertEquals("t", (session.part.feature(FeatureId("F2")).definition as ExtrudeFeature).distance)
    }

    @Test
    fun aCodeVolumesFaceDragsTheNumberItsScriptWritesForIt() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        // The block's top: its script writes its height, 20.mm, so the drag edits that number and adds nothing.
        val (key, added) = dragged(sample, sample.face("F2") { it.facing(Vec3.Z) })
        assertEquals(FeatureId("F2") to false, key to added)
        assertEquals(false, "20.mm" in (sample.part.feature(FeatureId("F2")).definition as CodeFeature).source)
    }

    @Test
    fun aFaceMovedBeforeDragsItsOwnPlaceAgain() {
        val sample = Session(sampleWithRisingBlock(), SampleModel.TITLE)
        // The block's top: a parameter of the part sets its height, no handle of the script's moves it, so a drag moves
        // the block's own top, adding nothing (report 166).
        val top = { sample.face("F2") { it.facing(Vec3.Z) } }
        val rows = sample.part.features.size
        val (first, added) = dragged(sample, top())
        assertEquals(null to false, first to added)
        val (again, grew) = dragged(sample, top())
        assertEquals(null to false, again to grew, "its place edited again")
        assertEquals(rows, sample.part.features.size, "no extension or cut added")
        assertEquals(1, sample.part.feature(FeatureId("F2")).faceLocations.size, "one place, held by the block")
    }
}
