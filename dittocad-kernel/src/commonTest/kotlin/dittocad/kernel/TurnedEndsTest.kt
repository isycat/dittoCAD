package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TurnedEnds
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TurnedEndsTest {
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val r = 2.0
    private val target = 1.0
    private val shoulder = 1.5
    private val height = 4.0
    private val round = 0.25
    private val start = Vec2(0.0, 0.0)
    private val base = listOf(
        Segment.LineTo(Vec2(shoulder, 0.0)),
        Segment.LineTo(Vec2(shoulder, height)),
        Segment.LineTo(Vec2(r, height)),
    )
    private val close = listOf(Segment.LineTo(Vec2(0.0, height * 2)), Segment.LineTo(start))

    private fun solid(top: List<Segment>): Body {
        val loop = ProfileLoop.Path(start, base + top + close)
        return Solids.revolve(Profile(loop), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "shaft").orThrow()
    }

    private val bevelled = solid(
        listOf(Segment.LineTo(Vec2(r, height * 2 - round)), Segment.LineTo(Vec2(r - round, height * 2))),
    )

    private fun stockFace(stock: Body) = stock.faces.single { (it.surface as? Cylinder)?.radius == r }

    /** The end's bevel rides along at its width, as the end's round does (owner, 2026-12-03). */
    @Test
    fun aShaftShrinksPastTheShoulderAndTheBevel() {
        val made = Shells.moveFace(bevelled, stockFace(bevelled).name, target - r).orThrow()
        assertEquals(1, made.faces.count { it.surface is Cone })
        val tip = target - round
        val bevel = round * (target * target + target * tip + tip * tip) / 3
        assertNear(PI * (shoulder * shoulder * height + target * target * (height - round) + bevel), checkedProperties(made).volume)
    }

    @Test
    fun aShoulderTurnsOverWhileTheEndKeepsItsRound() {
        val centre = Vec2(r - round, height * 2 - round)
        val stock = solid(
            listOf(
                Segment.LineTo(Vec2(r, centre.y)),
                Segment.ArcTo(Vec2(centre.x, height * 2), centre, true),
            ),
        )
        val made = Shells.moveFace(stock, stockFace(stock).name, target - r).orThrow()
        val arc = made.faces.single { it.surface is Torus }.surface as Torus
        assertNear(round, arc.minor)
        assertNear(target - round, arc.major)
        val full = shoulder * shoulder * height + target * target * (height - round)
        val end = arc.major * arc.major * round + arc.major * PI * round * round / 2 + 2 * round * round * round / 3
        assertNear(PI * (full + end), checkedProperties(made).volume)
    }

    @Test
    fun onlyTheEndSupportsAreVisited() {
        fun cost(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (height * it), "far$it").faces }
            val body = Body(bevelled.faces + far)
            var seen = 0
            val change = TurnedEnds(body, stockFace(bevelled), Tolerance.DEFAULT) { body.facesOn(it).also { seen++ } }
            val made = assertNotNull(change.moved(target - r))
            assertSame(far.last(), made.faceCalled(far.last().name))
            return seen
        }
        assertEquals(4, cost(10))
        assertEquals(4, cost(1000))
    }

    @Test
    fun aCollarThatMeetsItsBoreLeavesTheLanding() {
        val bore = 1.0
        val flange = 3.0
        val first = Vec2(bore, 0.0)
        val sides = listOf(
            Segment.LineTo(Vec2(flange, 0.0)),
            Segment.LineTo(Vec2(flange, height)),
            Segment.LineTo(Vec2(r, height)),
            Segment.LineTo(Vec2(r, height * 2 - round)),
            Segment.LineTo(Vec2(r - round, height * 2)),
            Segment.LineTo(Vec2(bore + round, height * 2)),
            Segment.LineTo(Vec2(bore, height * 2 - round)),
            Segment.LineTo(first),
        )
        val profile = Profile(ProfileLoop.Path(first, sides))
        val stock = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "hollow").orThrow()
        val made = Shells.moveFace(stock, stockFace(stock).name, bore - r).orThrow()
        assertEquals(4, made.faces.size)
        assertNear(PI * (flange * flange - bore * bore) * height, checkedProperties(made).volume)
    }
}
