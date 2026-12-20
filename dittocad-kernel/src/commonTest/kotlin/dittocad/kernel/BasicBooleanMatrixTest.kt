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
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The basic Booleans (regression case 471): union, subtraction and intersection of boxes, cylinders, balls and cones that
 * share faces, edges or points, touch along a line or at a point, lie one inside the other, or are the same solid.
 * Each case gives how much the two hold in common, in closed form, or where there is none, the intersection's volume
 * stands for it and the union and the subtraction must agree with it; every result must be a sound solid of the volume
 * that follows, and none may be refused. Cases of curved solids are also run turned off every axis, so no surface lies
 * square to the world's axes.
 */
class BasicBooleanMatrixTest {
    private class Case(val name: String, val a: Body, val b: Body, val common: Double?) {
        fun turned() = Case("$name, turned", a.transformed(TURN), b.transformed(TURN), common)
    }

    private fun volume(body: Body) = if (body.isEmpty) 0.0 else checkedProperties(body).volume

    /** What is wrong with each Boolean of [case], or nothing. */
    private fun wrong(case: Case): List<String> {
        val a = volume(case.a)
        val b = volume(case.b)
        val made = listOf(
            Booleans.union(case.a, case.b),
            Booleans.subtract(case.a, case.b),
            Booleans.intersect(case.a, case.b),
        )
        val common = case.common ?: (made.last() as? Outcome.Done)?.value?.let { runCatching { volume(it) }.getOrNull() } ?: 0.0
        val expected = listOf(
            "union" to a + b - common,
            "subtraction" to a - common,
            "intersection" to common,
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

    private fun holdsTurnedToo(cases: List<Case>) = holds(cases + cases.map(Case::turned))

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

    /**
     * A whole torus, one face with no edges, that a Boolean does not cut is kept or dropped whole. Its two tiles lie
     * between the same two seam circles on one surface, and were once taken for the two sides of a sliver and dropped
     * from every result, the torus with them.
     */
    @Test
    fun tori() = holdsTurnedToo(
        listOf(
            Case("a box in a torus's hole", torus(Vec3.ZERO), box(2.0, 2.0, 2.0, Vec3(-1.0, -1.0, -1.0), "b"), 0.0),
            Case("a torus lying on a box", torus(Vec3.ZERO), box(20.0, 20.0, 3.0, Vec3(-10.0, -10.0, -TR_MINOR - 3.0), "b"), 0.0),
            Case("a cylinder in a torus's hole, touching it", torus(Vec3.ZERO), round(TR_MAJOR - TR_MINOR, Vec3(0.0, 0.0, -H)), 0.0),
            Case("the same torus", torus(Vec3.ZERO), torus(Vec3.ZERO), TORUS),
            Case("tori stacked, touching", torus(Vec3.ZERO), torus(Vec3(0.0, 0.0, 2 * TR_MINOR)), 0.0),
            Case("tori linked", torus(Vec3.ZERO), torusIn(Frame(Vec3(TR_MAJOR, 0.0, 0.0), Vec3.X, Vec3.Y)), null),
            Case("a torus halved by a box", torus(Vec3.ZERO), box(20.0, 20.0, S, Vec3(-S, -S, 0.0), "b"), TORUS / 2),
        ),
    )

    /**
     * A ball and a torus or a cone about an axis through its centre meet in circles round that axis, in closed form;
     * where they touch along a circle, or a cone's apex lies on the ball, no traced curve is found.
     */
    @Test
    fun ballsAboutAnAxisThroughTheirCentre() = holdsTurnedToo(
        listOf(
            Case("a ball in a torus's hole, touching all round", torus(Vec3.ZERO), ballOf(TR_MAJOR - TR_MINOR, Vec3.ZERO), 0.0),
            Case("a ball through a torus's tube", torus(Vec3.ZERO), ballOf(TR_MAJOR, Vec3.ZERO), null),
            Case("a cone in a ball, its apex on the ball", ball(Vec3.ZERO), cone(Vec3(0.0, 0.0, -R)), 60 * PI),
            Case("a cone's apex on a ball", ball(Vec3.ZERO), coneDown(Vec3(0.0, 0.0, R + S)), 0.0),
        ),
    )

    /**
     * A hole whose wall passes through a ball's centre meets the ball in a figure eight that crosses itself where the
     * wall touches the ball. The window it cuts has volume `2R³(3π − 4)/9`.
     */
    @Test
    fun aHoleThroughABallsCentre() = holdsTurnedToo(
        listOf(
            Case(
                "a hole of half the ball's radius through its centre",
                ball(Vec3.ZERO),
                round(
                    R / 2,
                    Vec3(R / 2, 0.0, -S / 2 - 1.0),
                    S + 2.0,
                ),
                2 * R * R * R * (3 * PI - 4) / 9,
            ),
        ),
    )

    /** Two cones about different axes with one apex meet in lines through it, or only at it. */
    @Test
    fun conesTipToTip() = holdsTurnedToo(
        listOf(
            Case("cones square to each other", cone(Vec3.ZERO), coneAbout(Vec3(1.0, 0.0, 0.0)), 0.0),
            Case("cones an eighth of a turn apart", cone(Vec3.ZERO), coneAbout(Vec3(1.0, 0.0, 1.0)), null),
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

    /** A cylinder of [radius] and [height] standing upright on [base]. */
    private fun round(radius: Double, base: Vec3, height: Double = S) = cylinder(radius, height, Frame(base, Vec3.X, Vec3.Y), "c")

    /** A ball of radius [R] about [centre]. */
    private fun ball(centre: Vec3) = ballOf(R, centre)

    /** A ball of [radius] about [centre]. */
    private fun ballOf(radius: Double, centre: Vec3): Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, -radius),
                listOf(Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -radius))),
            ),
        ),
        Frame(centre, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        "s",
    ).orThrow()

    /** A torus about the upright axis through [centre]. */
    private fun torus(centre: Vec3) = torusIn(Frame(centre, Vec3.X, Vec3.Z))

    /** A torus drawn in [frame]'s xy plane, about its y axis. */
    private fun torusIn(frame: Frame): Body =
        Solids.revolve(Profile.circle(TR_MINOR, Vec2(TR_MAJOR, 0.0)), frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, "t").orThrow()

    /** A cone pointing down, its base on [base]. */
    private fun coneDown(base: Vec3): Body =
        Solids.revolve(coneProfile(), Frame(base, Vec3.X, -Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, "k").orThrow()

    /** A cone with its apex on the upright cone's, its axis running from there back along [toward]. */
    private fun coneAbout(toward: Vec3): Body {
        val axis = toward.normalized()
        return Solids.revolve(
            coneProfile(),
            Frame(Vec3(0.0, 0.0, S) - axis * S, axis.anyPerpendicular(), axis),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            "k",
        )
            .orThrow()
    }

    /** A cone of base radius [R] and height [S] standing upright on [base]. */
    private fun cone(base: Vec3): Body =
        Solids.revolve(coneProfile(), Frame(base, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, "k").orThrow()

    /** A cone's half section: base radius [R], height [S], its axis the y axis. */
    private fun coneProfile() = Profile(
        ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(Segment.LineTo(Vec2(R, 0.0)), Segment.LineTo(Vec2(0.0, S)), Segment.LineTo(Vec2(0.0, 0.0))),
        ),
    )

    private companion object {
        /** The side of the cube, the height of cylinders and cones, and half of it. */
        const val S = 10.0
        const val H = 5.0

        /** The radius of balls, cylinders and cones' bases. */
        const val R = 5.0

        val BALL = 4.0 / 3 * PI * R * R * R
        val CONE = PI * R * R * S / 3

        /** The radius of the torus's middle circle and of its tube. */
        const val TR_MAJOR = 6.0
        const val TR_MINOR = 2.0
        val TORUS = 2 * PI * PI * TR_MAJOR * TR_MINOR * TR_MINOR

        /** A turn off every axis that curved cases are also run in. */
        val TURN = Transform.rotation(Vec3(1.0, 2.0, 3.0).normalized(), 0.7, Vec3(1.0, -2.0, 3.0))

        const val CLOSE = 1e-7
    }
}
