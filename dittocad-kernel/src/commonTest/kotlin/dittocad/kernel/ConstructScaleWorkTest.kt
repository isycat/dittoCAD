package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Lean
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

/** Output-identity checks for linear-time [Solids.leaning] stretch chaining and multi-hole [Solids.revolve]. */
class ConstructScaleWorkTest {
    @Test
    fun leaningAcrossManyStretchesPreservesExactVolume() {
        val stretches = (0 until 20).map { i -> Lean(1.0, Vec2(if (i % 2 == 0) 0.5 else -0.5, 0.0)) }
        val solid = Solids.leaning(Profile.rectangle(4.0, 3.0), Frame.WORLD, stretches, "lean").orThrow()
        assertNear(4.0 * 3.0 * 20.0, checkedProperties(solid).volume, what = "leaning prism volume")
        assertEquals(2 + 4 * 20, solid.faces.size, "caps plus four side faces per stretch")
    }

    @Test
    fun revolveWithManyCircularHoleRingsPreservesExactVolume() {
        val outer = ProfileLoop.Round(Vec2(30.0, 0.0), 12.0)
        val holes = (0 until 12).map { i ->
            val angle = i * 2.0 * PI / 12.0
            ProfileLoop.Round(Vec2(30.0 + 7.0 * kotlin.math.cos(angle), 7.0 * kotlin.math.sin(angle)), 1.0, counterclockwise = false)
        }
        val body = Solids.revolve(Profile(outer, holes), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2.0 * PI, "torus").orThrow()
        val expected = (2.0 * PI * 30.0) * (PI * 12.0 * 12.0) -
            holes.sumOf { h -> (2.0 * PI * h.centre.x) * (PI * h.radius * h.radius) }
        assertNear(expected, checkedProperties(body).volume, 1e-6, "hollowed torus volume")
        assertEquals(1 + holes.size, body.faces.size, "one outer torus face plus one per circular hole ring")
    }
}
