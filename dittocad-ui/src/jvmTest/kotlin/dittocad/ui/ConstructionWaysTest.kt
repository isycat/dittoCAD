package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.VertexKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §3 and §14: each way of placing construction geometry from what is picked puts it where its
 * inputs say, vertices and construction points read alike, flat faces and construction planes alike; and two points
 * picked offer moving point to point, never turning, the ray tool's key going to the ray through them.
 */
class ConstructionWaysTest {
    private var part = SampleModel.document()

    private fun add(name: String, datum: Datum): FeatureId = part.adding(name, ConstructionFeature(datum)).let { (next, id) ->
        part = next
        id
    }

    private val pointA = add("a", Datum.Point(listOf("10 mm", "10 mm", "40 mm")))
    private val high = add("high", Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "50 mm")))
    private val higher = add("higher", Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "60 mm")))
    private val front = add("front", Datum.Plane(SketchPlane.XZ))
    private val side = add("side", Datum.Plane(SketchPlane.YZ))
    private val upright = add("upright", Datum.Line(Axis.Z, listOf("10 mm", "10 mm", "0 mm")))
    private val session = Session(part, SampleModel.TITLE)
    private val workspace = Workspace(session)

    private fun corner(x: Double, y: Double, z: Double) = session.evaluation.bodies.getValue(BodyId("F1")).edges
        .flatMap { listOf(it.startVertex, it.endVertex) }.first { it.position == Vec3(x, y, z) }.let { VertexKey("F1", it, emptySet()) }

    private fun made(command: String, picked: Selection): DatumGeometry {
        session.view.select(picked)
        workspace.runCommand(command)
        return checkNotNull(session.evaluation.datums[session.part.features.last().id]) { "$command made nothing" }
    }

    private fun assertOn(plane: DatumGeometry, vararg points: Vec3) {
        val frame = (plane as DatumGeometry.Plane).frame
        points.forEach { assertEquals(0.0, (it - frame.origin) dot frame.z.normalized(), 1e-4, "$it on the plane") }
    }

    private fun assertOn(line: DatumGeometry.Line, point: Vec3) =
        assertEquals(0.0, ((point - line.origin) cross line.direction).length, 1e-4, "$point on the line")

    private fun edge(from: Vec3, to: Vec3) = Pickables(session.view.shown).edges.map { it.key }.first { key ->
        key.body == "F1" && setOf(key.edge.startVertex.position, key.edge.endVertex.position) == setOf(from, to)
    }

    private val slantFrom = Vec3(0.0, 0.0, 0.0)
    private val slantTo = Vec3(70.0, 40.0, 20.0)
    private val twoCorners get() = Selection.Vertices(listOf(corner(0.0, 0.0, 0.0), corner(70.0, 40.0, 20.0)))

    @Test
    fun aLineAndARayRunThroughTwoPointsSlantedOrNot() {
        val line = made(HoldTools.LINE_FROM_POINTS, twoCorners) as DatumGeometry.Line
        assertOn(line, slantFrom)
        assertOn(line, slantTo)
        val ray = made(HoldTools.RAY_FROM_POINTS, twoCorners) as DatumGeometry.Line
        assertTrue(ray.ray && (ray.direction dot (slantTo - slantFrom)) > 0, "a ray runs from the first towards the second")
        val back = made(HoldTools.RAY_FROM_POINTS, Selection.Vertices(listOf(corner(70.0, 0.0, 0.0), corner(0.0, 0.0, 0.0))))
        assertTrue((back as DatumGeometry.Line).direction.x < 0, "along an axis, against it where the second lies that way")
        val mixed = made(HoldTools.LINE_FROM_POINTS, picked(vertices = listOf(corner(0.0, 0.0, 0.0)), datums = listOf(pointA)))
        assertOn(mixed as DatumGeometry.Line, Vec3(10.0, 10.0, 40.0))
    }

    @Test
    fun planesThroughLinesAndPoints() {
        val line = picked(datums = listOf(upright, pointA))
        assertTrue(
            made(HoldTools.PLANE_NORMAL_TO_LINE, line).let {
                (it as DatumGeometry.Plane).frame.z.normalized().z.let(::abs)
            } > 1 - 1e-9,
        )
        assertOn(made(HoldTools.PLANE_NORMAL_TO_LINE, line), Vec3(10.0, 10.0, 40.0))
        val throughOff = picked(datums = listOf(upright), vertices = listOf(corner(70.0, 0.0, 0.0)))
        assertOn(
            made(HoldTools.PLANE_THROUGH_LINE_AND_POINT, throughOff),
            Vec3(10.0, 10.0, 0.0),
            Vec3(10.0, 10.0, 99.0),
            Vec3(70.0, 0.0, 0.0),
        )
        assertOn(
            made(HoldTools.PLANE_PARALLEL_THROUGH_POINT, picked(datums = listOf(front, pointA))),
            Vec3(10.0, 10.0, 40.0),
            Vec3(0.0, 10.0, 0.0),
        )
        assertOn(made(HoldTools.PLANE_MIDWAY, picked(datums = listOf(high, higher))), Vec3(3.0, 4.0, 55.0), Vec3(0.0, 0.0, 55.0))
    }

    @Test
    fun pointsWhereLinesAndPlanesMeet() {
        val crossing = made(HoldTools.POINT_WHERE_LINE_MEETS_PLANE, picked(datums = listOf(upright, high))) as DatumGeometry.Point
        assertEquals(0.0, crossing.at.distanceTo(Vec3(10.0, 10.0, 50.0)), 1e-6)
        val corner = made(HoldTools.POINT_WHERE_PLANES_MEET, picked(datums = listOf(high, front, side))) as DatumGeometry.Point
        assertEquals(0.0, corner.at.distanceTo(Vec3(0.0, 0.0, 50.0)), 1e-6)
    }

    @Test
    fun twoPointsMovePointToPointAndNeverTurn() {
        session.view.select(twoCorners)
        val offered = workspace.offers.now(workspace).map { it.second.title }
        assertTrue(MoveCommands.POINT_TO_POINT in offered && ToolHandle.ROTATE.title !in offered, "$offered")
        assertEquals(Commands.ADD_RAY, workspace.keymap.commandFor("R", workspace.keyScopes()), "R is the ray tool's, not Rotate's")
        session.view.select(Selection.Body(BodyId("F1")))
        assertEquals(MoveCommands.ROTATE, workspace.keymap.commandFor("R", workspace.keyScopes()), "with a volume picked, R turns it")
    }
}
