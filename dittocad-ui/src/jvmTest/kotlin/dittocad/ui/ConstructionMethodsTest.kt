package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.VertexKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §3: the construction methods, each plane way with its line counterpart and the
 * reverse (report 615); a number each is made around open to type at once.
 */
class ConstructionMethodsTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val view get() = sample.view
    private val plate get() = sample.evaluation.solids.getValue(BodyId("F1"))

    private fun way(id: String) = (HoldTools.ALL).flatMap { it.ways }.first { it.id == id }

    private fun made(): FeatureId = sample.part.features.last().id

    private fun datum(): Datum = (sample.part.features.last().definition as ConstructionFeature).datum

    private fun typed(value: String) = leadingSize(sample.part.feature(made()).definition)?.let { field ->
        sample.dragTo(made(), listOf(Change(Target.Size(field), value)))
    }

    private fun plane() = assertIs<DatumGeometry.Plane>(sample.evaluation.datums[made()], "${sample.evaluation.outcomes[made()]}").frame

    private fun line() = assertIs<DatumGeometry.Line>(sample.evaluation.datums[made()], "${sample.evaluation.outcomes[made()]}")

    private fun add(datum: Datum): FeatureId {
        sample.add("c", ConstructionFeature(datum), select = false)
        return made()
    }

    private fun rows(ids: List<FeatureId>) = view.select(Selection.Rows(ids.map { Selection.Feature(it) }))

    @Test
    fun aPlaneOnAFaceIsLinkedToItItsOffsetTypedAtOnceAndDraggedByAnArrow() {
        val top = plate.faces.first { it.name.value == "F1.top" }
        view.select(Selection.Faces(listOf(FaceKey("F1", top))))
        workspace.runWay(way(Commands.PLANE_ON_FACE))
        assertIs<Datum.Plane>(datum(), "a plain plane, held on the face by its links")
        assertEquals(SurfaceWays.ON_FACE, leadingValue(sample.part.feature(made()).definition), "its offset out on its link")
        assertEquals(Opening(made(), SizeField.DISTANCE), view.opening?.copy(onModel = null), "its offset open to type")
        typed("5 mm")
        assertEquals(25.0, plane().origin.z, 1e-9, "5 mm out from the top")
        val arrow = sample.offsetHandlesOf(made()).single()
        assertTrue(arrow.drags)
        assertEquals(5.0, arrow.length, 1e-9)
    }

    @Test
    fun aRenamedParameterStillDrivesTheOffsetOfAPlane() {
        val scope = ParameterScope.OfPart(sample.active)
        sample.setParameter(scope, "gap", "3 mm")
        view.select(Selection.Feature(add(Datum.Plane())))
        workspace.runWay(way(HoldTools.PLANE_OFFSET))
        typed("gap * 2")
        assertEquals(null, sample.renameParameter(scope, "gap", "clearance"))
        assertEquals("clearance * 2", leadingValue(sample.part.feature(made()).definition))
        sample.setParameter(scope, "clearance", "4 mm")
        assertEquals(8.0, plane().origin.z, 1e-9)
    }

    @Test
    fun aConstructionPlanePickedAndPMakesAPlaneOffsetFromIt() {
        view.select(Selection.Feature(add(Datum.Plane())))
        workspace.runCommand(Commands.ADD_PLANE)
        assertIs<Datum.Plane>(datum(), "a plain plane, its offset on its link")
        assertEquals(Opening(made(), SizeField.DISTANCE), view.opening?.copy(onModel = null))
        assertEquals(0.0, abs(plane().origin.z), 1e-9, "0 mm from it to start, as every size starts (owner, 2026-11-20)")
    }

    @Test
    fun aLineAndAPointOffItMakeTheLineSquareToItThroughThePoint() {
        val axis = add(Datum.Line())
        val point = add(Datum.Point(listOf("10 mm", "0 mm", "5 mm")))
        rows(listOf(axis, point))
        workspace.runWay(way(HoldTools.LINE_NORMAL_TO_LINE))
        val made = line()
        assertEquals(0.0, (made.direction.normalized() cross Vec3.X).length, 1e-9, "towards the point, square to Z")
        assertEquals(5.0, made.origin.z, WRITTEN, "from the line, at the point's height")
        assertIs<Datum.Line>(datum(), "a plain line tied to the line and the point")
        sample.update(point) { it.copy(definition = ConstructionFeature(Datum.Point(listOf("0 mm", "10 mm", "8 mm")))) }
        assertEquals(0.0, (line().direction.normalized() cross Vec3.Y).length, 1e-6, "it follows the point round the line")
        assertEquals(8.0, line().origin.z, WRITTEN, "and up it")
    }

    @Test
    fun aPointOnALineMakesALineSquareToItItsAngleTypedOrDragged() {
        val axis = add(Datum.Line())
        val point = add(Datum.Point(listOf("0 mm", "0 mm", "5 mm")))
        rows(listOf(axis, point))
        workspace.runWay(way(HoldTools.LINE_NORMAL_TO_LINE))
        assertEquals(Opening(made(), SizeField.ANGLE), view.opening?.copy(onModel = null), "its angle open to type")
        val before = line().direction.normalized()
        assertEquals(0.0, before dot Vec3.Z, 1e-9, "square to the line")
        typed("90 deg")
        assertEquals(0.0, line().direction.normalized() dot before, 1e-6, "turned a quarter about it")
        assertNotNull(PlaneAtAngle.ringOf(sample, made()), "and a ring to drag")
    }

    @Test
    fun aPointPartWayAlongAnEdgeHasItsPortionTyped() {
        val edge = plate.edges.first { it.curve is Line }
        val faces = plate.faces.filter { edge in it.edges }.map { it.name }.toSet()
        view.select(Selection.Edges(listOf(EdgeKey("F1", edge, faces))))
        workspace.runWay(way(HoldTools.POINT_ALONG))
        assertEquals(Opening(made(), SizeField.PORTION), view.opening?.copy(onModel = null))
        typed("0.25")
        val at = assertIs<DatumGeometry.Point>(sample.evaluation.datums[made()], "${sample.evaluation.outcomes[made()]}").at
        val (a, b) = edge.startVertex.position to edge.endVertex.position
        val share = (at - a).length / (b - a).length
        assertTrue(abs(share - 0.25) < 1e-6 || abs(share - 0.75) < 1e-6, "a quarter of the way: $share")
    }

    @Test
    fun aPlaneAndAPointMakeTheLineNormalToThePlaneThroughThePoint() {
        rows(listOf(add(Datum.Plane()), add(Datum.Point(listOf("3 mm", "4 mm", "5 mm")))))
        workspace.runWay(way(HoldTools.LINE_NORMAL))
        assertEquals(0.0, (line().direction cross Vec3.Z).length, 1e-9)
    }

    @Test
    fun aLineAndAPointMakeTheParallelLineAndTwoLinesTheOneMidway() {
        val axis = add(Datum.Line())
        rows(listOf(axis, add(Datum.Point(listOf("10 mm", "0 mm", "0 mm")))))
        workspace.runWay(way(HoldTools.LINE_PARALLEL))
        val parallel = made()
        assertEquals(0.0, (line().direction cross Vec3.Z).length, 1e-9)
        rows(listOf(axis, parallel))
        workspace.runWay(way(HoldTools.LINE_MIDWAY))
        assertEquals(5.0, line().origin.x, 1e-9, "halfway across")
    }

    @Test
    fun aCylinderAndAPointMakeTheTangentPlaneAndACircleEdgeItsPlane() {
        val wall = plate.faces.first { it.surface is Cylinder }
        val cylinder = wall.surface as Cylinder
        val corner = plate.edges.flatMap { listOf(it.startVertex, it.endVertex) }.first()
        val vertex = VertexKey("F1", corner, emptySet())
        view.select(Selection.Mixed(listOf(FaceKey("F1", wall)), emptyList(), listOf(vertex), emptyList()))
        workspace.runWay(way(HoldTools.PLANE_TANGENT))
        val tangent = plane()
        assertIs<Datum.Plane>((sample.part.feature(made()).definition as ConstructionFeature).datum, "made a plain plane")
        val axis = cylinder.frame.z.normalized()
        assertEquals(0.0, tangent.z.normalized() dot axis, 1e-9, "along the axis")
        assertEquals(cylinder.radius, abs((tangent.origin - cylinder.frame.origin) dot tangent.z.normalized()), 1e-9, "touching it")
        val rim = plate.edges.first { it.curve is Circle }
        view.select(Selection.Edges(listOf(EdgeKey("F1", rim, plate.faces.filter { rim in it.edges }.map { it.name }.toSet()))))
        workspace.runWay(way(HoldTools.PLANE_OF_CIRCLE))
        assertEquals(1.0, abs(plane().z.normalized() dot (rim.curve as Circle).frame.z.normalized()), 1e-9)
    }

    private companion object {
        // Locations a link solves are written as typed, to a tenth of a micrometre.
        const val WRITTEN = 1e-4
    }
}
