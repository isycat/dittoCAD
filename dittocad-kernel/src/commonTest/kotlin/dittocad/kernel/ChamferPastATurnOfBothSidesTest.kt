package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.sampled
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The curved edge of a hollow's round side chamfered alone. At its foot both sides change to other faces, the edge going on
 * straight; at its head a rod touches the hollow, and the flat wall over them starts at the line where they touch.
 */
class ChamferPastATurnOfBothSidesTest {
    private val touch = Vec2(-ROUND * cos(TILT), ROUND + ROUND * sin(TILT))
    private val rod = Vec2(-(ROUND + ROD) * cos(TILT), ROUND + (ROUND + ROD) * sin(TILT))

    private fun hollowed(from: Double = touch.x - SIZE): Body {
        val wall = touch + Vec2(sin(TILT), cos(TILT)) * HIGH
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(FAR, 0.0)),
                Segment.LineTo(Vec2(FAR, -DEEP)),
                Segment.LineTo(Vec2(-2 * FAR, -DEEP)),
                Segment.LineTo(Vec2(-2 * FAR, wall.y)),
                Segment.LineTo(wall),
                Segment.LineTo(touch),
                Segment.ArcTo(Vec2(0.0, 0.0), Vec2(0.0, ROUND), true),
            ),
        )
        val block = Solids.extrude(Profile(outline), Frame(Vec3(-WIDE, 0.0, 0.0), Vec3.Y, Vec3.Z), 2 * WIDE, "block").orThrow()
        val round = Solids.cylinder(ROD, 3 * WIDE, "rod", Frame.fromZ(Vec3(-2 * WIDE, rod.x, rod.y), Vec3.X)).orThrow()
        val below = Vec3(3 * WIDE, 2 * FAR, touch.y + 2 * DEEP)
        val under = Solids.box(below, "under", Frame(Vec3(-2 * WIDE, from, -2 * DEEP), Vec3.X, Vec3.Y)).orThrow()
        val ends = Profile.polygon(
            listOf(
                Vec2(0.0, 0.0),
                Vec2(-STEEP * 2 * HIGH, 2 * HIGH),
                Vec2(-3 * WIDE, 2 * HIGH),
                Vec2(-3 * WIDE, -3 * DEEP),
                Vec2(SLANT * 3 * DEEP, -3 * DEEP),
            ),
        )
        val kept = Solids.extrude(ends, Frame(Vec3(0.0, 3 * FAR, 0.0), Vec3.X, Vec3.Z), 6 * FAR, "end").orThrow()
        val void = Booleans.intersect(Booleans.subtract(under, round).orThrow(), kept).orThrow()
        return Booleans.subtract(block, void).orThrow()
    }

    @Test
    fun theBevelRunsOutAtTheFootAndStopsWhereTheRodTouches() {
        val before = hollowed()
        val middle = (PI / 2 + TILT) / 2
        val at = Vec3(0.0, -ROUND * sin(middle), ROUND - ROUND * cos(middle))
        val edge = before.edges.minBy { it.midpoint.distanceTo(at) }
        val after = Blends.chamfer(before, listOf(edge), SIZE, "chamfer").orThrow()
        val taken = MassProperties.of(before).volume - MassProperties.of(after).volume
        val section = SIZE * SIZE / 2 * edge.sampled().zipWithNext { one, next -> one.distanceTo(next) }.sum()
        assertEquals(section, taken, section / 10, "the bevel's section all along the edge, what runs out past it aside")
        assertEquals(emptyList(), BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT))
        assertEquals(before.faces.size + 1, after.faces.size, "the bevel, and no other face")
    }

    /** Where the bevel at the rod's foot lies [turn] round the rod from its lowest line, [share] of the way from the rod to the face it stands on. */
    private fun onBevel(turn: Double, share: Double): Vec3 {
        val foot = Vec3(0.0, rod.x + ROD * sin(turn), rod.y - ROD * cos(turn)).let { it - Vec3.X * (STEEP * it.z) }
        val along = Vec3(-STEEP * sin(turn), cos(turn), sin(turn)).normalized()
        val up = (along * (along dot Vec3.X) - Vec3.X).normalized()
        val out = (Vec3(1.0, 0.0, STEEP) cross along).normalized().let { if (it.z > 0.0) -it else it }
        return foot + (up * (1.0 - share) + out * share) * SIZE
    }

    /** What lies under that bevel round the rod's nearer half: no higher than the slanted face below goes on to, and short of the hollow. */
    private fun atRodsFoot(): Double {
        val (turned, shared) = (PI / 2 + TILT) / STEPS to 1.0 / STEPS
        return (0 until STEPS).sumOf { i ->
            (0 until STEPS).sumOf { j ->
                val at = onBevel((i + 0.5) * turned, (j + 0.5) * shared)
                val one = onBevel((i + 1) * turned, (j + 0.5) * shared) - onBevel(i * turned, (j + 0.5) * shared)
                val other = onBevel((i + 0.5) * turned, (j + 1) * shared) - onBevel((i + 0.5) * turned, j * shared)
                val inHollow = Vec2(at.y, at.z - ROUND).length < ROUND
                val pastTouch = (at.y - touch.x) * sin(TILT) + (at.z - touch.y) * cos(TILT) > 0.0
                val high = min(-at.x - STEEP * at.z, (SLANT - STEEP) * at.z)
                if (inHollow || pastTouch) 0.0 else max(0.0, high) * abs(one.y * other.z - one.z * other.y)
            }
        }
    }

    @Test
    fun theBevelAtTheRodsFootStopsAtTheHollow() {
        val before = hollowed(rod.x)
        val lean = PI / 4
        val edge = before.edges.filter { edge -> before.facesOn(edge).any { it.name.value.startsWith("rod") } }
            .minBy { it.midpoint.distanceTo(Vec3(0.0, rod.x + ROD * sin(lean), rod.y - ROD * cos(lean))) }
        val after = Blends.chamfer(before, listOf(edge), SIZE, "chamfer").orThrow()
        val added = MassProperties.of(after).volume - MassProperties.of(before).volume
        assertEquals(atRodsFoot(), added, added / 100)
        assertEquals(emptyList(), BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT))
        assertEquals(before.faces.size + 1, after.faces.size, "the bevel, and no other face")
    }

    private companion object {
        const val ROUND = 2.0
        const val ROD = 2.5
        const val TILT = 0.12
        const val HIGH = 3.0
        const val DEEP = 3.0
        const val FAR = 6.0
        const val WIDE = 5.0
        const val STEEP = 0.176
        const val SLANT = 0.488
        const val SIZE = 0.5
        const val STEPS = 500
    }
}
