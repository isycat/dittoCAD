package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val THICK = 2.0
private const val THIN = 1.5
private const val LONG = 10.0

/** How far the rods' axes lie nearer than their radii together: none, and as little as rounding leaves. */
private val NEARER = listOf(0.0, 1e-15, 4e-15, 1.6e-14)

/** A rod along y whose frame's x points at where it touches the other, and one along z beside it, [nearer] than touching. */
private fun rods(nearer: Double): Pair<Cylinder, Cylinder> =
    Cylinder(Frame(Vec3.ZERO, Vec3.X, -Vec3.Z), THICK) to Cylinder(Frame(Vec3.X * (THICK + THIN - nearer), Vec3.Y, -Vec3.X), THIN)

/**
 * Two rods crossed square, their axes as far apart as their radii together, touch at one point: a screw's shank against
 * a pin across it. Along the lines of the first, the second's discriminant is below zero but at that point, where it is
 * zero, or as little above it as rounding leaves; the lines were judged all to cross the second twice by its value at
 * the first line's angle, which was that point's, and two branches all round that do not exist were traced and lost.
 */
class TouchingRodsTest {
    @Test
    fun rodsCrossedSquareTouchingMeetInNoCurve() {
        NEARER.forEach { nearer ->
            val (thick, thin) = rods(nearer)
            listOf(thick to thin, thin to thick).forEach { (a, b) ->
                val met = assertIs<SurfaceIntersection.Curves>(intersect(a, b, Tolerance.DEFAULT), "$nearer nearer")
                assertEquals(emptyList(), met.curves, "$nearer nearer")
            }
        }
    }

    @Test
    fun solidRodsCrossedSquareTouchingShareNothing() {
        NEARER.forEach { nearer ->
            val (thick, thin) = rods(nearer)
            val along = cylinder(THICK, LONG, Frame(Vec3.Y * (-LONG / 2), thick.frame.x, thick.frame.y))
            val across = cylinder(THIN, LONG, Frame(thin.frame.origin - Vec3.Z * (LONG / 2), thin.frame.x, thin.frame.y))
            val shared = Booleans.intersect(along, across).orThrow()
            val volume = if (shared.isEmpty) 0.0 else MassProperties.of(shared).volume
            assertEquals(0.0, volume, "$nearer nearer: what they share")
        }
    }
}
