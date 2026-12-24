package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.GrownBack
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A fillet along a hollow wall that runs on smoothly into a flat one ends on the flat one, grown back until it cuts the round. */
class FilletEndGrownBackOverTest {
    private val up = Vec3(0.0, -1.0, 1.0).normalized()

    /** A plate under z = 0 whose side leans out 45 degrees: from y = 0 up to x = 0, on from y = [BEND] x², a B-spline, up to [RUN]. */
    private fun plate(): Body {
        val across = sqrt(0.5)
        val far = Vec2(RUN, BEND * RUN * RUN * across)
        val hollow = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(Vec3(far.x, far.y, 0.0), Vec3(RUN / 2, 0.0, 0.0), Vec3.ZERO),
        )
        val outline = listOf(
            Segment.LineTo(Vec2(RUN, -DEEP)),
            Segment.LineTo(far),
            Segment.CurveTo(Vec2(0.0, 0.0), hollow),
            Segment.LineTo(Vec2(-FLAT, 0.0)),
            Segment.LineTo(Vec2(-FLAT, -DEEP)),
        )
        val frame = Frame(up * -HIGH, Vec3.X, Vec3(0.0, 1.0, 1.0).normalized())
        val leaning = Solids.extrude(Profile(ProfileLoop.Path(Vec2(-FLAT, -DEEP), outline)), frame, 3 * HIGH, "plate").orThrow()
        return Booleans.subtract(leaning, box(4 * FLAT, 8 * HIGH, 4 * HIGH, Vec3(-2 * FLAT, -4 * HIGH, 0.0), "above")).orThrow()
    }

    private fun Body.hollowRim(): Edge = edges.single { edge ->
        abs(edge.midpoint.z) < 1e-6 && facesOn(edge).any { it.surface is BSplineSurface }
    }

    @Test
    fun theFlatWallGrowsBackUntilItCutsTheRound() {
        val body = plate()
        val made = Blends.filletMade(body, listOf(body.hollowRim()), RADIUS, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        val names = body.faces.map { it.name }.toSet()
        assertEquals(1, made.faces.count { it.name !in names }, "the fillet's one face: ${made.faces.map { it.name }}")
        assertTrue(made.faces.map { it.name }.containsAll(names), "every face of the plate under its own name")
        assertNear(taken(), MassProperties.of(body).volume - MassProperties.of(made).volume, relative = 1e-3, what = "taken:")
    }

    @Test
    fun aCutterAllBehindTheGrownWallIsRefused() {
        val body = plate()
        val grown = assertNotNull(GrownBack.of(body, body.hollowRim(), Tolerance.DEFAULT))
        val behind = box(RADIUS, RADIUS, RADIUS, Vec3(-FLAT / 2, -FLAT / 2, -RADIUS), "behind")
        assertTrue(outcomeOf { grown.ended(behind, Tolerance.DEFAULT) } is Outcome.Failed)
    }

    /** What the ball leaves out past y = 0 run on, level by level: at each depth its round is its centre's path set out by its width there. */
    private fun taken(): Double = (0 until STEPS).sumOf { i ->
        val (low, high) = listOf(i, i + 1).map { RADIUS * it * it / (STEPS * STEPS) }
        val depth = (low + high) / 2
        val width = sqrt(RADIUS * RADIUS - (RADIUS - depth) * (RADIUS - depth))
        (high - low) * (0 until STEPS).sumOf { j -> strip(RUN * j / STEPS, RUN * (j + 1) / STEPS, depth, width) }
    }

    /** What is taken at [depth] between the round's points beside [from] and [to] along the hollow side. */
    private fun strip(from: Double, to: Double, depth: Double, width: Double): Double {
        val x = (from + to) / 2
        if (depth > RADIUS * (1 - 1 / steep(x))) return 0.0
        val at = along(x, width)
        val round = BEND * x * x + RADIUS - 2 * RADIUS / steep(x) + width / level(x) - depth
        val taken = BEND * at * at - max(0.0, round)
        return if (at > RUN) 0.0 else taken * (along(to, width) - along(from, width))
    }

    private fun along(x: Double, width: Double): Double = x + 2 * BEND * x * (RADIUS / steep(x) - width / level(x))

    private fun level(x: Double): Double = sqrt(1 + 4 * BEND * BEND * x * x)

    private fun steep(x: Double): Double = sqrt(2 + 4 * BEND * BEND * x * x)

    private companion object {
        const val RADIUS = 0.5
        const val BEND = 0.1
        const val RUN = 3.0
        const val FLAT = 4.0
        const val DEEP = 5.0
        const val HIGH = 3.0
        const val STEPS = 2000
    }
}
