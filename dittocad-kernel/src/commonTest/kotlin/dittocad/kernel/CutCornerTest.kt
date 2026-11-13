package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.transformed
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.Test

private const val LONG = 40.0
private const val DEEP = 30.0
private const val HIGH = 20.0

/** The cut's plane is x + y − z = REACH: through the block's top corner, down to its bottom. */
private const val REACH = LONG + DEEP - HIGH
private const val MOVED = 2.0
private val SLOPE = sqrt(3.0)

/**
 * A corner of four faces, one of which moves alone, splits in two: the three that stay still meet where they met, and
 * the moved face meets two of them elsewhere, with a new edge between the two corners. A block cut through one top
 * corner by a slanted plane has such a corner, of its top, two sides and the cut; each moved either way is the block of
 * its new size less what the plane then takes.
 */
class CutCornerTest {
    private fun cut(): Body {
        val turn = Transform.rotation(Vec3(-1.0, 1.0, 0.0).normalized(), acos(-1 / SLOPE))
        val tool = box(200.0, 200.0, 100.0, Vec3(-100.0, -100.0, 0.0), "cut")
            .transformed(Transform.translation(Vec3(LONG, DEEP, HIGH)) after turn)
        return Booleans.subtract(box(LONG, DEEP, HIGH), tool).orThrow()
    }

    /** A block [long] by [deep] by [high] from the origin, less what lies beyond the plane x + y − z = [reach]. */
    private fun volume(long: Double = LONG, deep: Double = DEEP, high: Double = HIGH, reach: Double = REACH): Double {
        val leg = long + deep - reach
        return long * deep * high - (leg.pow(3) - max(leg - high, 0.0).pow(3)) / 6
    }

    private fun Body.facing(way: Vec3): Face = faces.single { it.normalAt(it.bounds.center).distanceTo(way.normalized()) < 1e-9 }

    private fun assertMoved(way: Vec3, by: Double, expected: Double) {
        val body = cut()
        val moved = FaceMoves.moved(body, body.facing(way).name, by, Tolerance.DEFAULT) { true }
        assertNear(expected, checkedProperties(moved).volume, what = "the face towards $way moved $by")
    }

    @Test
    fun theBlockIsCutThroughItsCorner() = assertNear(volume(), checkedProperties(cut()).volume)

    @Test
    fun theTopMovedUpLeavesTheCutBelowIt() = assertMoved(Vec3.Z, MOVED, volume(high = HIGH + MOVED))

    @Test
    fun theTopMovedDownMeetsTheCutAlongAnEdge() = assertMoved(Vec3.Z, -MOVED, volume(high = HIGH - MOVED))

    @Test
    fun aSideMovedOutMeetsTheCutUnderTheTop() {
        assertMoved(Vec3.X, MOVED, volume(long = LONG + MOVED))
        assertMoved(Vec3.Y, MOVED, volume(deep = DEEP + MOVED))
    }

    @Test
    fun aSideMovedInLeavesTheCutBelowTheTop() {
        assertMoved(Vec3.X, -MOVED, volume(long = LONG - MOVED))
        assertMoved(Vec3.Y, -MOVED, volume(deep = DEEP - MOVED))
    }

    @Test
    fun theCutMovedOutLeavesTheSidesToMeet() = assertMoved(Vec3(1.0, 1.0, -1.0), MOVED, volume(reach = REACH + MOVED * SLOPE))

    @Test
    fun theCutMovedInCutsTheTop() = assertMoved(Vec3(1.0, 1.0, -1.0), -MOVED, volume(reach = REACH - MOVED * SLOPE))
}
