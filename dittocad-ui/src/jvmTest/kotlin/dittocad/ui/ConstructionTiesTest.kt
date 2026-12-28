package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * CON-03 (Model: links, one link mechanism): a construction way placing from construction points, lines and planes ties
 * what it makes to them with link parts, so it follows them as they move and turn, as it does what it reads off volumes.
 */
class ConstructionTiesTest {
    private var part = SampleModel.document()

    private fun add(name: String, datum: Datum): FeatureId = part.adding(name, ConstructionFeature(datum)).let { (next, id) ->
        part = next
        id
    }

    private val pointA = add("a", Datum.Point(listOf("10 mm", "10 mm", "40 mm")))
    private val pointB = add("b", Datum.Point(listOf("30 mm", "10 mm", "40 mm")))
    private val high = add("high", Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "50 mm")))
    private val higher = add("higher", Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "60 mm")))
    private val wall = add("wall", Datum.Plane(SketchPlane.YZ, listOf("20 mm", "0 mm", "0 mm")))
    private val upright = add("upright", Datum.Line(Axis.Z, listOf("10 mm", "10 mm", "0 mm")))
    private val beside = add("beside", Datum.Line(Axis.Z, listOf("30 mm", "10 mm", "0 mm")))
    private val pointC = add("c", Datum.Point(listOf("10 mm", "30 mm", "40 mm")))
    private val session = Session(part, SampleModel.TITLE)
    private val workspace = Workspace(session)

    private fun made(command: String, first: FeatureId, second: FeatureId? = null, third: FeatureId? = null): FeatureId {
        session.view.select(picked(datums = listOfNotNull(first, second, third)))
        workspace.runCommand(command)
        return session.part.features.last().id
    }

    private fun moving(feature: FeatureId, datum: Datum) =
        session.change(session.part.updating(feature) { it.copy(definition = ConstructionFeature(datum)) })

    private fun tiedTo(feature: FeatureId) = session.document.snapLinks.filter { it.handle.of == HandleOwner.Feature(feature) }

    private fun geometry(feature: FeatureId) = checkNotNull(session.evaluation.datums[feature]) { "nothing placed" }

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue((expected - actual).length <= NEAR, "$what: expected $expected, got $actual")

    @Test
    fun aLineThroughTwoConstructionPointsFollowsThem() {
        val line = made(HoldTools.LINE_FROM_POINTS, pointA, pointB)
        assertEquals(2, tiedTo(line).size, "tied at its origin and its way")
        moving(pointB, Datum.Point(listOf("10 mm", "30 mm", "40 mm")))
        val now = geometry(line) as DatumGeometry.Line
        assertEquals(emptyList(), session.evaluation.problems)
        assertTrue(abs(abs(now.direction.normalized() dot Vec3.Y) - 1) <= NEAR, "it turned with the point: ${now.direction}")
        assertTrue(((Vec3(10.0, 10.0, 40.0) - now.origin) cross now.direction).length <= NEAR, "and still runs through the first")
    }

    @Test
    fun aPlaneSquareToAConstructionLineTurnsWithIt() {
        val plane = made(HoldTools.PLANE_NORMAL_TO_LINE, upright, pointA)
        moving(upright, Datum.Line(Axis.X, listOf("10 mm", "10 mm", "0 mm")))
        val frame = (geometry(plane) as DatumGeometry.Plane).frame
        assertTrue(abs(abs(frame.z.normalized() dot Vec3.X) - 1) <= NEAR, "square to the turned line: ${frame.z}")
        assertEquals(0.0, (frame.origin - Vec3(10.0, 10.0, 40.0)) dot frame.z.normalized(), NEAR, "through the point")
    }

    @Test
    fun aPointWhereAConstructionLineMeetsAPlaneFollowsThePlane() {
        val point = made(HoldTools.POINT_WHERE_LINE_MEETS_PLANE, upright, high)
        moving(high, Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "70 mm")))
        assertNear(Vec3(10.0, 10.0, 70.0), (geometry(point) as DatumGeometry.Point).at, "where the line meets the raised plane")
    }

    @Test
    fun aPlaneMidwayBetweenConstructionPlanesFollowsThem() {
        val plane = made(HoldTools.PLANE_MIDWAY, high, higher)
        moving(higher, Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "80 mm")))
        assertEquals(65.0, (geometry(plane) as DatumGeometry.Plane).frame.origin.z, NEAR, "midway between them as one rises")
    }

    @Test
    fun aPlaneHalfwayBetweenPlanesThatCrossFollowsBothAndStaysHalfwayWhereTheyComeToLieSideBySide() {
        val plane = made(HoldTools.PLANE_MIDWAY, high, wall)
        assertHalfway(plane, high, wall)
        moving(wall, Datum.Plane(SketchPlane.XZ, listOf("0 mm", "-15 mm", "0 mm")))
        assertHalfway(plane, high, wall)
        moving(high, Datum.Plane(SketchPlane.YZ, listOf("7 mm", "0 mm", "0 mm")))
        assertHalfway(plane, high, wall)
        moving(wall, Datum.Plane(SketchPlane.YZ, listOf("27 mm", "0 mm", "0 mm")))
        assertHalfway(plane, high, wall)
        assertEquals(17.0, (geometry(plane) as DatumGeometry.Plane).frame.origin.x, NEAR, "side by side now, between them")
        assertEquals(2, tiedTo(plane).size, "its location and its facing, each on the one place between the two")
    }

    @Test
    fun aPlaneHalfwayBetweenTwoFacesOfACornerHalvesTheCorner() {
        val sides = session.scene.faces.filter { it.body == "F1" && it.face.surface is Plane }
        val (top, front) = listOf(Vec3(35.0, 20.0, 20.0) to Vec3.Z, Vec3(35.0, 0.0, 10.0) to Vec3.Y).map { (at, way) ->
            sides.first { key ->
                val frame = (key.face.surface as Plane).frame
                abs(abs(frame.z.normalized() dot way) - 1) <= NEAR && abs((at - frame.origin) dot way) <= NEAR
            }
        }
        session.view.select(picked(faces = listOf(top, front)))
        workspace.runCommand(HoldTools.PLANE_MIDWAY)
        val plane = session.part.features.last().id
        assertEquals(
            1,
            assertNotNull(session.heldRotationOf(plane)).split(", ").count {
                "45" in it || "135" in it
            },
            "its rotation is shown",
        )
        val frame = (geometry(plane) as DatumGeometry.Plane).frame
        listOf(Vec3(0.0, 0.0, 20.0), Vec3(70.0, 0.0, 20.0), Vec3(35.0, 10.0, 10.0)).forEach {
            assertEquals(0.0, (it - frame.origin) dot frame.z.normalized(), NEAR, "$it, inside the corner, on the plane")
        }
    }

    /** Every point of [plane] is as far from [one] as from [other]. */
    private fun assertHalfway(plane: FeatureId, one: FeatureId, other: FeatureId) {
        assertEquals(emptyList(), session.evaluation.problems)
        val frame = (geometry(plane) as DatumGeometry.Plane).frame
        val sides = listOf(one, other).map { (geometry(it) as DatumGeometry.Plane).frame }
        listOf(frame.origin, frame.origin + frame.x * 30.0, frame.origin + frame.y * 30.0).forEach { at ->
            val (a, b) = sides.map { abs((at - it.origin) dot it.z.normalized()) }
            assertEquals(a, b, NEAR, "$at is as far from each")
        }
    }

    @Test
    fun aLineParallelToAConstructionLineThroughAPointTurnsWithTheLineAndFollowsThePoint() {
        val line = made(HoldTools.LINE_PARALLEL, upright, pointB)
        assertEquals(2, tiedTo(line).size, "tied at the point and along the line")
        moving(upright, Datum.Line(Axis.X, listOf("10 mm", "10 mm", "0 mm")))
        moving(pointB, Datum.Point(listOf("30 mm", "20 mm", "40 mm")))
        val now = geometry(line) as DatumGeometry.Line
        assertTrue(abs(abs(now.direction.normalized() dot Vec3.X) - 1) <= NEAR, "along the turned line: ${now.direction}")
        assertTrue(((Vec3(30.0, 20.0, 40.0) - now.origin) cross now.direction).length <= NEAR, "through the moved point")
    }

    @Test
    fun aPlaneOffsetFromAConstructionPlaneFollowsItAtItsOffset() {
        val plane = made(HoldTools.PLANE_OFFSET, high)
        val made = session.part.feature(plane).definition as ConstructionFeature
        assertTrue(made.datum is Datum.Plane, "a plain plane: ${made.datum}")
        assertNotNull(session.document.leadingLink(session.active, plane), "out from the plane its link names")
        session.setDefinition(plane, withLeadingValue(made, "15 mm"))
        moving(high, Datum.Plane(SketchPlane.XZ, listOf("0 mm", "20 mm", "0 mm")))
        val frame = (geometry(plane) as DatumGeometry.Plane).frame
        assertTrue(abs(abs(frame.z.normalized() dot Vec3.Y) - 1) <= NEAR, "facing as the turned plane: ${frame.z}")
        assertEquals(15.0, abs(frame.origin.y - 20.0), NEAR, "15 mm out from it: ${frame.origin}")
    }

    @Test
    fun aLineNormalToAConstructionPlaneTurnsWithThePlane() {
        val line = made(HoldTools.LINE_NORMAL, high, pointA)
        moving(high, Datum.Plane(SketchPlane.YZ, listOf("0 mm", "0 mm", "50 mm")))
        val now = geometry(line) as DatumGeometry.Line
        assertTrue(abs(abs(now.direction.normalized() dot Vec3.X) - 1) <= NEAR, "square to the turned plane: ${now.direction}")
        assertTrue(((Vec3(10.0, 10.0, 40.0) - now.origin) cross now.direction).length <= NEAR, "still through the point")
    }

    @Test
    fun aLineMidwayBetweenConstructionLinesFollowsThem() {
        val line = made(HoldTools.LINE_MIDWAY, upright, beside)
        moving(beside, Datum.Line(Axis.Z, listOf("50 mm", "10 mm", "0 mm")))
        val now = geometry(line) as DatumGeometry.Line
        assertTrue(((Vec3(30.0, 10.0, 0.0) - now.origin) cross now.direction).length <= NEAR, "midway as one moves: $now")
    }

    @Test
    fun aLineThroughAConstructionPointFollowsIt() {
        val line = made(Commands.LINE_THROUGH_POINT, pointA)
        moving(pointA, Datum.Point(listOf("15 mm", "5 mm", "40 mm")))
        val now = geometry(line) as DatumGeometry.Line
        assertTrue(((Vec3(15.0, 5.0, 40.0) - now.origin) cross now.direction).length <= NEAR, "through the moved point: $now")
    }

    @Test
    fun aPlaneFromThreeConstructionPointsFollowsThemAndKeepsItsXAxis() {
        val plane = made(Commands.PLANE_THROUGH_POINTS, pointA, pointB, pointC)
        val before = (geometry(plane) as DatumGeometry.Plane).frame
        moving(pointC, Datum.Point(listOf("10 mm", "10 mm", "60 mm")))
        val frame = (geometry(plane) as DatumGeometry.Plane).frame
        assertEquals(emptyList(), session.evaluation.problems)
        assertTrue(abs(abs(frame.z.normalized() dot Vec3.Y) - 1) <= NEAR, "through the raised point: ${frame.z}")
        assertNear(Vec3(10.0, 10.0, 40.0), frame.origin, "at the first point")
        assertNear(before.x.normalized(), frame.x.normalized(), "its x axis still towards the second point")
    }

    @Test
    fun pointsMidwayAndAtTheCentroidOfConstructionPointsFollowThem() {
        val middle = made(Commands.POINT_AT_MIDPOINT, pointA, pointB)
        val centroid = made(Commands.POINT_AT_CENTROID, pointA, pointB, pointC)
        moving(pointA, Datum.Point(listOf("40 mm", "40 mm", "40 mm")))
        assertNear(Vec3(35.0, 25.0, 40.0), (geometry(middle) as DatumGeometry.Point).at, "midway")
        // A solved location is written as a typed length is, to a tenth of a micrometre.
        val third = (geometry(centroid) as DatumGeometry.Point).at
        assertTrue((Vec3(80.0 / 3, 80.0 / 3, 40.0) - third).length <= WRITTEN, "the centroid: $third")
    }

    /** The plane tangent to the through hole's cylinder at the point picked follows the hole as it moves. */
    @Test
    fun aPlaneTangentToACylinderFollowsTheCylinder() {
        val side = session.scene.faces.first { it.face.surface is Cylinder }
        session.view.select(picked(faces = listOf(side), datums = listOf(pointA)))
        workspace.runCommand(HoldTools.PLANE_TANGENT)
        val plane = session.part.features.last().id
        assertTrue((session.part.feature(plane).definition as ConstructionFeature).datum is Datum.Plane, "a plain plane")
        assertEquals(3, tiedTo(plane).size, "tied at its place on the cylinder, facing out from its axis, aimed along it")
        val before = (geometry(plane) as DatumGeometry.Plane).frame
        val hole = session.part.features.first { it.name == "through hole" }.id
        session.change(
            session.part.updating(hole) {
                it.copy(definition = (it.definition as ExtrudeFeature).copy(origin = listOf("70 mm", "25 mm", "30 mm")))
            },
        )
        assertEquals(emptyList(), session.evaluation.problems)
        val frame = (geometry(plane) as DatumGeometry.Plane).frame
        // A solved location is written as a typed length is, to a tenth of a micrometre.
        val moved = before.origin + Vec3(0.0, 5.0, 0.0)
        assertTrue((moved - frame.origin).length <= WRITTEN, "moved with the hole: expected $moved, got ${frame.origin}")
        assertNear(before.z.normalized(), frame.z.normalized(), "facing as it did")
    }

    private companion object {
        const val NEAR = 1e-6
        const val WRITTEN = 1e-4
    }
}
