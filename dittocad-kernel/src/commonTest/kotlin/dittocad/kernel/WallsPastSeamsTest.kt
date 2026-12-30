package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WallsPastSeams
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WallsPastSeamsTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5
    private val radius = 20.0
    private val chamfer = 0.5
    private val depth = 1.25
    private val rise = 5.0
    private val near = Vec2(5.0, 8.0)
    private val far = Vec2(24.0, 24.0)

    /** A round plate with a chamfered top edge and a block over a part of that edge, two of its sides oblique to it. */
    private fun part(): Body {
        val outline = listOf(
            Vec2(0.0, -depth),
            Vec2(radius, -depth),
            Vec2(radius, -chamfer),
            Vec2(radius - chamfer, 0.0),
            Vec2(0.0, 0.0),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val plate = Solids.revolve(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, TWO_PI, "plate").orThrow()
        val block = box(far.x - near.x, far.y - near.y, depth + rise, Vec3(near.x, near.y, -depth), "block")
        return Booleans.union(plate, block).orThrow()
    }

    /** The area of the plate's round [rho] in radius and of the block together, the block's sides moved in by [inset]. */
    private fun section(rho: Double, inset: Double): Double {
        fun under(y: Double) = (y * sqrt(rho * rho - y * y) + rho * rho * asin(y / rho)) / 2
        val side = near.x + inset
        val (from, to) = near.y + inset to sqrt(rho * rho - side * side)
        val shared = under(to) - under(from) - side * (to - from)
        return PI * rho * rho + (far.x - near.x - 2 * inset) * (far.y - near.y - 2 * inset) - shared
    }

    /** The volume of the part above its floor with every other face moved in by [inset]. */
    private fun volume(inset: Double): Double {
        val straight = radius - inset
        val slope = radius - chamfer - inset * sqrt(2.0)
        val (low, top) = slope - straight to -inset
        val radii = listOf(straight, (straight + slope - top) / 2, slope - top)
        val simpson = radii.zip(listOf(1, 4, 1)) { rho, share -> share * section(rho, inset) }
        val block = (far.x - near.x - 2 * inset) * (far.y - near.y - 2 * inset) * rise
        return section(straight, inset) * (low + depth) + simpson.sum() * (top - low) / 6 + block
    }

    @Test
    fun onlyCornersOnTheWallAreCheckedWhenItIsCutBack() {
        val body = part()
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(4.0, 0.0), Vec2(4.0, 2.0), Vec2(2.0, 2.0), Vec2(2.0, 4.0), Vec2(0.0, 4.0)),
        )
        val tool = cylinder(radius, depth, Frame(-Vec3.Z * depth, Vec3.X, Vec3.Y), "wall")
        val expected = checkedProperties(WallsPastSeams(body, wall, fit, emptySet()).clear(tool, body.faces)).volume
        fun work(count: Int): Pair<Long, Long> {
            val away = (1..count).flatMap { i ->
                val frame = Frame(Vec3.X * (far.x + i * rise), Vec3.X, Vec3.Y)
                Solids.extrude(outline, frame, rise, "far$i").orThrow().faces
            }
            val seams = WallsPastSeams(Body(body.faces + away), wall, fit, emptySet())
            val before = Booleans.runs
            val after = seams.clear(tool, body.faces)
            val cuts = Booleans.runs - before
            assertEquals(expected, checkedProperties(after).volume)
            assertTrue(seams.cornersRead > 0)
            assertTrue(cuts <= seams.cornersRead)
            return seams.cornersRead to cuts
        }
        assertEquals(work(10), work(1000))
    }

    @Test
    fun aBlockAtTheSeamNeedsNoCutUntilItReachesTheInsetCylinder() {
        val beside = Frame.WORLD.copy(origin = Vec3.X * 6.0)
        val left = cylinder(5.0, 8.0, name = "left")
        val right = cylinder(5.0, 8.0, beside, "right")
        val stock = Booleans.union(left, right).orThrow()
        val onLeft = stock.faces.filter { (it.surface as? Cylinder)?.frame?.origin?.x == 0.0 }
        val outside = box(0.2, 0.2, 0.2, Vec3(2.9, 3.9, 0.1), "outside")
        val touching = box(0.2, 0.2, 0.2, Vec3(3.1, 3.6, 0.1), "touching")
        val crossing = box(0.2, 0.2, 0.2, Vec3(2.9, 3.25, 0.1), "crossing")
        val inset = cylinder(5.0 - wall, 8.0, beside, "inset")
        val expected = Booleans.subtract(crossing, inset).orThrow()
        assertTrue(expected.properties.volume < crossing.properties.volume)
        fun work(count: Int): Pair<Long, Long> {
            val away = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "far$it").faces }
            val seams = WallsPastSeams(Body(stock.faces + away), wall, fit, emptySet())
            val before = Booleans.runs
            assertSame(outside, seams.clear(outside, onLeft))
            assertTrue(seams.cornersRead > 0)
            // The nearest edge through (3.3, 3.6) lies exactly on the inset circle about (6, 0).
            assertSame(touching, seams.clear(touching, onLeft))
            assertEquals(0L, Booleans.runs - before)
            val actual = seams.clear(crossing, onLeft)
            val cuts = Booleans.runs - before
            assertTrue(cuts > 0)
            assertNear(expected.properties.volume, checkedProperties(actual).volume)
            return seams.cornersRead to cuts
        }
        assertEquals(work(10), work(1000))
    }

    @Test
    fun aRoundWallCanCrossBetweenItsVertices() {
        val beside = Frame.WORLD.copy(origin = Vec3.X * 6.0)
        val left = cylinder(5.0, 8.0, name = "left")
        val right = cylinder(5.0, 8.0, beside, "right")
        val stock = Booleans.union(left, right).orThrow()
        val onLeft = stock.faces.filter { (it.surface as? Cylinder)?.frame?.origin?.x == 0.0 }
        val tool = cylinder(0.55, 0.2, Frame.WORLD.copy(origin = Vec3(3.0, 4.0, 0.1)), "round")
        val inset = cylinder(5.0 - wall, 8.0, beside, "inset")
        val expected = Booleans.subtract(tool, inset).orThrow()
        assertTrue(expected.properties.volume < tool.properties.volume)
        val actual = WallsPastSeams(stock, wall, fit, emptySet()).clear(tool, onLeft)
        assertNear(expected.properties.volume, checkedProperties(actual).volume)
    }

    @Test
    fun plateAndBlockAreHollowUpToTheirWallsWhereTheChamferEndsAtTheBlock() {
        val body = part()
        // Faces off by the precision leave the volume off by that times their area.
        val off = checkedProperties(body).area * fit.linear
        assertEquals(volume(0.0), checkedProperties(body).volume, off)
        val floor = body.faces.single { face -> face.edges.all { it.midpoint.z == -depth } }
        val shell = assertNotNull(DeMorganShell.hollow(body, wall, setOf(floor.name), "shell", fit))
        assertEquals(volume(0.0) - volume(wall), checkedProperties(shell).volume, off)
    }
}
