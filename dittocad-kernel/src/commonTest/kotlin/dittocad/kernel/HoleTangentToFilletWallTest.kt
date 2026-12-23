package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Wedges
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An inside fillet along the foot of a wall that runs smoothly into a hole at its end, the hole cut through the fillet's
 * end. Resized, the fillet blended anew runs on into the hole, and the hole is cut through it again. Put back by its
 * wedge, the wedge runs on into the hole only as far as its corner and rails go into the hole's round wall: the hole's
 * wall meets the end of the fillet's edge nearly square to it, and its tangent plane there says nothing of how far.
 */
class HoleTangentToFilletWallTest {
    // Laid at a slant, as a file's part lies, so that the hole's wall meets the wall's face only nearly square to the fillet.
    private val tilt = Transform.rotation(Vec3.X, TILT)

    private fun at(x: Double, y: Double, z: Double) = tilt.point(Vec3(x, y, z))

    private fun frame(origin: Vec3, x: Vec3, y: Vec3) = Frame(tilt.point(origin), tilt.direction(x), tilt.direction(y))

    /**
     * A 40 by 20 by 10 base whose top slopes off from the foot of a 5 mm thick wall along its back, the wall ending on a
     * 9 mm thick block at its end, the foot of the wall rounded at [radius] (sharp at 0): the corner it rounds is not square.
     */
    private fun rounded(radius: Double): Body {
        val sloping = Vec3(0.0, cos(SLOPE), sin(SLOPE))
        val up = Vec3(0.0, -sin(SLOPE), cos(SLOPE))
        val foot = Vec3(0.0, WALL, TOP)
        val base = Solids.box(Vec3(40.0, 20.0, TOP), "base", frame(foot - sloping * WALL - up * TOP, Vec3.X, sloping)).orThrow()
        val wall = Solids.box(Vec3(END, WALL, 2 * TOP), "wall", frame(Vec3.ZERO, Vec3.X, Vec3.Y)).orThrow()
        val block = Solids.box(Vec3(40.0 - END, WALL + 2 * HOLE, 2 * TOP), "block", frame(Vec3(END, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val stepped = listOf(wall, block).fold(base) { made, piece -> Booleans.union(made, piece).orThrow() }
        val corner = at(END / 2, WALL, TOP)
        val edge = stepped.faces.flatMap { it.edges }.distinct().single { it.midpoint.distanceTo(corner) <= 1e-9 }
        return if (radius == 0.0) stepped else Blends.fillet(stepped, listOf(edge), radius, "round").orThrow()
    }

    /**
     * [rounded] with a hole of radius 2 through it at the wall's end, leaning along the wall by [leaning], its side touching the wall's
     * face along a line through the wall's foot where it ends: the wall runs smoothly into the hole there, and the
     * hole cuts the fillet's end away.
     */
    private fun holed(radius: Double, leaning: Double = TILT): Body {
        val lean = Vec3(cos(leaning), 0.0, -sin(leaning))
        val axis = Vec3(sin(leaning), 0.0, cos(leaning))
        val foot = Vec3(END, WALL + HOLE, TOP) - axis * (TOP + 5.0)
        val hole = cylinder(HOLE, 40.0, frame(foot, lean, Vec3.Y), "hole")
        return Booleans.subtract(rounded(radius), hole).orThrow()
    }

    @Test
    fun theFilletEndingOnTheHoleIsResized() = listOf(TILT, -TILT).forEach { leaning ->
        val body = holed(1.0, leaning)
        val rounds = Rounds.of(body).map { it.face }.toSet()
        listOf(0.6, 1.4).forEach { radius ->
            val resized = Rounds.resize(body, rounds, radius).orThrow()
            assertNear(checkedProperties(holed(radius, leaning)).volume, checkedProperties(resized).volume, 1e-9, "$leaning at $radius:")
            assertEquals(body.faces.map { it.name }.toSet(), resized.faces.map { it.name }.toSet(), "every face named as it was")
        }
    }

    /** The faces beside a fillet close over it the same way whatever size it goes back at. */
    @Test
    fun aFilletTriedAtOneSizeAfterAnotherComesOffOnce() {
        val body = holed(1.0)
        val rounds = Rounds.of(body).map { it.face }.toSet()
        val before = RoundWork.closings
        listOf(0.6, 1.4).forEach { radius -> Rounds.resize(body, rounds, radius).orThrow() }
        assertEquals(1L, RoundWork.closings - before, "the faces beside the fillet closed over it once")
    }

    /** Put back by its wedge, as where blending the edge anew is refused: the fillet runs on into the hole and no further. */
    @Test
    fun theFilletEndingOnTheHoleGoesBackByItsWedge() = listOf(TILT, -TILT).forEach { leaning ->
        val body = holed(1.0, leaning)
        val chain = Rounds.of(body)
        assertEquals(1, chain.size, "one fillet, ending on the hole")
        val sharp = Rounds.remove(body, setOf(chain.single().face)).orThrow()
        listOf(0.6, 1.4).forEach { radius ->
            val made = Wedges.rounded(sharp, body, chain, radius, Tolerance.DEFAULT)
            assertNear(checkedProperties(holed(radius, leaning)).volume, checkedProperties(made).volume, 1e-9, "$leaning at $radius:")
            assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "every face named as it was")
        }
    }

    /** Taken off, the fillet leaves the solid as if never rounded, whichever way the hole leans along the wall. */
    @Test
    fun theFilletEndingOnTheHoleComesOff() {
        listOf(TILT, -TILT).forEach { leaning ->
            val body = holed(1.0, leaning)
            val sharp = Rounds.remove(body, setOf(Rounds.of(body).single().face)).orThrow()
            assertNear(checkedProperties(holed(0.0, leaning)).volume, checkedProperties(sharp).volume, 1e-9, "leaning $leaning:")
        }
    }

    private companion object {
        const val WALL = 5.0
        const val TOP = 10.0
        const val HOLE = 2.0
        const val TILT = 0.3
        const val END = 38.0
        const val SLOPE = -0.12
    }
}
