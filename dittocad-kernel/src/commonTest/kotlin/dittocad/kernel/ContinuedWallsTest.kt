package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.CrossingWalls
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SupportOutlines
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ContinuedWallsTest {
    private val block = box(10.0, 10.0, 4.0, name = "body")
    private val seed = assertNotNull(block.faceCalled(FaceName("body.top")))
    private val tolerance = Tolerance.DEFAULT

    private fun patch(height: Double, slope: Double): Face {
        val x = Vec3(1.0, 0.0, slope).normalized()
        val origin = Vec3(5.0, -15.0, height) - x * 20.0 - (x cross Vec3.Y)
        val cap = Solids.box(Vec3(40.0, 40.0, 1.0), "cap", Frame(origin, x, Vec3.Y)).orThrow()
        return assertNotNull(cap.faceCalled(FaceName("cap.top")))
    }

    private fun enlarged(wall: Face): Face {
        val normal = wall.normalAt(wall.edges.first().midpoint)
        val along = Vec3(abs(normal.y), abs(normal.x), 0.0) * 12.0
        val wide = Solids.box(Vec3(10.0, 10.0, 12.0) + along, "body", Frame(-Vec3.Z * 4.0 - along * 0.5, Vec3.X, Vec3.Y)).orThrow()
        return wall.withBoundary(assertNotNull(wide.faceCalled(wall.name)))
    }

    private fun Face.withBoundary(sheet: Face) = Face(surface, forward, sheet.loops, name, origins)

    private fun join(body: Body, top: Face, patch: Face, grow: (Face) -> Face): Body {
        val walls = top.edges.flatMap(body::facesOn).distinct().filterNot { it === top }
        val cuts = SupportOutlines.of(patch, walls, walls.associateWith(grow), tolerance).orThrow()
        val centre = cuts.regions.getValue(patch).single { it.face.edges.all(cuts.crossings::containsKey) }.face
        val plane = patch.surface as Plane
        val kept = walls.associateWith { wall ->
            val regions = cuts.regions.getValue(wall)
            regions.forEach { assertEquals(wall.locate(it.inside, tolerance) == Containment.INSIDE, it.inWall) }
            val chosen = regions.filter { region ->
                plane.signedDistance(region.inside) < 0 && (region.inWall || region.face.edges.any { it in centre.edges })
            }
            val uses = chosen.flatMap { it.face.loops }.flatMap { it.coedges }.groupBy { it.edge }
            val rim = uses.values.mapNotNull { it.singleOrNull() }
            val loops = RegionTracer(wall.surface, wall.forward, tolerance).trace(rim, emptyList()).single()
            Face(wall.surface, wall.forward, loops, wall.name, wall.origins)
        }
        val named = Face(centre.surface, centre.forward, centre.loops, top.name, top.origins)
        val out = plane.signedDistance(top.bounds.center) < 0
        return assertNotNull(
            with(CrossingWalls(body, top, tolerance)) {
                join(
                    listOf(named),
                    emptyList(),
                    kept,
                    out,
                )
            },
        )
    }

    @Test
    fun aPlaneCrossingTheOldRimBothAddsAndRemovesMaterial() {
        for (height in listOf(2.0, 4.0, 5.0)) {
            val result = join(block, seed, patch(height, 0.1), ::enlarged)
            assertNear(100.0 * height, checkedProperties(result).volume)
            val top = assertNotNull(result.faceCalled(seed.name))
            assertTrue(top.edges.all { result.facesOn(it).size == 2 })
        }
    }

    @Test
    fun theOriginalEndSurvivesWhereTheLandingUsesItsEdges() {
        val result = join(block, seed, patch(4.0, 0.0), ::enlarged)
        assertEquals(seed.edges.toSet(), assertNotNull(result.faceCalled(seed.name)).edges.toSet())
        assertNear(400.0, checkedProperties(result).volume)
    }

    private fun frustum(bottom: Double, top: Double): Body {
        val height = top - bottom
        val path = listOf(Vec2(10.0 - bottom, 0.0), Vec2(10.0 - top, height), Vec2(0.0, height), Vec2(0.0, 0.0))
        return Solids.revolve(
            Profile(ProfileLoop.Path(Vec2(0.0, 0.0), path.map(Segment::LineTo))),
            Frame(Vec3(5.0, 5.0, bottom), Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "body",
        ).orThrow()
    }

    @Test
    fun tiltedRingsCarryTheWallThroughTheOldTop() {
        val slope = 0.1
        val plane = patch(4.0, slope)
        val tube = cylinder(3.0, 4.0, Frame(Vec3(5.0, 5.0, 0.0), Vec3.X, Vec3.Y), "body")
        val extended = cylinder(3.0, 12.0, Frame(Vec3(5.0, 5.0, -4.0), Vec3.X, Vec3.Y), "body")
        fun clipped(body: Body, larger: Body): Double {
            val top = body.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.0 }
            val wall = larger.faces.single { it.surface !is Plane }
            return checkedProperties(join(body, top, plane) { it.withBoundary(wall) }).volume
        }
        assertNear(36.0 * PI, clipped(tube, extended))
        val tip = (10.0 - 4.0).pow(3) / (1.0 - slope * slope).pow(1.5)
        assertNear(PI * (10.0.pow(3) - tip) / 3, clipped(frustum(0.0, 4.0), frustum(-4.0, 8.0)))
    }

    @Test
    fun anOldHoleIsOutsideOnBothSidesOfTheNewCut() {
        val base = box(10.0, 10.0, 1.0, -Vec3.Z, "block")
        val pipe = cylinder(2.0, 3.0, Frame(Vec3(5.0, 5.0, -2.0), Vec3.X, Vec3.Y), "pipe")
        val ring = Booleans.subtract(base, pipe).orThrow().faces.single { it.loops.size == 2 && it.bounds.center.z == 0.0 }
        val wide = box(16.0, 16.0, 1.0, Vec3(-3.0, -3.0, -1.0), "wide")
        val outer = ring.withBoundary(assertNotNull(wide.faceCalled(FaceName("wide.top"))))
        val blade = box(1.0, 20.0, 4.0, Vec3(5.0, -5.0, -2.0), "blade")
        val cut = assertNotNull(blade.faceCalled(FaceName("blade.side3")))
        val outlines = SupportOutlines.of(cut, listOf(ring), mapOf(ring to outer), tolerance).orThrow()
        val cells = outlines.regions.getValue(ring)
        val (wall, outside) = cells.partition { it.inWall }
        assertEquals(2, wall.size)
        wall.forEach { assertNear(50.0 - 2 * PI, it.area) }
        assertEquals(4, outside.size)
        outside.sortedBy { it.area }.take(2).forEach { assertNear(2 * PI, it.area) }
    }

    @Test
    fun continuingTheCornersTracesTheSameLoopsAmongUnrelatedBoxes() {
        val plane = patch(5.0, 0.0)
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(block.faces + boxes)
            val before = BooleanWork.loops
            val joined = join(body, seed, plane, ::enlarged)
            val traced = BooleanWork.loops - before
            assertSame(boxes.last(), joined.faceCalled(boxes.last().name))
            assertTrue(traced > 0)
            traced
        }
        assertEquals(counts.first(), counts.last())
    }
}
