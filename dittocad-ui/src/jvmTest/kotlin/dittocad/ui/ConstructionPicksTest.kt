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
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.snapLinksOf
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.FeatureOutcome
import dittocad.viewport.EdgeKey
import dittocad.viewport.VertexKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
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
    private val plate get() = sample.evaluation.solids.getValue(BodyId("F1"))

    private fun offered() = workspace.selectionActions().map { it.id }

    /** [datum], made as [id], is plain construction held by links to what was picked. */
    private fun assertTied(id: FeatureId, datum: Datum, what: String) {
        assertTrue(datum is Datum.Plane || datum is Datum.Line || datum is Datum.Point, "$what: plain construction, $datum")
        assertTrue(sample.document.snapLinksOf(sample.active, HandleOwner.Feature(id)).isNotEmpty(), what)
    }

    private fun added(): Pair<FeatureId, Datum> {
        val feature = sample.part.features.last()
        assertEquals(Selection.Feature(feature.id), sample.view.selection, "the new one is selected")
        return feature.id to (feature.definition as ConstructionFeature).datum
    }

    @Test
    fun aPlaneOnAFaceIsLinkedToItAndLiesOnIt() {
        sample.view.select(sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") })
        assertTrue(workspace.runCommand(Commands.PLANE_ON_FACE))
        val (id, datum) = added()
        assertTied(id, datum, "linked to the top, following it")
        assertTrue(sample.document.snapLinks.any { link -> link.to.faces.any { it.made == "F1.top" } }, "to the top")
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
        val datum = assertIs<ConstructionPick.ThroughPoints>(ConstructionPicks.planeOn(side))
        assertNotNull(turned.addConstruction("plane", datum))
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
        assertTied(plane, through, "linked to the corners")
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
        assertTied(id, point, "linked to the two corners (report 532)")
        assertEquals(0.0, (sample.evaluation.datums[id] as DatumGeometry.Point).at.distanceTo((a.position + b.position) / 2.0), 1e-4)
        sample.view.select(Selection.Vertices(listOf(VertexKey("F1", a, emptySet()))))
        assertFalse(Commands.POINT_AT_MIDPOINT in offered(), "one corner is the point itself")
    }

    /** Regression case 532: a point at a midpoint follows the corners, or the edge, it was placed between. */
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
        assertTied(middle, datum, "linked to the edge")
        val height = high.z - low.z
        sample.update(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "${height * 2} mm")) }
        val point = { id: FeatureId -> assertIs<DatumGeometry.Point>(sample.evaluation.datums[id], "${sample.evaluation.outcomes[id]}").at }
        assertEquals(low.z + height, point(between).z, 1e-6, "the top corner rose, so the point rose half as far")
        assertEquals(low.z + height, point(middle).z, 1e-6, "the middle of the longer edge")
    }

    /** The brief: picks suggest their centroid; one at three corners follows them as a midpoint does. */
    @Test
    fun aPointAtTheCentroidOfThreeCornersFollowsThem() {
        val (low, high) = plate.bounds.min to plate.bounds.max
        val corners = plate.edges.flatMap { listOf(it.startVertex, it.endVertex) }
        val three = listOf(low, Vec3(high.x, low.y, low.z), high).map { at -> corners.first { (it.position - at).length <= 1e-9 } }
        sample.view.select(Selection.Vertices(three.map { VertexKey("F1", it, emptySet()) }))
        assertTrue(workspace.runCommand(Commands.POINT_AT_CENTROID))
        val (id, datum) = added()
        assertTied(id, datum, "linked to the three corners")
        val height = high.z - low.z
        sample.update(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "${height * 2} mm")) }
        val at = assertIs<DatumGeometry.Point>(sample.evaluation.datums[id], "${sample.evaluation.outcomes[id]}").at
        assertEquals(low.z + 2 * height / 3, at.z, WRITTEN, "the top corner rose, so the centroid rose a third as far")
    }

    private fun topAndBottom() = sample.scene.faces.filter { it.body == "F1" && it.face.name.value in setOf("F1.top", "F1.bottom") }

    /** A point at the centroid of faces is linked to them and follows them, as one at corners does. */
    @Test
    fun aPointAtTheCentroidOfFacesFollowsThem() {
        val (low, high) = plate.bounds.min to plate.bounds.max
        val faces = topAndBottom()
        assertEquals(2, faces.size, "${sample.scene.faces.filter { it.body == "F1" }.map { it.face.name }}")
        sample.view.select(Selection.Faces(faces))
        assertTrue(workspace.runCommand(Commands.POINT_AT_CENTROID))
        val (id, datum) = added()
        assertTied(id, datum, "linked to the two faces")
        val height = high.z - low.z
        assertEquals(low.z + height / 2, assertIs<DatumGeometry.Point>(sample.evaluation.datums[id]).at.z, WRITTEN, "midway up")
        sample.update(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "${height * 2} mm")) }
        val at = assertIs<DatumGeometry.Point>(sample.evaluation.datums[id], "${sample.evaluation.outcomes[id]}").at
        assertEquals(
            0.0,
            at.distanceTo(assertNotNull(centroidOf(topAndBottom()))),
            WRITTEN,
            "at the centroid of the top and bottom as they are now",
        )
        assertTrue(at.z > low.z + height, "the top rose, and the centroid with it: ${at.z}")
    }

    /** Picks of different kinds together: each counts once, a face at its centroid, an edge at its middle, a corner itself. */
    @Test
    fun aPointAtTheCentroidOfAFaceAnEdgeAndACornerCountsEachOnce() {
        val top = topAndBottom().first { it.face.name.value == "F1.top" }
        val edge = plate.edges.first { it.curve is Line }
        val corner = plate.edges.first().startVertex
        sample.view.select(
            Selection.Mixed(listOf(top), listOf(EdgeKey("F1", edge, emptySet())), listOf(VertexKey("F1", corner, emptySet()))),
        )
        assertTrue(workspace.runCommand(Commands.POINT_AT_CENTROID), "a face, an edge and a corner have a centroid")
        val (id, datum) = added()
        assertIs<Datum.Point>(datum, "placed by numbers: what it follows is three kinds of thing")
        val middle = (edge.startVertex.position + edge.endVertex.position) / 2.0
        val expected = (assertNotNull(centroidOf(listOf(top))) + middle + corner.position) / 3.0
        assertEquals(0.0, assertIs<DatumGeometry.Point>(sample.evaluation.datums[id]).at.distanceTo(expected), 1e-4, "as written")
    }

    @Test
    fun aLineAlongAnEdgeThatRunsAlongAnAxis() {
        val alongX = plate.edges.first { edge ->
            edge.curve is Line && (edge.endVertex.position - edge.startVertex.position).let { abs(it.y) + abs(it.z) == 0.0 }
        }
        sample.view.select(Selection.Edges(listOf(EdgeKey("F1", alongX, emptySet()))))
        assertTrue(workspace.runCommand(Commands.LINE_ALONG_EDGE))
        val (id, datum) = added()
        assertTied(id, datum, "linked to the edge's ends")
        val placed = sample.evaluation.datums[id] as DatumGeometry.Line
        assertEquals(0.0, placed.origin.distanceTo(alongX.startVertex.position), 1e-9, "through its start")
        assertEquals(1.0, abs(placed.direction dot Vec3.X), 1e-9, "along X")
        val round = plate.edges.first { it.curve !is Line }
        sample.view.select(Selection.Edges(listOf(EdgeKey("F1", round, emptySet()))))
        assertFalse(Commands.LINE_ALONG_EDGE in offered(), "a round edge has no line")
    }

    /** The brief's stable references: a line along an edge and a plane through three corners follow them. */
    @Test
    fun aLineAlongAnEdgeAndAPlaneThroughCornersFollowThem() {
        val (low, high) = plate.bounds.min to plate.bounds.max
        val upright = plate.edges.first { edge ->
            edge.curve is Line && (edge.endVertex.position - edge.startVertex.position).let { abs(it.x) + abs(it.y) == 0.0 }
        }
        sample.view.select(Selection.Edges(listOf(EdgeKey("F1", upright, emptySet()))))
        assertTrue(workspace.runCommand(Commands.LINE_ALONG_EDGE))
        val (ray, _) = added()
        val corners = plate.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinctBy { it.position }
        // The plate's own top corners, not the hole's, which a taller plate takes away.
        val outer = { at: Vec3 -> (at.x == low.x || at.x == high.x) && (at.y == low.y || at.y == high.y) }
        val top = corners.filter { abs(it.position.z - high.z) <= 1e-9 && outer(it.position) }.take(3)
        sample.view.select(Selection.Vertices(top.map { VertexKey("F1", it, emptySet()) }))
        assertTrue(workspace.runCommand(Commands.PLANE_THROUGH_POINTS))
        val (plane, datum) = added()
        assertTied(plane, datum, "linked to the corners")
        val height = high.z - low.z
        sample.update(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "${height * 2} mm")) }
        val line = assertIs<DatumGeometry.Line>(sample.evaluation.datums[ray], "${sample.evaluation.outcomes[ray]}")
        assertFalse(line.ray, "a line runs both ways; a ray is one with its Runs set one way")
        val foot = upright.startVertex.position
        assertEquals(0.0, Vec3(line.origin.x - foot.x, line.origin.y - foot.y, 0.0).length, 1e-6, "still along the upright edge")
        assertEquals(1.0, abs(line.direction.z), 1e-9)
        assertTrue(line.origin.z == low.z || line.origin.z == low.z + height * 2, "from one of its ends, as they are now: ${line.origin}")
        val risen = assertIs<DatumGeometry.Plane>(sample.evaluation.datums[plane], "${sample.evaluation.outcomes[plane]}")
        assertEquals(low.z + height * 2, risen.frame.origin.z, 1e-6, "the top rose, and the plane with it")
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
        val three = ConstructionPick.ThroughPoints(listOf(corner, listOf("1 mm", "0 mm", "0 mm"), listOf("0 mm", "1 mm", "0 mm")))
        assertNotNull(sample.addConstruction("plane", three))
        assertEquals(1, originHandlesOf(sample.part.features.last(), emptyMap()).size, "one arrow along the normal")
    }

    @Test
    fun anExtrusionRunsUpToTheFaceClickedWhileItWaits() = uiTest {
        // A pin beside the plate, run up to the plate's top.
        sample.add("pin", ExtrudeFeature(ProfileDefinition.Circle("4 mm"), "5 mm", origin = listOf("35 mm", "60 mm", "0 mm")))
        val pin = sample.part.features.last().id
        val top = sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") }
        sample.view.select(Selection.Feature(pin))
        sample.view.pickingFace = pin
        setContent { DittoScreen(workspace) }
        onNodeWithContentDescription("model view").performMouseInput {
            val at = sample.view.camera.project(Vec3(20.0, 20.0, 20.0), width, height)!!.pixel
            click(Offset(at.x.toFloat(), at.y.toFloat()))
        }
        waitForIdle()
        assertNull(sample.view.pickingFace, "it stops waiting")
        val extent = assertIs<Extent.UpToFace>((sample.part.feature(pin).definition as ExtrudeFeature).extent)
        assertEquals("F1.top", extent.link.made)
        assertIs<FeatureOutcome.Done>(sample.evaluation.outcomes[pin])
        assertEquals(20.0, sample.evaluation.bodies.getValue(BodyId(pin.value)).bounds.maxZ, 1e-6, "up to the top's plane")
        assertEquals(top.body, extent.link.body.value)
        val pinned = sample.part.feature(pin)
        val handles = handlesOf(pinned, sample.evaluation.parameters.inScope, sample.evaluation.sketches, sample.view.camera.right)
        assertFalse(handles.single { it.name == HandleName.DISTANCE }.drags, "its distance no longer moves its end")
        val sizes = drivenSizes(pinned, sample.evaluation.parameters.inScope, sample.view.camera).map { it.label }
        assertFalse(SizeField.DISTANCE.label in sizes, "nor shows as its size: $sizes")
    }

    private companion object {
        // Locations a link solves are written to a tenth of a micrometre.
        const val WRITTEN = 1e-4
    }
}
