package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A step's concave fillet, of one radius, climbs over its lip's convex fillet, of another, in a torus about the convex
 * fillet's axis: its ball's centre keeps both radii out from that axis, and the torus's tube is the concave fillet's.
 * The block's front face cuts it. Against the volume worked out in planes through the convex fillet's axis, where the
 * concave fillet adds its corner section over the convex one's round, up to the front face.
 */
class MixedRadiusWrapTest {
    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b)).single()

    private val stepped = Booleans.union(box(40.0, 30.0, 20.0), box(20.0, 30.0, 10.0, Vec3(0.0, 0.0, 20.0), "step")).orThrow()

    private fun simpson(from: Double, to: Double, f: (Double) -> Double): Double {
        val h = (to - from) / STEPS
        return h / 3 * (f(from) + f(to) + (1 until STEPS).sumOf { (if (it % 2 == 1) 4 else 2) * f(from + it * h) })
    }

    private fun section(r: Double) = r * r * (1 - PI / 4)

    /**
     * In the plane through the convex fillet's axis at [theta] from the step's top, the concave fillet's corner section
     * stands on the round, `w` from the wall at `rho` out from the axis up to its ball, and the front face, `convex / sin θ` out, cuts it.
     */
    private fun corner(convex: Double, concave: Double): Double = simpson(0.0, PI / 2) { theta ->
        val cut = convex / sin(theta).coerceAtLeast(1e-300)
        val top = { w: Double -> minOf(convex + concave - sqrt(concave * concave - (concave - w) * (concave - w)), cut) }
        val reaches = convex + concave - cut
        // The front face cuts the section from where the ball's arc rises past it: integrated on either side of that kink.
        val kink = if (reaches > 0.0) concave - sqrt(concave * concave - reaches * reaches).coerceAtMost(concave) else 0.0
        val area = { from: Double, to: Double -> simpson(from, to) { w -> (top(w) * top(w) - convex * convex) / 2 } }
        area(0.0, kink) + area(kink, concave)
    }

    private fun expected(convex: Double, concave: Double) =
        30000.0 - section(convex) * 20.0 + section(concave) * (30.0 - convex) + corner(convex, concave)

    @Test
    fun aConcaveFilletWrapsAConvexOneOfAnotherRadiusInATorus() {
        for ((convex, concave) in listOf(2.0 to 2.0, 2.0 to 1.5, 1.5 to 2.0, 2.0 to 2.0 + 1e-5)) {
            val radii = mapOf(edge(stepped, "box.top", "box.side0") to convex, edge(stepped, "box.top", "step.side1") to concave)
            val result = Blends.filletEach(stepped, radii, "f").orThrow()
            val volume = checkedProperties(result).volume
            assertNear(expected(convex, concave), volume, 1e-7, "a $concave mm concave fillet over a $convex mm convex one:")
            assertTrue(result.faces.any { it.surface is Torus }, "the corner is a torus patch")
        }
    }

    /** The step with its riser's far end moved [lean] along x, turning the riser about the vertical. */
    private fun leaningStep(lean: Double): Body {
        val corners = listOf(Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(20.0 + lean, 30.0), Vec2(0.0, 30.0))
        val riser = Solids.extrude(Profile.polygon(corners), Frame.WORLD, 10.0, "step").orThrow()
        return Booleans.union(box(40.0, 30.0, 20.0), riser.transformed(Transform.translation(Vec3(0.0, 0.0, 20.0)))).orThrow()
    }

    /**
     * Where the riser is turned, the concave ball climbs the convex fillet along an ellipse: the volume runs on into the
     * square step's exact one as the riser straightens, past the riser's own growth of 150 mm³ a millimetre of lean.
     */
    @Test
    fun aConcaveFilletOfAnotherRadiusClimbsAConvexOneAtAnAngle() {
        for ((convex, concave) in listOf(2.0 to 1.5, 1.5 to 2.0)) {
            for (lean in listOf(0.1, 1.0, 5.0)) {
                val stepped = leaningStep(lean)
                val radii = mapOf(edge(stepped, "box.top", "box.side0") to convex, edge(stepped, "box.top", "step.side1") to concave)
                val volume = checkedProperties(Blends.filletEach(stepped, radii, "f").orThrow()).volume
                val grown = volume - expected(convex, concave) - LEAN_GROWTH * lean
                assertTrue(abs(grown) < 0.1 * lean, "a $concave mm concave fillet over a $convex mm convex one at a lean of $lean: $grown")
            }
        }
    }

    private companion object {
        const val LEAN_GROWTH = 150.0

        const val STEPS = 2000
    }
}
