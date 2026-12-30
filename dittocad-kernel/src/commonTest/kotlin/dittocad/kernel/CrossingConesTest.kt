package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.CrossingCones
import dittocad.kernel.construct.FaceWalls
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CrossingConesTest {
    private val fit = Tolerance.DEFAULT
    private val thickness = 0.5
    private val height = 12.0
    private val slope = 0.1
    private val middle = Vec3.Z * (height / 2.0)
    private val base = 8.0
    private val radial = thickness * hypot(1.0, slope)

    private fun turn(frame: Frame, name: String, outer: Double, inner: Double = 0.0): Body {
        val top = outer + slope * height
        val end = if (inner > 0.0) inner + slope * height else 0.0
        val path = listOf(Vec2(inner, 0.0), Vec2(outer, 0.0), Vec2(top, height), Vec2(end, height))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.polygon(path), frame, axis, TWO_PI, name).orThrow()
    }

    @Test
    fun aBranchOpensTheNearWallAndPreservesTheFarOne() {
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val stem = turn(frame, "stem", base)
        val pipe = turn(Frame(middle, Vec3.X, Vec3.Y), "branch", 2.0)
        val stock = Booleans.union(stem, pipe).orThrow()
        val cones = stock.faces.filter { it.surface is Cone }
        val parent = cones.single { abs((it.surface as Cone).frame.z.z) > fit.angular }
        val open = cones.filter { it !== parent }.map { it.name }.toSet()
        val wall = turn(frame, "wall", base, base - radial)
        val opened = CrossingCones(open, fit, stock::facesOn)
        assertSame(wall, opened.clear(wall, listOf(parent), thickness))
        val distance = base + slope * middle.z - radial / 2.0
        val side = Vec3.Y * distance
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val body = Body(stock.faces + far)
            var seen = 0
            val branches = CrossingCones(emptySet(), fit) { edge -> body.facesOn(edge).also { seen++ } }
            val walls = FaceWalls { face -> branches.clear(wall, listOf(face), thickness) }
            val before = Booleans.runs
            val after = assertNotNull(walls.of(parent))
            val cuts = Booleans.runs - before
            assertTrue(cuts > 0)
            assertSame(after, walls.of(parent))
            assertEquals(cuts, Booleans.runs - before)
            assertEquals(Containment.INSIDE, wall.locate(middle + side, fit))
            assertEquals(Containment.OUTSIDE, after.locate(middle + side, fit))
            assertEquals(Containment.INSIDE, after.locate(middle - side, fit))
            assertEquals(Containment.INSIDE, after.locate(middle + Vec3.X * distance, fit))
            seen to cuts
        }
        assertTrue(counts.first().first > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aRoundedBranchOpensTheWallBetweenItsTangentSides() {
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val stem = turn(frame, "stem", base)
        val origin = middle - Vec3.Y * 3.0
        val outline = Profile.polygon(listOf(Vec2(-2.0, 0.0), Vec2(2.0, 0.0), Vec2(2.6, 6.0), Vec2(-2.6, 6.0)))
        val flats = Solids.extrude(outline, Frame(origin, -Vec3.Z, Vec3.Y), 12.0, "flats").orThrow()
        val end = Frame(origin + Vec3.X * 12.0, Vec3.Z, Vec3.Y)
        val section = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(2.0, 0.0), Vec2(2.6, 6.0), Vec2(0.0, 6.0)))
        val cap = Solids.revolve(section, end, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), PI, "cap").orThrow()
        val branch = Booleans.union(flats, cap).orThrow()
        val stock = Booleans.union(stem, branch).orThrow()
        val parent = stock.faces.single { face ->
            val cone = face.surface as? Cone
            cone != null && abs(cone.frame.z.z) > fit.angular
        }
        val wall = turn(frame, "wall", base, base - radial)
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "far$it").faces }
            val group = Body(stock.faces + far)
            var seen = 0
            val branches = CrossingCones(emptySet(), fit) { edge -> group.facesOn(edge).also { seen++ } }
            val after = assertNotNull(branches.clear(wall, listOf(parent), thickness))
            val near = Vec3.X * (base + slope * middle.z - radial / 2.0)
            assertEquals(Containment.OUTSIDE, after.locate(middle + near, fit))
            assertEquals(Containment.INSIDE, after.locate(middle - near, fit))
            assertEquals(Containment.INSIDE, after.locate(middle + near + Vec3.Z * 2.0, fit))
            checkedProperties(after)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aBranchCrossingTheRimClearsOnlyItsOwnSide() {
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val stem = turn(frame, "stem", base)
        val centre = Vec3.Z * (height - 1.0)
        val pipe = turn(Frame(centre, Vec3.X, Vec3.Y), "branch", 2.0)
        val stock = Booleans.union(stem, pipe).orThrow()
        val parent = stock.faces.single { face ->
            val cone = face.surface as? Cone
            cone != null && abs(cone.frame.z.z) > fit.angular
        }
        val wall = turn(frame, "wall", base, base - radial)
        val radius = base + slope * centre.z - radial / 2.0
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val group = Body(stock.faces + far)
            var seen = 0
            val branches = CrossingCones(emptySet(), fit) { edge -> group.facesOn(edge).also { seen++ } }
            val after = assertNotNull(branches.clear(wall, listOf(parent), thickness))
            val near = centre + Vec3.Y * radius
            assertEquals(Containment.INSIDE, wall.locate(near, fit))
            assertEquals(Containment.OUTSIDE, after.locate(near, fit))
            assertEquals(Containment.INSIDE, after.locate(centre - Vec3.Y * radius, fit))
            assertEquals(1, after.shells.size)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
