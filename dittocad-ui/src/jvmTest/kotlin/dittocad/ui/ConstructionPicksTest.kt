package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.FeatureOutcome
import dittocad.viewport.EdgeKey
import dittocad.viewport.VertexKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Construction planes and lines placed from what is picked, rays, and extrusions run up to a picked face (owner report
 * 27), from the selection's actions and the inspector.
 */
@OptIn(ExperimentalTestApi::class)
class ConstructionPicksTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val plate get() = sample.evaluation.bodies.getValue(BodyId("F1"))

    private fun offered() = workspace.selectionActions().map { it.id }

    private fun added(): Pair<FeatureId, Datum> {
        val feature = sample.part.features.last()
        assertEquals(Selection.Feature(feature.id), sample.view.selection, "the new one is selected")
        return feature.id to (feature.definition as ConstructionFeature).datum
    }

    @Test
    fun aPlaneOnAFaceSquareToAnAxisIsOneOfTheModelsPlanesThroughACorner() {
        sample.view.select(sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") })
        assertTrue(workspace.runCommand(Commands.PLANE_ON_FACE))
        val (id, datum) = added()
        val plane = assertIs<Datum.Plane>(datum)
        assertEquals(SketchPlane.XY, plane.plane)
        assertEquals("20 mm", plane.origin[2], "through the top, 20 mm up")
        assertEquals(20.0, (sample.evaluation.datums[id] as DatumGeometry.Plane).frame.origin.z, 1e-9)
    }

    @Test
    fun aPlaneOnASlantedFaceGoesThroughThreeOfItsPoints() {
        val turned = Session(
            Part().adding("turned", CodeFeature("volume(\"b\", box(10.mm, 10.mm, 10.mm).rotateZ(30.deg))")).first,
            "turned",
        )
        val side = turned.scene.faces.first { key ->
            val normal = (key.face.surface as? Plane)?.frame?.z ?: return@first false
            abs(normal.z) < 1e-9 && abs(abs(normal.x) - 1) > 1e-3
        }
        val datum = assertIs<Datum.ThroughPoints>(ConstructionPicks.planeOn(side))
        turned.add("plane", ConstructionFeature(datum))
        val placed = turned.evaluation.datums.values.single() as DatumGeometry.Plane
        val normal = (side.face.surface as Plane).frame.z
        assertEquals(1.0, abs(placed.frame.z dot normal), 1e-6, "lying in the face's plane")
    }

    @Test
    fun threePointsPlaceAPlaneAndOneALine() {
        val corners = plate.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinctBy { it.position }
        val bottom = corners.filter { it.position.z == 0.0 }.take(3)
        sample.view.select(Selection.Vertices(bottom.map { VertexKey("F1", it, emptySet()) }))
        assertTrue(Commands.PLANE_THROUGH_POINTS in offered())
        assertTrue(workspace.runCommand(Commands.PLANE_THROUGH_POINTS))
        val (plane, through) = added()
        assertEquals(bottom.map { it.position.z }.map { "0 mm" }, assertIs<Datum.ThroughPoints>(through).points.map { it[2] })
        assertEquals(0.0, (sample.evaluation.datums[plane] as DatumGeometry.Plane).frame.origin.z, 1e-9)
        assertFalse(Commands.PLANE_ON_FACE in offered(), "a plane is not a face")
        // Three points on one line fix no plane.
        val (a, b) = plate.edges.first { it.curve is Line }.let { it.startVertex to it.endVertex }
        assertNull(ConstructionPicks.planeThrough(listOf(a.position, (a.position + b.position) / 2.0, b.position)))
        sample.view.select(Selection.Vertices(listOf(VertexKey("F1", corners.first(), emptySet()))))
        assertTrue(workspace.runCommand(Commands.LINE_THROUGH_POINT))
        val line = assertIs<Datum.Line>(added().second)
        assertEquals(Axis.Z, line.axis)
        assertEquals(Direction.BOTH, line.runs)
    }

    @Test
    fun aPointGoesAtTheMiddleOfPickedCornersOrFaces() {
        val corners = plate.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinctBy { it.position }
        val (a, b) = corners.take(2)
        sample.view.select(Selection.Vertices(listOf(a, b).map { VertexKey("F1", it, emptySet()) }))
        assertTrue(Commands.POINT_AT_MIDPOINT in offered())
        assertFalse(Commands.POINT_AT_CENTROID in offered(), "two corners have a midpoint, not a centroid")
        assertTrue(workspace.runCommand(Commands.POINT_AT_MIDPOINT))
        val (id, point) = added()
        assertIs<Datum.Between>(point, "linked to the two corners (report 532)")
        assertEquals(0.0, (sample.evaluation.datums[id] as DatumGeometry.Point).at.distanceTo((a.position + b.position) / 2.0), 1e-4)
        sample.view.select(Selection.Vertices(listOf(VertexKey("F1", a, emptySet()))))
        assertFalse(Commands.POINT_AT_MIDPOINT in offered(), "one corner is the point itself")
    }

    /** Owner report 532: a point at a midpoint follows the corners, or the edge, it was placed between. */
    @Test
    fun aPointAtAMidpointFollowsItsCornersAndEdges() {
        val (low, high) = plate.bounds.min to plate.bounds.max
        val corners = plate.edges.flatMap { listOf(it.startVertex, it.endVertex) }
        val ends = listOf(low, high).map { at -> corners.first { (it.position - at).length <= 1e-9 } }
        sample.view.select(Selection.Vertices(ends.map { VertexKey("F1", it, emptySet()) }))
        assertTrue(workspace.runCommand(Commands.POINT_AT_MIDPOINT))
        val (between, _) = added()
        val upright = plate.edges.first { edge ->
            edge.curve is Line && (edge.endVertex.position - edge.startVertex.position).let { abs(it.x) + abs(it.y) == 0.0 }
        }
        sample.view.select(Selection.Edges(listOf(EdgeKey("F1", upright, emptySet()))))
        assertTrue(workspace.runCommand(Commands.POINT_AT_MIDPOINT))
        val (middle, datum) = added()
        assertIs<Datum.Between>(datum, "linked to the edge")
        val height = high.z - low.z
        sample.update(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "${height * 2} mm")) }
        val point = { id: FeatureId -> assertIs<DatumGeometry.Point>(sample.evaluation.datums[id], "${sample.evaluation.outcomes[id]}").at }
        assertEquals(low.z + height, point(between).z, 1e-6, "the top corner rose, so the point rose half as far")
        assertEquals(low.z + height, point(middle).z, 1e-6, "the middle of the longer edge")
    }

    @Test
    fun aLineAlongAnEdgeThatRunsAlongAnAxis() {
        val alongX = plate.edges.first { edge ->
            edge.curve is Line && (edge.endVertex.position - edge.startVertex.position).let { abs(it.y) + abs(it.z) == 0.0 }
        }
        sample.view.select(Selection.Edges(listOf(EdgeKey("F1", alongX, emptySet()))))
        assertTrue(workspace.runCommand(Commands.LINE_ALONG_EDGE))
        val (id, datum) = added()
        assertEquals(Axis.X, assertIs<Datum.Line>(datum).axis)
        val placed = sample.evaluation.datums[id] as DatumGeometry.Line
        assertEquals(0.0, placed.origin.distanceTo(alongX.startVertex.position), 1e-9, "through its start")
        val round = plate.edges.first { it.curve !is Line }
        sample.view.select(Selection.Edges(listOf(EdgeKey("F1", round, emptySet()))))
        assertFalse(Commands.LINE_ALONG_EDGE in offered(), "a round edge has no line")
    }

    @Test
    fun aLineRunsBothWaysOrAsARayFromItsPoint() {
        sample.add("line", ConstructionFeature(Datum.Line(Axis.X, listOf("5 mm", "0 mm", "0 mm"))))
        val id = sample.part.features.last().id
        assertFalse((sample.evaluation.datums[id] as DatumGeometry.Line).ray)
        val against = Datum.Line(Axis.X, listOf("5 mm", "0 mm", "0 mm"), Direction.AGAINST)
        sample.update(id) { it.copy(definition = ConstructionFeature(against)) }
        val ray = sample.evaluation.datums[id] as DatumGeometry.Line
        assertTrue(ray.ray)
        assertEquals(-Vec3.X, ray.direction, "against its axis")
        assertTrue(originHandlesOf(sample.part.feature(id), emptyMap()).isNotEmpty(), "a ray moves by its point")
        val corner = listOf("0 mm", "0 mm", "0 mm")
        val three = Datum.ThroughPoints(listOf(corner, listOf("1 mm", "0 mm", "0 mm"), listOf("0 mm", "1 mm", "0 mm")))
        sample.add("plane", ConstructionFeature(three))
        assertEquals(emptyList(), originHandlesOf(sample.part.features.last(), emptyMap()), "three points have no one origin")
    }

    @Test
    fun anExtrusionRunsUpToTheFaceClickedWhileItWaits() = uiTest {
        // A pin beside the plate, run up to the plate's top.
        sample.add("pin", ExtrudeFeature(ProfileDefinition.Circle("4 mm"), "5 mm", origin = listOf("35 mm", "60 mm", "0 mm")))
        val pin = sample.part.features.last().id
        val top = sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") }
        sample.view.select(Selection.Feature(pin))
        sample.view.pickingFace = pin
        setContent { App(workspace) }
        onNodeWithContentDescription("model view").performMouseInput {
            val at = sample.view.camera.project(Vec3(20.0, 20.0, 20.0), width, height)!!.pixel
            click(Offset(at.x.toFloat(), at.y.toFloat()))
        }
        waitForIdle()
        assertNull(sample.view.pickingFace, "it stops waiting")
        val extent = assertIs<Extent.UpToFace>((sample.part.feature(pin).definition as ExtrudeFeature).extent)
        assertEquals("F1.top", extent.link.made)
        assertIs<FeatureOutcome.Done>(sample.evaluation.outcomes[pin])
        assertEquals(20.0, sample.evaluation.bodies.getValue(BodyId(pin.value)).bounds.max.z, 1e-6, "up to the top's plane")
        assertEquals(top.body, extent.link.body.value)
        val pinned = sample.part.feature(pin)
        val handles = handlesOf(pinned, sample.evaluation.parameters.inScope, sample.evaluation.sketches, sample.view.camera.right)
        assertFalse(handles.single { it.name == HandleName.DISTANCE }.drags, "its distance no longer moves its end")
        val sizes = drivenSizes(pinned, sample.evaluation.parameters.inScope, sample.view.camera).map { it.label }
        assertFalse(SizeField.DISTANCE.label in sizes, "nor shows as its size: $sizes")
    }
}
