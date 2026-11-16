package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.exact.PredicateWork
import dittocad.kernel.exact.Predicates
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Points drawn on one circle, as a round hole's are in a mesh, lie on it to within a double's rounding: whether a
 * fourth lies inside the circle of three is told at twice a double's digits, always as expansions of the points tell
 * it, and the expansions are left for points that lie on one circle exactly. The work is counted, never timed.
 */
class CloseInCircleTest {
    private fun onCircle(centre: Vec2, radius: Double, angle: Double) = centre + Vec2(cos(angle), sin(angle)) * radius

    /** Three points of a circle counterclockwise and a fourth of it: the circle anywhere, of any size a part has. */
    private fun drawn(random: Random): List<Vec2> {
        val centre = Vec2(random.nextDouble(-500.0, 500.0), random.nextDouble(-500.0, 500.0))
        val radius = random.nextDouble(0.01, 300.0)
        val angles = List(CORNERS) { random.nextDouble(2 * PI) }.sorted()
        return angles.map { onCircle(centre, radius, it) } + onCircle(centre, radius, random.nextDouble(2 * PI))
    }

    @Test
    fun pointsDrawnOnOneCircleAreToldAsExpansionsTellThemAndAlmostNeverByThem() {
        val random = Random(SEED)
        val before = PredicateWork.expansions
        repeat(CASES) { case ->
            val (a, b, c, d) = drawn(random)
            assertEquals(Predicates.expandedInCircle(a, b, c, d), Predicates.inCircle(a, b, c, d), "case $case: $a $b $c $d")
        }
        val expanded = PredicateWork.expansions - before
        assertTrue(expanded * RARE < CASES, "$expanded of $CASES took expansions")
    }

    @Test
    fun pointsExactlyOnOneCircleAreOnItAndOneNudgedOffItIsOffIt() {
        // Whole points 5 from the origin, moved together by whole steps: on one circle with nothing rounded.
        val ring = listOf(Vec2(5.0, 0.0), Vec2(3.0, 4.0), Vec2(-4.0, 3.0), Vec2(0.0, -5.0), Vec2(4.0, -3.0))
        listOf(Vec2(0.0, 0.0), Vec2(1024.0, -4096.0), Vec2(-37.0, 12.0)).forEach { by ->
            val (a, b, c, d) = ring.map { it + by }
            assertEquals(0, Predicates.inCircle(a, b, c, d), "on the circle, moved by $by")
            val out = Vec2(d.x, d.y.nextDown())
            val inside = Vec2(d.x, d.y.nextUp())
            assertEquals(-1, Predicates.inCircle(a, b, c, out), "a step outside, moved by $by")
            assertEquals(1, Predicates.inCircle(a, b, c, inside), "a step inside, moved by $by")
            assertEquals(Predicates.expandedInCircle(a, b, c, out), Predicates.inCircle(a, b, c, out))
        }
    }

    /** A plate with [across] by [across] round holes through it. */
    private fun holed(across: Int): Body = (0 until across * across).fold(
        Solids.box(Vec3(PITCH * (across + 1), PITCH * (across + 1), THICK), "plate", Frame.WORLD).orThrow(),
    ) { plate, k ->
        val at = Frame.WORLD.copy(origin = Vec3(PITCH * (1 + k % across), PITCH * (1 + k / across), -THICK))
        Booleans.subtract(plate, Solids.cylinder(RADIUS, 3 * THICK, "hole$k", at).orThrow()).orThrow()
    }

    @Test
    fun aFaceWithManyRoundHolesIsMeshedWithExpansionsForFewOfItsPoints() {
        val plate = holed(ACROSS)
        val before = PredicateWork.expansions
        val mesh = Tessellator(CHORD).mesh(plate).orThrow()
        val expanded = PredicateWork.expansions - before
        val points = mesh.faces.filter { it.face.loops.size > ACROSS }.sumOf { it.positions.size }
        assertTrue(points > ACROSS * ACROSS * ROUND, "the holed faces have $points points")
        assertTrue(expanded * RARE < points, "$expanded tests took expansions for $points points of the holed faces")
    }

    private companion object {
        const val SEED = 20261116
        const val CASES = 20_000
        const val CORNERS = 3

        /** Fewer than one in this many may take expansions. */
        const val RARE = 20
        const val ACROSS = 5
        const val PITCH = 20.0
        const val THICK = 5.0
        const val RADIUS = 6.0
        const val CHORD = 0.01

        /** A hole's rim is drawn in more points than this. */
        const val ROUND = 20
    }
}
