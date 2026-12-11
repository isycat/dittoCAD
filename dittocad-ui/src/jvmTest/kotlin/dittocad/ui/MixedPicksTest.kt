package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.VertexKey
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Faces, edges and vertices picked together, with what lies between two of them: distances and angles. */
@OptIn(ExperimentalTestApi::class)
class MixedPicksTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val pickables = Pickables(sample.view.shown)

    // The plate is 70 by 40, 20 thick, from the origin, with a hole of radius 8 through it.
    private val top = flat(Vec3.Z, Vec3(35.0, 20.0, 20.0))
    private val bottom = flat(-Vec3.Z, Vec3(35.0, 20.0, 0.0))
    private val bottomFront = edge(Vec3(0.0, 0.0, 0.0), Vec3(70.0, 0.0, 0.0))
    private val topFront = edge(Vec3(0.0, 0.0, 20.0), Vec3(70.0, 0.0, 20.0))
    private val upright = edge(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 0.0, 20.0))

    private fun flat(normal: Vec3, on: Vec3): FaceKey = sample.view.shown.faces.first { key ->
        val plane = key.face.surface as? Plane
        key.body == PLATE && plane != null && kotlin.math.abs(plane.signedDistance(on)) < 1e-9 &&
            key.face.normalAt(on).distanceTo(normal) < 1e-9
    }

    private fun edge(from: Vec3, to: Vec3): EdgeKey = pickables.edges.map { it.key }
        .first { it.body == PLATE && setOf(it.edge.startVertex.position, it.edge.endVertex.position) == setOf(from, to) }

    private fun vertex(at: Vec3): VertexKey = pickables.vertices.keys.first { it.body == PLATE && it.vertex.position == at }

    private fun measured(a: Pick, b: Pick) = between(a, b, Notation.ON_MODEL)

    @Test
    fun shiftAddsAPickOfAnyKindAndTakesItOutAgain() {
        val view = sample.view
        val corner = vertex(Vec3(0.0, 0.0, 0.0))
        view.select(Pick.OnFace(top))
        view.select(Pick.OnEdge(bottomFront), adding = true)
        assertEquals(Selection.Mixed(listOf(top), listOf(bottomFront), emptyList()), view.selection)
        view.select(Pick.OnVertex(corner), adding = true)
        assertEquals(Selection.Mixed(listOf(top), listOf(bottomFront), listOf(corner)), view.selection)
        assertEquals("1 face, 1 edge, 1 vertex", describe(sample, view.selection))
        view.select(Pick.OnFace(top), adding = true)
        view.select(Pick.OnEdge(bottomFront), adding = true)
        assertEquals(Selection.Vertices(listOf(corner)), view.selection, "one kind left is that kind alone")
    }

    @Test
    fun aVertexAndAFaceShowTheDistanceSquareToTheFace() {
        val span = assertIs<Annotation.Span>(measured(Pick.OnFace(top), Pick.OnVertex(vertex(Vec3(70.0, 40.0, 0.0)))).single())
        assertEquals("20", span.text)
        assertEquals(Vec3(70.0, 40.0, 0.0), span.from)
        assertEquals(0.0, span.to.distanceTo(Vec3(70.0, 40.0, 20.0)), 1e-9)
        val away = span.away!!
        assertEquals(0.0, away dot Vec3.Z, 1e-12, "set off over the face")
        assertTrue(away.x > 0 && away.y > 0, "out from the face's middle, past the corner")
        val onIt = assertIs<Annotation.Span>(measured(Pick.OnVertex(vertex(Vec3(0.0, 0.0, 20.0))), Pick.OnFace(top)).single())
        assertEquals("0", onIt.text, "a vertex of the face is no distance from it, in either order")
    }

    @Test
    fun aVertexAndAnEdgeShowTheDistanceSquareToItsLine() {
        val span = assertIs<Annotation.Span>(measured(Pick.OnEdge(topFront), Pick.OnVertex(vertex(Vec3(0.0, 40.0, 20.0)))).single())
        assertEquals("40", span.text)
        assertEquals(0.0, span.to.distanceTo(Vec3(0.0, 0.0, 20.0)), 1e-9)
        assertEquals(0.0, span.away!!.distanceTo(-Vec3.X), 1e-12, "past the end of the edge its foot is nearer")
    }

    @Test
    fun anEdgeAlongAFaceShowsTheDistanceBetweenThem() {
        val span = assertIs<Annotation.Span>(measured(Pick.OnFace(top), Pick.OnEdge(bottomFront)).single())
        assertEquals("20", span.text)
        assertTrue(span.from == Vec3(0.0, 0.0, 0.0) || span.from == Vec3(70.0, 0.0, 0.0), "from an end of the edge, not ${span.from}")
        assertEquals(0.0, span.away!!.distanceTo(if (span.from.x == 0.0) -Vec3.X else Vec3.X), 1e-12, "set off past that end")
        // The hole's round edge in the plate's top lies in a plane the bottom face is parallel to.
        val rim = pickables.edges.map { it.key }.first {
            it.body == PLATE && (it.edge.curve as? Circle)?.radius == 8.0 &&
                it.edge.midpoint.z == 20.0
        }
        assertEquals("20", assertIs<Annotation.Span>(measured(Pick.OnEdge(rim), Pick.OnFace(bottom)).single()).text)
    }

    @Test
    fun anEdgeAlongTheAxisOfARoundFaceShowsHowFarItStandsFromIt() {
        val hole = sample.view.shown.faces.first { it.body == PLATE && (it.face.surface as? Cylinder)?.radius == 8.0 }
        val frame = (hole.face.surface as Cylinder).frame
        val span = assertIs<Annotation.Span>(measured(Pick.OnFace(hole), Pick.OnEdge(upright)).single())
        val expected = hypot(frame.origin.x, frame.origin.y) - 8.0
        assertEquals(Notation.ON_MODEL.length(expected), span.text)
        assertEquals(expected, span.from.distanceTo(span.to), 1e-9)
    }

    @Test
    fun anEdgeLeaningOnAFlatFaceShowsTheAngleBetweenThemWhereItMeetsThePlane() {
        val angle = assertIs<Annotation.Angle>(measured(Pick.OnFace(top), Pick.OnEdge(upright)).single())
        assertEquals(Notation.ON_MODEL.angle(PI / 2), angle.text)
        assertEquals(Vec3(0.0, 0.0, 20.0), angle.vertex)
        assertEquals(-Vec3.Z, angle.from, "along the edge, towards it")
        assertEquals(0.0, angle.to dot Vec3.Z, 1e-12, "over the face")
        assertEquals(6.0, angle.radius, 1e-12)
    }

    @Test
    fun aFaceAndAVertexPickedOnTheModelShowTheDistanceInTheInspector() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val model = onNodeWithContentDescription("model view")
        fun at(camera: Camera, point: Vec3, width: Int, height: Int) =
            camera.project(point, width, height)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        model.performMouseInput { click(at(sample.view.camera, Vec3(20.0, 20.0, 20.0), width, height)) }
        waitForIdle()
        assertEquals(Selection.Faces(listOf(top)), sample.view.selection)
        model.performMultiModalInput {
            key { keyDown(Key.ShiftLeft) }
            mouse { click(at(sample.view.camera, Vec3(0.0, 0.0, 0.0), width, height) + Offset(2f, -1f)) }
            key { keyUp(Key.ShiftLeft) }
        }
        waitForIdle()
        assertEquals(Selection.Mixed(listOf(top), emptyList(), listOf(vertex(Vec3(0.0, 0.0, 0.0)))), sample.view.selection)
        onNodeWithText("1 face, 1 vertex of ", substring = true).assertExists()
        onNodeWithText("Distance").assertExists()
        assertTrue(Units.shown.length(20.0).startsWith("20"))
        onNodeWithText(drawn(Units.shown.length(20.0))).assertExists()
    }

    @Test
    fun ctrlAddsAPickOnTheModelAsShiftDoesAndTakesItOutAgain() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val model = onNodeWithContentDescription("model view")
        fun at(point: Vec3, width: Int, height: Int) =
            sample.view.camera.project(point, width, height)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        fun ctrlClick(point: Vec3, nudge: Offset = Offset.Zero) {
            model.performMultiModalInput {
                key { keyDown(Key.CtrlLeft) }
                mouse { click(at(point, width, height) + nudge) }
                key { keyUp(Key.CtrlLeft) }
            }
            waitForIdle()
        }
        model.performMouseInput { click(at(Vec3(20.0, 20.0, 20.0), width, height)) }
        waitForIdle()
        ctrlClick(Vec3(0.0, 0.0, 0.0), Offset(2f, -1f))
        val corner = vertex(Vec3(0.0, 0.0, 0.0))
        assertEquals(Selection.Mixed(listOf(top), emptyList(), listOf(corner)), sample.view.selection, "Ctrl adds")
        // Past the double-click window, so the second click is a click of its own.
        mainClock.advanceTimeBy(1_000)
        ctrlClick(Vec3(0.0, 0.0, 0.0), Offset(2f, -1f))
        assertEquals(Selection.Faces(listOf(top)), sample.view.selection, "and Ctrl again takes it out")
    }

    private companion object {
        const val PLATE = "F1"
    }
}
