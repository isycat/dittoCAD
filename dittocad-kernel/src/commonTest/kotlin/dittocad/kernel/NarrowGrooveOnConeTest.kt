package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A narrow V groove cut down into a cone's side, both its edges on the cone filleted: the contacts lie on either side of
 * the groove's bottom and meet several radii past it, on the cone, where the fillets run into each other along a seam.
 */
class NarrowGrooveOnConeTest {
    /** A cone cut off at its top, a groove down its side whose bottom lies [BOTTOM] from the axis, each wall [half] off it. */
    private fun grooved(half: Double): Body {
        val open = tan(half) * (BASE - BOTTOM + 1.0)
        val outline = Profile.polygon(listOf(Vec2(BOTTOM, 0.0), Vec2(BASE + 1.0, -open), Vec2(BASE + 1.0, open)))
        val groove = Solids.extrude(outline, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), TALL + 2.0, "groove").orThrow()
        val side = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(BASE, 0.0), Vec2(TOP, TALL), Vec2(0.0, TALL)))
        val cone = Solids.revolve(side, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "cone").orThrow()
        return Booleans.subtract(cone, groove).orThrow()
    }

    private fun filleted(half: Double): Pair<Body, Body> {
        val body = grooved(half)
        val edges = body.edges.filter { edge ->
            val beside = body.facesOn(edge).map { it.surface }
            beside.any { it is Cone } && beside.any { it is Plane } && body.facesOn(edge).any { it.name.value.startsWith("groove") }
        }
        assertEquals(2, edges.size, "the groove's edges on the cone")
        return body to Blends.fillet(body, edges, FILLET, "round").orThrow()
    }

    @Test
    fun filletsOfANarrowGrooveRunIntoEachOtherOnTheConePastItsBottom() {
        // At these widths the contacts meet four, six and ten radii past the groove's bottom.
        listOf(14.0, 9.5, 6.0).forEach { degrees ->
            val (body, made) = filleted(degrees * PI / 180)
            assertEquals(emptyList(), BodyCheck.findings(made), "sound at $degrees°")
            val rounds = made.faces.filter { it.name.value.startsWith("round") }
            assertEquals(2, rounds.size, "one face to each fillet at $degrees°")
            assertEquals(1, Blends.edgesBetween(made, rounds.first().name, rounds.last().name).size, "their seam at $degrees°")
            assertEquals(body.faces.size + 2, made.faces.size, "nothing else made at $degrees°")
        }
    }

    private companion object {
        const val BASE = 12.0
        const val TOP = 6.0
        const val TALL = 6.0
        const val BOTTOM = 9.0
        const val FILLET = 0.2
    }
}
