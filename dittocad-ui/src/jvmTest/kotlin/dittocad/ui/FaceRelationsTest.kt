package dittocad.ui

import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.nearestOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Two picked faces show what relates them, most telling first: how they stand, the least distance between them drawn
 * on the model, and the angle or distance between their planes, axes or centres (report 371). A face shows its main
 * sizes alone, not every edge's (report 372).
 */
class FaceRelationsTest {
    private val notation = Notation.ON_MODEL

    private class Picked(val body: Body) {
        val mesh: BodyMesh = Tessellator(Session.CHORD_TOLERANCE).mesh(body).orThrow()
        val side get() = key { it.surface is Cylinder }
        fun flat(normal: Vec3) =
            key { face -> face.surface is Plane && face.normalAt(face.edges.first().midpoint).distanceTo(normal) < 1e-9 }
        fun key(which: (dittocad.kernel.topology.Face) -> Boolean) = FaceKey(body.toString(), mesh.faces.first { which(it.face) }.face)
        fun meshOf(key: FaceKey) = mesh.faces.first { it.face === key.face }
    }

    private fun cylinder(radius: Double, at: Frame = Frame.WORLD) = Picked(Solids.cylinder(radius, 10.0, "c$radius", at).orThrow())
    private fun box(at: Vec3) = Picked(Solids.box(Vec3(10.0, 10.0, 10.0), "b", Frame(at, Vec3.X, Vec3.Y)).orThrow())

    private fun related(one: Picked, a: FaceKey, other: Picked, b: FaceKey): Map<RelationKind, Relation> =
        relationsOf(a, b, nearestOf(one.meshOf(a), other.meshOf(b), Session.CHORD_TOLERANCE), notation).associateBy { it.kind }

    @Test
    fun coaxialCylindersShowAsSuchWithTheWallBetweenThemDrawn() {
        val (inner, outer) = cylinder(5.0) to cylinder(8.0)
        val shown = related(inner, inner.side, outer, outer.side)
        assertEquals(Arrangement.COAXIAL.word, shown.getValue(RelationKind.ARRANGEMENT).text)
        val wall = shown.getValue(RelationKind.MIN_DISTANCE)
        assertEquals("3", wall.text)
        assertEquals(3.0, assertIs<Annotation.Span>(wall.drawn).let { it.from.distanceTo(it.to) }, 1e-9)
        assertEquals(listOf(RelationKind.ARRANGEMENT, RelationKind.MIN_DISTANCE), shown.keys.toList(), "most telling first")
    }

    @Test
    fun parallelCylindersShowTheDistanceBetweenTheirAxesAndTheGap() {
        val (one, other) = cylinder(5.0) to cylinder(5.0, Frame(Vec3(30.0, 0.0, 0.0), Vec3.X, Vec3.Y))
        val shown = related(one, one.side, other, other.side)
        assertEquals(Arrangement.PARALLEL.word, shown.getValue(RelationKind.ARRANGEMENT).text)
        assertEquals("30", shown.getValue(RelationKind.BETWEEN_AXES).text)
        assertEquals("20", shown.getValue(RelationKind.MIN_DISTANCE).text)
    }

    @Test
    fun crossedCylindersShowTheAngleBetweenTheirAxes() {
        val (one, other) = cylinder(5.0) to cylinder(2.0, Frame(Vec3(0.0, -20.0, 30.0), Vec3.X, Vec3.Z))
        val shown = related(one, one.side, other, other.side)
        assertEquals(Arrangement.PERPENDICULAR.word, shown.getValue(RelationKind.ARRANGEMENT).text)
        assertTrue(shown.getValue(RelationKind.ANGLE).text.startsWith("90"), "${shown[RelationKind.ANGLE]}")
        assertNull(shown[RelationKind.BETWEEN_AXES], "their axes meet")
    }

