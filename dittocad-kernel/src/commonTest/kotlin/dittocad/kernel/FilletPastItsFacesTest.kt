package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Fillets far larger than the faces of the edges they round (Wabeco Plateau rond's fillets set to 500 mm). Each is
 * refused as too large for its edges, at those edges. They were refused for whatever the build ran into far off ("curves
 * where two surfaces osculate rather than cross are not built yet", at a point 496 mm off the part), or made wrong: a
 * step rounded at 500 mm by taking the whole step away, a post's foot rounded at 500 mm reaching 510 mm out from it.
 */
class FilletPastItsFacesTest {
    // A base 40 by 30 by 5 with a step 10 wide and 3 high along its far end, and the same base with a post 10 in radius
    // and 3 high in its middle.
    private val base = box(40.0, 30.0, 5.0, Vec3.ZERO, "base")
    private val stepped = Booleans.union(base, box(10.0, 30.0, 3.0, Vec3(30.0, 0.0, 5.0), "step")).orThrow()
    private val posted = Booleans.union(base, cylinder(10.0, 8.0, Frame(Vec3(20.0, 15.0, 0.0), Vec3.X, Vec3.Y), "post")).orThrow()

    @Test
    fun aRoundWhoseEdgeWouldLiePastItsFacesIsRefusedAsTooLarge() {
        val top = stepped.edges.filter { it.curve is Line && abs(it.midpoint.z - 8.0) < 1e-9 && abs(it.midpoint.x - 30.0) < 1e-9 }
        val said = refusedAt(stepped, top)
        assertTrue("too large for the edge between" in said && "past the whole face" in said, said)
        // Smaller, it is made.
        assertIs<Outcome.Done<Body>>(Blends.fillet(stepped, top, 2.0, "fillet"))
    }

    @Test
    fun aFilletReachingPastThePartIsRefusedAsTooLarge() {
        val foot = posted.edges.filter { it.curve !is Line && abs(it.midpoint.z - 5.0) < 1e-9 }
        val said = refusedAt(posted, foot)
        assertTrue("too large for these edges" in said && "outside the part" in said, said)
        assertIs<Outcome.Done<Body>>(Blends.fillet(posted, foot, 2.0, "fillet"))
    }

    /** What a fillet of 500 on [edges] of [body] is refused with, checked to be at those edges. */
    private fun refusedAt(body: Body, edges: List<Edge>): String {
        val refused = assertIs<Outcome.Failed>(Blends.fillet(body, edges, 500.0, "fillet"))
        assertTrue(refused.failure.at.all { at -> edges.any { it.distanceTo(at) < 1e-6 } }, "at the edges: ${refused.failure.at}")
        return refused.failure.said.toString()
    }
}
