package dittocad.ui

import androidx.compose.material3.darkColorScheme
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.viewport.Annotation
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Grey means a size cannot be acted on: a size that can be typed into or dragged is drawn in the sizes' colour, and a
 * size measured off what is picked is typed into wherever a face can move to set it: a sketched disc's top face's
 * radius, a round edge's radius, as its straight sizes are.
 */
class MeasuredSizesTypedTest {
    // A disc sketched as a circle of radius 29.9248 at the origin, extruded 10 mm.
    private fun disc(): Session {
        val (withCentre, centre) = SketchDefinition().addingPoint(0.0, 0.0)
        val circle = withCentre.addingCurve { SketchCurve.Circle(it, centre, RADIUS) }.first
        val (sketched, sketch) = Part().adding("disc sketch", SketchFeature(circle))
        return Session(sketched.adding("disc", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm")).first, "disc")
    }

    private fun Session.volume() = evaluation.bodies.values.sumOf { MassProperties.of(it).volume }

    private fun Session.top(): FaceKey = scene.faces.single { key ->
        val up = (key.face.surface as? Plane)?.frame?.z?.let { it.z > 0.5 } == true
        up && key.face.edges.all { edge -> edge.startVertex.position.z > 5.0 }
    }

    @Test
    fun aDiscsTopFaceRadiusIsTypedAndSetsTheDisc() {
        val session = disc()
        val top = session.top()
        session.view.select(top)
        val radius = mainSizes(top, { Over.AIR }, session.view.camera.up, Units.onModel).orEmpty()
            .filterIsInstance<Annotation.Radius>().single()
        val size = assertNotNull(session.faceRadiusSize(top, radius, 0), "the top's radius is typed into, not only shown")
        assertEquals(SizeField.RADIUS.label, size.label)
        assertTrue(!drawnDriven(radius, emptyList(), blended = false) && drawnDriven(radius, listOf(size), blended = false))
        session.setShownSize(top, featureOf(session.view.selection), size, "35 mm")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(PI * 35.0 * 35.0 * 10.0, session.volume(), 1e-3, "the disc is 35 mm in radius")
    }

    @Test
    fun aRoundEdgesRadiusIsTypedAndSetsTheDisc() {
        val session = disc()
        val rim = session.top().face.edges.single { it.curve is Circle }
        val faces = session.evaluation.bodies.getValue(BodyId("F2")).faces.filter { rim in it.edges }.map { it.name }.toSet()
        session.view.select(Selection.Edges(listOf(EdgeKey("F2", rim, faces))))
        val size = assertNotNull(session.pickedSpanSize(), "the rim's radius is typed into")
        assertTrue(size.annotation is Annotation.Radius)
        session.setShownSize(null, null, size, "20 mm")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(PI * 20.0 * 20.0 * 10.0, session.volume(), 1e-3)
    }

    @Test
    fun severalPickedFacesSizesAreTypedAndSetTheVolume() {
        // A disc's top and bottom picked: their radius is typed into where it is drawn, and sets the disc.
        val session = disc()
        val flat = session.scene.faces.filter { it.face.surface is Plane }
        assertEquals(2, flat.size)
        session.view.select(Selection.Faces(flat))
        val (sizes, set) = shownSizes(session)
        val radius = assertNotNull(sizes.firstOrNull { it.annotation is Annotation.Radius }, "the radius is typed into: $sizes")
        assertTrue(
            annotationsOf(session, sizes).filterIsInstance<Annotation.Radius>().none {
                sameRadius(radius.annotation as Annotation.Radius, it)
            },
            "drawn once, as the size to type",
        )
        set(radius, "35 mm")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(PI * 35.0 * 35.0 * 10.0, session.volume(), 1e-3, "the disc is 35 mm in radius")
    }

    @Test
    fun severalPickedFacesStraightSizesAreTypedToo() {
        // A 60 by 40 plate 10 thick: its top and its side picked, the size they share is typed into and sets the plate.
        val session = Session(Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "10 mm")).first, "plate")
        val outward = session.scene.faces.associateWith { it.face.normalAt(it.face.edges.first().midpoint) }
        val top = outward.entries.first { it.value.z > 0.9 }.key
        val side = outward.entries.first { it.value.y < -0.9 }.key
        session.view.select(Selection.Faces(listOf(top, side)))
        val (sizes, set) = shownSizes(session)
        val sixty = sizes.firstOrNull { size ->
            (size.annotation as? Annotation.Span)?.let { abs(it.from.distanceTo(it.to) - 60.0) < 1e-9 } ==
                true
        }
        val width = assertNotNull(sixty, "the width is typed into: $sizes")
        set(width, "70 mm")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(70.0 * 40.0 * 10.0, session.volume(), 1e-6, "the plate is 70 wide")
    }

    /** The sizes the viewport draws to type into for what [session] has picked, and how one is set. */
    private fun shownSizes(session: Session): Pair<List<DrivenSize>, (DrivenSize, String) -> Unit> {
        val aim = Aim(session.view.shown, Picking(session.view.shown), session.view.camera, WIDTH to HEIGHT, SNAP)
        return sizesShown(session, session.evaluation.parameters.inScope, aim, overOf(session, aim), LABEL_PX)
    }

    @Test
    fun sizesThatCanBeActedOnAreNeverGreyAndOnlyThoseThatCannotAre() {
        val colours = darkColorScheme()
        assertEquals(
            listOf(SizeLook.INFORMATION, SizeLook.INTERACTIVE, SizeLook.INTERACTIVE, SizeLook.INTERACTIVE),
            SizeLook.of(shown = 1, live = 1, driven = 2),
            "what is only shown, then what is being set now and what is typed into",
        )
        assertEquals(colours.primary, lineColour(SizeLook.INTERACTIVE, colours))
        assertEquals(colours.primary, textColour(SizeLook.INTERACTIVE, colours))
        assertNotEquals(colours.primary, lineColour(SizeLook.INFORMATION, colours))
        assertNotEquals(colours.primary, textColour(SizeLook.INFORMATION, colours))
    }

    private companion object {
        const val RADIUS = 29.9248
        const val WIDTH = 1200
        const val HEIGHT = 760
        const val SNAP = 10f
        const val LABEL_PX = 40f
    }
}