    @Test
    fun aCylinderBesideAWallShowsItsAxisToThePlane() {
        val (rod, block) = cylinder(5.0) to box(Vec3(12.0, -5.0, 0.0))
        val shown = related(rod, rod.side, block, block.flat(-Vec3.X))
        assertEquals(Arrangement.PARALLEL.word, shown.getValue(RelationKind.ARRANGEMENT).text)
        assertEquals("12", shown.getValue(RelationKind.AXIS_TO_PLANE).text)
        assertEquals("7", shown.getValue(RelationKind.MIN_DISTANCE).text)
        val square = related(rod, rod.side, block, block.flat(Vec3.Z))
        assertEquals(Arrangement.PERPENDICULAR.word, square.getValue(RelationKind.ARRANGEMENT).text)
    }

    @Test
    fun facingPlanesShowTheirDistanceOnceAndFacesThatMeetShowTheirAngle() {
        val block = box(Vec3.ZERO)
        val apart = related(block, block.flat(Vec3.Z), block, block.flat(-Vec3.Z))
        assertEquals(Arrangement.PARALLEL.word, apart.getValue(RelationKind.ARRANGEMENT).text)
        assertEquals("10", apart.getValue(RelationKind.BETWEEN_PLANES).text)
        assertNull(apart[RelationKind.MIN_DISTANCE], "the same distance, shown once")
        val corner = related(block, block.flat(Vec3.Z), block, block.flat(Vec3.X))
        assertEquals(Arrangement.PERPENDICULAR.word, corner.getValue(RelationKind.ARRANGEMENT).text)
        assertIs<Annotation.Angle>(corner.getValue(RelationKind.ANGLE).drawn)
        assertNull(corner.getValue(RelationKind.MIN_DISTANCE).drawn, "touching faces draw no distance")
    }

    @Test
    fun aRoundFaceShowsItsMainSizesNotEveryEdge() {
        val rod = cylinder(5.0)
        val sizes = checkNotNull(mainSizes(rod.side, { Over.AIR }, Vec3.Z, notation)).map { it.text }
        assertEquals(listOf("⌀ 10", "10"), sizes, "its diameter, once for both rims, and its height")
    }

    @Test
    fun facesHaveTheCentroidOfTheirAreaAndAllAlikeShowHowTheyStand() {
        val block = box(Vec3.ZERO)
        assertEquals(0.0, checkNotNull(centroidOf(listOf(block.flat(Vec3.Z)))).distanceTo(Vec3(5.0, 5.0, 10.0)), 1e-9)
        val sides = listOf(block.flat(Vec3.Z), block.flat(-Vec3.Z), block.flat(Vec3.X))
        assertEquals(0.0, checkNotNull(centroidOf(sides)).distanceTo(Vec3(20.0 / 3.0, 5.0, 5.0)), 1e-9, "weighed by area")
        val rims = listOf(cylinder(5.0), cylinder(8.0), cylinder(9.0))
        assertEquals(Arrangement.COAXIAL, sharedArrangement(rims.map { it.side }, notation))
        assertNull(sharedArrangement(sides, notation), "two parallel and one square: not alike")
    }

    @Test
    fun aRoundFaceHasItsCentreAndWhichWayItsAxisRuns() {
        val rod = cylinder(5.0, Frame(Vec3(1.0, 2.0, 3.0), Vec3.Y, Vec3.Z))
        val round = checkNotNull(roundOf(rod.side))
        assertEquals(0.0, round.centre.distanceTo(Vec3(6.0, 2.0, 3.0)), 1e-9, "on its axis, halfway along it")
        assertEquals(1.0, kotlin.math.abs(checkNotNull(round.axis) dot Vec3.X), 1e-12)
        assertEquals("X 0 deg  Y 90 deg  Z 90 deg", axisAnglesText(round.axis!!, notation))
        val cap = checkNotNull(roundOf(rod.flat(Vec3.X)))
        assertEquals(0.0, cap.centre.distanceTo(Vec3(11.0, 2.0, 3.0)), 1e-9, "a flat round face's centre is its circle's")
        assertEquals("1, 2, 3", pointText(Vec3(1.0, 2.0, 3.0), notation))
        assertNull(roundOf(box(Vec3.ZERO).flat(Vec3.Z)), "a square face is not round")
    }
}
