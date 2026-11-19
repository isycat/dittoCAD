package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The basic Booleans (owner report 471): union, subtraction and intersection of boxes, cylinders, balls and cones that
 * share faces, edges or points, touch along a line or at a point, lie one inside the other, or are the same solid.
 * Each case gives how much the two hold in common, in closed form; every result must be a sound solid of the volume
 * that follows from it, and none may be refused.
 */
class BasicBooleanMatrixTest {
    private class Case(val name: String, val a: Body, val b: Body, val common: Double)

    private fun volume(body: Body) = if (body.isEmpty) 0.0 else checkedProperties(body).volume

    /** What is wrong with each Boolean of [case], or nothing. */
    private fun wrong(case: Case): List<String> {
        val a = volume(case.a)
        val b = volume(case.b)
        val expected = listOf(
            "union" to a + b - case.common,
            "subtraction" to a - case.common,
            "intersection" to case.common,
        )
        val made = listOf(
            Booleans.union(case.a, case.b),
            Booleans.subtract(case.a, case.b),
            Booleans.intersect(case.a, case.b),
        )
        return expected.zip(made).mapNotNull { (want, outcome) ->
            val (kind, volume) = want
            when (outcome) {
                is Outcome.Failed -> "${case.name} $kind refused: ${outcome.failure.message}"
                is Outcome.Done -> runCatching { volume(outcome.value) }.fold(
                    { got -> "${case.name} $kind has volume $got, not $volume".takeIf { abs(got - volume) > CLOSE * maxOf(1.0, volume) } },
                    { "${case.name} $kind is not sound: ${it.message}" },
                )
            }
        }
    }

    private fun holds(cases: List<Case>) = assertEquals(emptyList(), cases.flatMap(::wrong))

    @Test
    fun boxes() = holds(
        listOf(
            Case("stacked", cube(), cube(Vec3(0.0, 0.0, S)), 0.0),
            Case("stacked off square", cube(), cube(Vec3(H, H, S)), 0.0),
            Case("on an edge", cube(), cube(Vec3(S, S, 0.0)), 0.0),
            Case("on a corner", cube(), cube(Vec3(S, S, S)), 0.0),
            Case("half over, faces flush", cube(), cube(Vec3(H, 0.0, 0.0)), S * S * H),
            Case("inside on its floor", cube(), box(4.0, 4.0, 4.0, Vec3(2.0, 2.0, 0.0), "b"), 64.0),
            Case("inside clear", cube(), box(4.0, 4.0, 4.0, Vec3(2.0, 2.0, 2.0), "b"), 64.0),
            Case("the same", cube(), cube(), S * S * S),
            Case("within a taller one", cube(), box(S, S, 2 * S, Vec3.ZERO, "b"), S * S * S),
        ),
    )

    @Test
    fun cylinders() = holds(
        listOf(
            Case("standing on a box", cube(), round(R, Vec3(H, H, S)), 0.0),
            Case("touching a box's side", cube(), round(R, Vec3(S + R, H, 0.0)), 0.0),
            Case("through a box, ends flush", cube(), round(3.0, Vec3(H, H, 0.0)), PI * 9.0 * S),
            Case("touching a box's sides within", cube(), round(R, Vec3(H, H, 0.0)), PI * R * R * S),
            Case("half in a box, axis on its side", cube(), round(3.0, Vec3(S, H, 0.0)), PI * 9.0 * S / 2),
            Case("the same", round(R, Vec3.ZERO), round(R, Vec3.ZERO), PI * R * R * S),
            Case("side by side", round(R, Vec3.ZERO), round(R, Vec3(2 * R, 0.0, 0.0)), 0.0),
            Case("touching within", round(R, Vec3.ZERO), round(2.0, Vec3(3.0, 0.0, 0.0)), PI * 4.0 * S),
            Case("stacked", round(R, Vec3.ZERO), round(R, Vec3(0.0, 0.0, S)), 0.0),
        ),
    )

    @Test
    fun balls() = holds(
        listOf(
            Case("the same", ball(Vec3.ZERO), ball(Vec3.ZERO), BALL),
            Case("touching a box", ball(Vec3.ZERO), box(S, S, S, Vec3(R, -R, -R), "b"), 0.0),
            Case("halved by a box it touches", ball(Vec3.ZERO), box(R, S, S, Vec3(0.0, -R, -R), "b"), BALL / 2),
            Case("in a box it touches", ball(Vec3.ZERO), box(S, S, S, Vec3(-R, -R, -R), "b"), BALL),
            Case("touching a ball", ball(Vec3.ZERO), ball(Vec3(2 * R, 0.0, 0.0)), 0.0),
            Case("in a cylinder it touches", ball(Vec3.ZERO), round(R, Vec3(0.0, 0.0, -R)), BALL),
        ),
    )

    @Test
    fun cones() = holds(
        listOf(
            Case("standing on a box", cube(), cone(Vec3(H, H, S)), 0.0),
            Case("the same", cone(Vec3.ZERO), cone(Vec3.ZERO), CONE),
            Case("in a cylinder on its base", round(R, Vec3.ZERO), cone(Vec3.ZERO), CONE),
            Case("its point on a box", cone(Vec3.ZERO), box(S, S, S, Vec3(-H, -H, S), "b"), 0.0),
            Case("halved by a box", cone(Vec3.ZERO), box(S, 2 * S, 2 * S, Vec3(0.0, -S, -H), "b"), CONE / 2),
        ),
    )

