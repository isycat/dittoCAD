package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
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
private const val VAULT = 50.0

/**
 * A corner of four faces, one of which moves alone, splits in two: the three that stay still meet where they met, and
 * the moved face meets two of them elsewhere, with a new edge between the two corners. A block cut through one top
 * corner by a slanted plane has such a corner, of its top, two sides and the cut; each moved either way is the block of
 * its new size less what the plane then takes.
 */
class CutCornerTest {
    /** What lies beyond the plane x + y − z = [reach], to be taken away. */
    private fun tool(reach: Double = REACH): Body {
        val turn = Transform.rotation(Vec3(-1.0, 1.0, 0.0).normalized(), acos(-1 / SLOPE))
        return box(200.0, 200.0, 100.0, Vec3(-100.0, -100.0, 0.0), "cut")
            .transformed(Transform.translation(Vec3(reach - DEEP + HIGH, DEEP, HIGH)) after turn)
    }

    private fun cut(): Body = Booleans.subtract(box(LONG, DEEP, HIGH), tool()).orThrow()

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

    /**
     * The block under a vault in place of its flat top, a cylinder of [radius] along x that is highest over the far
     * side, cut as the block is: the cut meets the vault at the corner alone, and along a curve once a face has moved.
     */
    private fun vaulted(long: Double = LONG, deep: Double = DEEP, radius: Double = VAULT, reach: Double = REACH): Body {
        val vault = cylinder(radius, long + 10.0, Frame(Vec3(-5.0, DEEP, HIGH - VAULT), Vec3.Y, Vec3.Z), "vault")
        val under = Booleans.intersect(box(long, deep, HIGH + 10.0), vault).orThrow()
        return Booleans.subtract(under, tool(reach)).orThrow()
    }

    private fun assertVaultMoved(face: (Body) -> Face, by: Double, expected: Body) {
        val body = vaulted()
        val moved = FaceMoves.moved(body, face(body).name, by, Tolerance.DEFAULT) { true }
        assertNear(checkedProperties(expected).volume, checkedProperties(moved).volume, 1e-7, "${face(body).name} moved $by")
    }

    @Test
    fun aSideMovedOutMeetsTheCutUnderAVaultAlongACurve() {
        assertVaultMoved({ it.facing(Vec3.X) }, MOVED, vaulted(long = LONG + MOVED))
        assertVaultMoved({ it.facing(Vec3.Y) }, MOVED, vaulted(deep = DEEP + MOVED))
    }

    @Test
    fun aSideMovedInLeavesTheCutBelowAVault() {
        assertVaultMoved({ it.facing(Vec3.X) }, -MOVED, vaulted(long = LONG - MOVED))
        assertVaultMoved({ it.facing(Vec3.Y) }, -MOVED, vaulted(deep = DEEP - MOVED))
    }

    @Test
    fun aVaultMovedMeetsTheCutAnew() {
        val vault = { body: Body -> body.faces.single { it.surface is Cylinder } }
        assertVaultMoved(vault, MOVED, vaulted(radius = VAULT + MOVED))
        assertVaultMoved(vault, -MOVED, vaulted(radius = VAULT - MOVED))
    }

    @Test
    fun theCutMovedUnderAVaultMeetsItAnew() {
        val cut = { body: Body -> body.facing(Vec3(1.0, 1.0, -1.0)) }
        assertVaultMoved(cut, MOVED, vaulted(reach = REACH + MOVED * SLOPE))
        assertVaultMoved(cut, -MOVED, vaulted(reach = REACH - MOVED * SLOPE))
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
