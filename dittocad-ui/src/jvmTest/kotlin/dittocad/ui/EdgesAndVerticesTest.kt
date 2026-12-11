package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import dittocad.viewport.VertexKey
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Edges and vertices picked on the model as faces are, with what they measure (owner reports 36, 94 and 102). */
@OptIn(ExperimentalTestApi::class)
class EdgesAndVerticesTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val pickables = Pickables(sample.view.shown)

    // The plate is 70 by 40, 20 thick, from the origin; its top front edge runs along x at y 0, z 20.
    private val topFront = edge(Vec3(0.0, 0.0, 20.0), Vec3(70.0, 0.0, 20.0))
    private val topLeft = edge(Vec3(0.0, 0.0, 20.0), Vec3(0.0, 40.0, 20.0))
    private val topBack = edge(Vec3(0.0, 40.0, 20.0), Vec3(70.0, 40.0, 20.0))

    private fun edge(from: Vec3, to: Vec3): EdgeKey = pickables.edges.map { it.key }
        .first { it.body == PLATE && setOf(it.edge.startVertex.position, it.edge.endVertex.position) == setOf(from, to) }

    private fun vertex(at: Vec3): VertexKey = pickables.vertices.keys.first { it.body == PLATE && it.vertex.position == at }

    @Test
    fun anEdgeBoundsTwoFacesAndACornerJoinsThree() {
        assertEquals(2, pickables.facesOf(topFront).size)
        assertEquals(topFront.faces, pickables.facesOf(topFront).map { it.face.name }.toSet())
        assertEquals(3, pickables.vertices.getValue(vertex(Vec3(0.0, 0.0, 20.0))).size)
    }

    @Test
    fun thePointerPicksAVertexNearItThenAnEdgeThenTheFaceUnder() {
        val camera = sample.view.camera
        val aim = Aim(sample.view.shown, Picking(sample.view.shown), camera, WIDTH to HEIGHT, SNAP)
        fun at(point: Vec3) = camera.project(point, WIDTH, HEIGHT)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        fun pick(pixel: Offset) = pickables.pickAt(pixel, aim, { true }, VERTEX_REACH, EDGE_REACH)
        val corner = Vec3(0.0, 0.0, 20.0)
        assertEquals(Pick.OnVertex(vertex(corner)), pick(at(corner) + Offset(3f, 2f)))
        assertEquals(Pick.OnEdge(topFront), pick(at(Vec3(35.0, 0.0, 20.0)) + Offset(0f, 3f)))
        val top = assertIs<Pick.OnFace>(pick(at(Vec3(35.0, 20.0, 20.0)))).key
        assertEquals(Vec3.Z, top.face.normalAt(Vec3(35.0, 20.0, 20.0)))
        // The bottom's back edge lies behind the plate, seen from the front above: what is picked there is in front.
        val hidden = pick(at(Vec3(35.0, 40.0, 0.0)))
        assertNotEquals<Pick?>(Pick.OnEdge(edge(Vec3(0.0, 40.0, 0.0), Vec3(70.0, 40.0, 0.0))), hidden)
        assertIs<Pick.OnFace>(hidden)
        val unreachable = pickables.pickAt(at(corner), aim, { false }, VERTEX_REACH, EDGE_REACH)
        assertEquals(null, unreachable, "nothing out of reach is picked")
    }

    @Test
    fun shiftAddsAnEdgeOrTakesItOutAndAVertexJoinsThem() {
        val view = sample.view
        view.select(Pick.OnEdge(topFront))
        view.select(Pick.OnEdge(topLeft), adding = true)
        assertEquals(Selection.Edges(listOf(topFront, topLeft)), view.selection)
        view.select(Pick.OnEdge(topFront), adding = true)
        assertEquals(Selection.Edges(listOf(topLeft)), view.selection)
        val corner = vertex(Vec3(0.0, 0.0, 0.0))
        view.select(Pick.OnVertex(corner), adding = true)
        assertEquals(Selection.Mixed(emptyList(), listOf(topLeft), listOf(corner)), view.selection)
        view.select(Pick.OnVertex(corner))
        assertEquals(Selection.Vertices(listOf(corner)), view.selection, "a click without Shift starts afresh")
        view.select(null as Pick?)
        assertEquals(Selection.Empty, view.selection)
    }

    @Test
    fun severalEdgesSayTheirCountOnceAndHowLongTheyAreTogether() = uiTest {
        // Checked in the exe: a chain of 4 edges said only "4 edges", twice.
        sample.view.select(Selection.Edges(listOf(topFront, topLeft, topBack)))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        // Once, as the title, with the volume they are of linked (owner, 2026-11-24).
        onAllNodesWithText("3 edges of ").assertCountEquals(1)
        onAllNodesWithText("3 edges").assertCountEquals(0)
        onNodeWithText("Total length").assertExists()
    }

    @Test
    fun aPickedEdgeIsFoundAgainAfterAnEditMakesItsBodyAnew() {
        sample.view.select(Pick.OnEdge(topFront))
        sample.update(FeatureId("F1")) {
            it.copy(definition = (it.definition as ExtrudeFeature).withSize(SizeField.WIDTH, "80 mm"))
        }
        val again = assertIs<Selection.Edges>(sample.view.selection).edges.single()
        assertEquals(topFront.faces, again.faces)
        assertEquals(80.0, measuresOf(again.edge).length, 1e-9)
    }

    @Test
    fun anEdgeMeasuresItsLengthAndARoundOneItsRadiusAndSweep() {
        assertEquals(70.0, measuresOf(topFront.edge).length, 1e-12)
        // The hole's half circle in the plate's top, at the plate's right side.
        val arc = pickables.edges.map {
            it.key.edge
        }.first { (it.curve as? Circle)?.radius == 8.0 && it.midpoint.z == 20.0 && !it.isClosed }
        val measures = measuresOf(arc)
        assertEquals(8.0, measures.radius)
        assertEquals(PI, measures.sweep!!, 1e-9)
        assertEquals(8 * PI, measures.length, 1e-9)
    }

    @Test
    fun aPickedEdgeShowsItsLengthSetOffOutOfThePartBetweenItsFaces() {
        val size =
            assertIs<Annotation.Span>(
                edgeSizes(listOf(topFront), pickables::facesOf, sample.view.camera.facing, Notation.ON_MODEL).single(),
            )
        assertEquals("70", size.text)
        val away = size.away!!
        assertEquals(Vec3(0.0, -1.0, 1.0) / sqrt(2.0), away, "between the front's normal and the top's")
    }

    @Test
    fun twoEdgesShowTheAngleWhereTheyMeetOrTheDistanceBetweenThem() {
        val facing = sample.view.camera.facing
        val meeting = edgeSizes(listOf(topFront, topLeft), pickables::facesOf, facing, Notation.ON_MODEL)
        val angle = assertIs<Annotation.Angle>(meeting.single(), "meeting edges have no distance between them")
        assertEquals(Vec3(0.0, 0.0, 20.0), angle.vertex)
        assertEquals(PI / 2, relationOf(topFront.edge, topLeft.edge)!!.angle!!, 1e-12)
        assertEquals(0.0, angle.from.distanceTo(Vec3.X) + angle.to.distanceTo(Vec3.Y), 1e-12, "each arm along its edge")
        val parallel =
            assertIs<Annotation.Span>(edgeSizes(listOf(topFront, topBack), pickables::facesOf, facing, Notation.ON_MODEL).single())
        assertEquals("40", parallel.text)
        assertEquals(null, relationOf(topFront.edge, topBack.edge)!!.angle)
    }

    @Test
    fun aPickedVertexShowsWhereItIsAndTwoTheDistanceBetweenThem() {
        val note = assertIs<Annotation.Note>(vertexSizes(listOf(vertex(Vec3(0.0, 40.0, 20.0))), Notation.ON_MODEL).single())
        assertEquals("(0, 40, 20)", note.text)
        val between = vertexSizes(listOf(vertex(Vec3(0.0, 0.0, 0.0)), vertex(Vec3(0.0, 0.0, 20.0))), Notation.ON_MODEL)
        assertEquals("20", assertIs<Annotation.Span>(between.single()).text)
    }

    @Test
    fun anEdgeClickedOnTheModelIsPickedAndShiftAddsAnotherForTheAngle() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val model = onNodeWithContentDescription("model view")
        fun at(camera: Camera, point: Vec3, width: Int, height: Int) =
            camera.project(point, width, height)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat() + 2f) }
        model.performMouseInput { click(at(sample.view.camera, Vec3(35.0, 0.0, 20.0), width, height)) }
        waitForIdle()
        assertEquals(Selection.Edges(listOf(topFront)), sample.view.selection)
        // Titled without an article, wrapping, its volume a link (owner, 2026-11-16); where it runs and its faces below.
        onNodeWithText("Edge between top and front faces of ").assertExists()
        onNodeWithTag(MADE_BY).assertTextEquals("plate")
        listOf("Direction", "Start", "End", "Faces").forEach { onNodeWithText(it).assertExists() }
        assertEquals(2, onAllNodes(hasTestTag(FACE_LINK)).fetchSemanticsNodes().size, "the two faces it lies between")
        onNodeWithText("Length").assertExists()
        onNodeWithText(drawn("70 mm")).assertExists()
        model.performMultiModalInput {
            key { keyDown(Key.ShiftLeft) }
            mouse { click(at(sample.view.camera, Vec3(0.0, 20.0, 20.0), width, height)) }
            key { keyUp(Key.ShiftLeft) }
        }
        waitForIdle()
        assertEquals(Selection.Edges(listOf(topFront, topLeft)), sample.view.selection)
        onNodeWithText("Angle").assertExists()
        assertTrue(Units.shown.angle(PI / 2).startsWith("90"))
        onNodeWithText(Units.shown.angle(PI / 2)).assertExists()
    }

    private companion object {
        const val PLATE = "F1"
        const val WIDTH = 1200
        const val HEIGHT = 760
        const val SNAP = 10f
        const val VERTEX_REACH = 8f
        const val EDGE_REACH = 5f
    }
}