    @Test
    fun crossings() = holds(
        listOf(
            Case("cylinders of one radius crossing square", lying(Vec3.X), lying(Vec3.Y), 16 * R * R * R / 3),
            Case("cylinders touching square", lying(Vec3.X, Vec3(0.0, 0.0, 2 * R)), lying(Vec3.Y), 0.0),
            Case("a cylinder across a cube touching top and bottom", cube(), lying(Vec3.X, Vec3(H, H, H)), PI * R * R * S),
            Case("a ball about a cube's corner", cube(), ball(Vec3.ZERO), BALL / 8),
            Case("a ball about a cube's edge", cube(), ball(Vec3(H, 0.0, 0.0)), BALL / 4),
            Case("a ball about a face's middle", cube(), ball(Vec3(H, H, 0.0)), BALL / 2),
            Case("a cube turned an eighth about its axis", cube(), turned(), S * S * S * 2 * (sqrt(2.0) - 1)),
        ),
    )

    /** Sizes a sum of typed values reaches a last digit off from where the same size typed whole lands. */
    @Test
    fun facesALastDigitApart() = holds(
        listOf(
            Case("stacked", box(1.0, 1.0, 0.1 + 0.2, Vec3.ZERO, "a"), box(1.0, 1.0, 1.0, Vec3(0.0, 0.0, 0.3), "b"), 0.0),
            Case("flush", box(0.3, 1.0, 1.0, Vec3.ZERO, "a"), box(0.1 + 0.2, 1.0, 1.0, Vec3.ZERO, "b"), 0.3),
            Case("half over", box(0.7, 0.7, 0.7, Vec3.ZERO, "a"), box(0.7, 0.7, 0.7, Vec3(0.1 + 0.2, 0.0, 0.0), "b"), 0.4 * 0.49),
            Case(
                "a cylinder touching a side",
                box(1.0, 1.0, 1.0, Vec3.ZERO, "a"),
                cylinder(0.1 + 0.2, 1.0, Frame(Vec3(1.3, 0.5, 0.0), Vec3.X, Vec3.Y), "c"),
                0.0,
            ),
        ),
    )

    /** A hole cut and filled again leaves the cube as it was, and the plug taken from it leaves nothing. */
    @Test
    fun aHoleFilledAgainLeavesTheCube() {
        val plug = round(3.0, Vec3(H, H, 0.0))
        val holed = made(Booleans.subtract(cube(), plug))
        assertEquals(S * S * S, volume(made(Booleans.union(holed, plug))), CLOSE * S * S * S)
        assertEquals(0.0, volume(made(Booleans.intersect(holed, plug))), CLOSE * S * S * S)
    }

    private fun made(outcome: Outcome<Body>): Body = when (outcome) {
        is Outcome.Done -> outcome.value
        is Outcome.Failed -> error("refused: ${outcome.failure.message}")
    }

    private fun cube(at: Vec3 = Vec3.ZERO) = box(S, S, S, at, "a")

    /** A cylinder of radius [R] lying along [along], three cubes long, its middle at [middle]. */
    private fun lying(along: Vec3, middle: Vec3 = Vec3.ZERO): Body {
        val across = if (along == Vec3.X) Vec3.Y else Vec3.Z
        return cylinder(R, 3 * S, Frame(middle - along * (1.5 * S), across, along cross across), "l")
    }

    /** The cube turned an eighth of a turn about its upright axis. */
    private fun turned(): Body {
        val x = Vec3(1.0, 1.0, 0.0).normalized()
        val y = Vec3(-1.0, 1.0, 0.0).normalized()
        val centre = Vec3(H, H, 0.0)
        return Solids.box(Vec3(S, S, S), "t", Frame(centre - x * H - y * H, x, y)).orThrow()
    }

    /** A cylinder of [radius] and height [S] standing upright on [base]. */
    private fun round(radius: Double, base: Vec3) = cylinder(radius, S, Frame(base, Vec3.X, Vec3.Y), "c")

    /** A ball of radius [R] about [centre]. */
    private fun ball(centre: Vec3): Body = Solids.revolve(
        Profile(ProfileLoop.Path(Vec2(0.0, -R), listOf(Segment.ArcTo(Vec2(0.0, R), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -R))))),
        Frame(centre, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        "s",
    ).orThrow()

    /** A cone of base radius [R] and height [S] standing upright on [base]. */
    private fun cone(base: Vec3): Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(Segment.LineTo(Vec2(R, 0.0)), Segment.LineTo(Vec2(0.0, S)), Segment.LineTo(Vec2(0.0, 0.0))),
            ),
        ),
        Frame(base, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        "k",
    ).orThrow()

    private companion object {
        /** The side of the cube, the height of cylinders and cones, and half of it. */
        const val S = 10.0
        const val H = 5.0

        /** The radius of balls, cylinders and cones' bases. */
        const val R = 5.0

        val BALL = 4.0 / 3 * PI * R * R * R
        val CONE = PI * R * R * S / 3

        const val CLOSE = 1e-7
    }
}
