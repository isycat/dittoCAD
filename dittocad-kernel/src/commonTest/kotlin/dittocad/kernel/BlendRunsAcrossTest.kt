package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A pocket's flat floor runs up smoothly into two rounded sides that are not parallel: past the floor's corner the two
 * rounds run into each other in a crease. A wall stands across that crease, so near that the ball of a fillet along its
 * foot, rolling from one round to the other, crosses the tip of the floor and never comes to the crease. The fillet is
 * the two rounds' own and a cylinder between them along the wall and the floor, a face that touches neither edge
 * picked; the crease and the floor's tip lie under it (the reference door-stop STEP fixture: wall 10, floor 55, flat 58 and round 22).
 */
class BlendRunsAcrossTest {
    @Test
    fun aFilletAlongAWallRollsAcrossTheTipOfAFloorItsEdgesDoNotReach() {
        val body = pocket()
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message }, "the part")
        val wall = wall(body)
        val foot = wall.edges.filter { edge -> body.faces.any { it !== wall && edge in it.edges && it.surface is Cylinder } }
        assertEquals(2, foot.size, "the wall's foot on each round")
        val made = Blends.fillet(body, foot, RADIUS, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made).map { it.message }, "the check")
        val fillets = made.faces.filter { it.name.value.startsWith("f[") }
        assertEquals(3, fillets.size, "the two rounds' fillets and the one across the floor between them")
        assertEquals(body.faces.size + 3, made.faces.size, "its faces")
        assertTrue(made.properties.volume > body.properties.volume, "a fillet in an inside corner adds")
        val across = fillets.single { it.surface is Cylinder }
        val beside = made.faces.filter { it !in fillets && it.edges.any { edge -> fillets.any { edge in it.edges } } }
        assertEquals(6, beside.size, "the wall, the floor, the two rounds and the top of each, which its fillet ends on")
        val tops = beside.filter { face ->
            face.surface is Plane && face.edges.all { it.midpoint.z > 1.0 } && abs(face.normalAt(face.edges.first().midpoint).z) > 0.5
        }
        assertEquals(2, tops.size, "the tops the fillets end on")
        // Each fillet leaves every face beside it smoothly, and the ball that lies on it lies its radius off the wall.
        for (fillet in fillets) {
            for (edge in fillet.edges) {
                val at = edge.midpoint
                made.faces.filter { it !== fillet && edge in it.edges && it !in tops }.forEach { other ->
                    assertTrue((other.normalAt(at) - fillet.normalAt(at)).length < 1e-6, "${fillet.name} leaves ${other.name} smoothly")
                }
                val centre = at + fillet.normalAt(at) * RADIUS
                assertNear(RADIUS, abs((centre dot ACROSS) - AWAY), 1e-9, "the ball on ${fillet.name} from the wall:")
            }
        }
        val floor = beside.single { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.z) < 1e-9 } }
        val lies = across.edges.any { it in floor.edges } && across.edges.any { it in wall(made).edges }
        assertTrue(lies, "the fillet between lies along the floor and the wall")
        val rounds = beside.filter { it.surface is Cylinder }
        assertTrue(made.edges.none { edge -> rounds.all { edge in it.edges } }, "the crease between the rounds lies under the fillet")
    }

    /**
     * The first round turned a little where it leaves the floor, as a file's two faces meant to run on smoothly meet at a
     * crease where the system that wrote them fitted them: the ball cannot roll across onto the floor's tip, and the
     * fillet is refused for that crease, not for whatever else was tried after.
     */
    @Test
    fun aFilletIsRefusedForACreaseWhereARoundMeetsTheFloorItWouldRollAcross() {
        val body = pocket(crease = CREASE)
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message }, "the part")
        val wall = wall(body)
        val foot = wall.edges.filter { edge -> body.faces.any { it !== wall && edge in it.edges && it.surface is Cylinder } }
        assertEquals(2, foot.size, "the wall's foot on each round")
        val refused = Blends.fillet(body, foot, RADIUS, "f")
        assertTrue(refused is Outcome.Failed, "refused")
        val floor = body.faces.filter { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.z) < 1e-9 } }.map { it.name }
        assertTrue("crease" in refused.failure.message, "said for the crease: ${refused.failure.message}")
        assertTrue(refused.failure.faces.any { it in floor }, "naming the floor $floor: ${refused.failure.faces}")
    }

    private fun wall(body: Body) = body.faces.single { face ->
        face.surface is Plane && face.edges.all { abs((it.midpoint dot ACROSS) - AWAY) < 1e-9 }
    }

    /** The two rounded sides, each a profile swept along the line its round leaves the floor on, and the wall across their crease. */
    private fun pocket(crease: Double = 0.0): Body {
        val centre = Vec2(-FIRST * sin(crease), FIRST * cos(crease))
        val first = Profile(
            ProfileLoop.Path(
                Vec2(FAR, -DEEP),
                listOf(
                    Segment.LineTo(Vec2(FAR, 0.0)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                    Segment.ArcTo(centre - Vec2(FIRST, 0.0), centre, false),
                    Segment.LineTo(Vec2(-FAR, centre.y)),
                    Segment.LineTo(Vec2(-FAR, -DEEP)),
                    Segment.LineTo(Vec2(FAR, -DEEP)),
                ),
            ),
        )
        val second = Profile(
            ProfileLoop.Path(
                Vec2(-FAR, -DEEP),
                listOf(
                    Segment.LineTo(Vec2(FAR, -DEEP)),
                    Segment.LineTo(Vec2(FAR, SECOND)),
                    Segment.LineTo(Vec2(SECOND, SECOND)),
                    Segment.ArcTo(Vec2(0.0, 0.0), Vec2(0.0, SECOND), false),
                    Segment.LineTo(Vec2(-FAR, 0.0)),
                    Segment.LineTo(Vec2(-FAR, -DEEP)),
                ),
            ),
        )
        val up = Vec3(0.0, 0.0, 1.0)
        val along = Vec3(cos(TURN), sin(TURN), 0.0)
        val one = Solids.extrude(first, Frame(Vec3(-FAR, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), up), 2 * FAR, "a").orThrow()
        val other = Solids.extrude(second, Frame(along * -FAR, Vec3(-sin(TURN), cos(TURN), 0.0), up), 2 * FAR, "b").orThrow()
        val side = Vec3(-ACROSS.y, ACROSS.x, 0.0)
        val corners = listOf(ACROSS * AWAY + side * FAR, ACROSS * (AWAY + THICK) + side * FAR, ACROSS * (AWAY + THICK) - side * FAR)
        val outline = corners.map { Segment.LineTo(Vec2(it.x, it.y) - START) } + Segment.LineTo(Vec2(0.0, 0.0))
        val base = Frame(Vec3(START.x, START.y, -DEEP), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))
        val block = Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, 0.0), outline)), base, DEEP + HIGH, "w").orThrow()
        return Booleans.union(Booleans.union(one, other).orThrow(), block).orThrow()
    }

    private companion object {
        const val FIRST = 12.0
        const val SECOND = 6.0
        const val RADIUS = 2.0
        const val FAR = 30.0
        const val DEEP = 5.0
        const val HIGH = 20.0
        const val THICK = 8.0
        const val TURN = 1.0471975511965976

        // A turn where a round meets the floor, as a file's crease: a fifth of a degree.
        const val CREASE = 3.5e-3

        // The wall stands across the crease, a little less than the fillet's radius from the floor's tip.
        const val AWAY = 1.5
        val ACROSS = Vec3(cos(TURN / 2 + PI), sin(TURN / 2 + PI), 0.0)
        val START = Vec2(ACROSS.x * AWAY + ACROSS.y * FAR, ACROSS.y * AWAY - ACROSS.x * FAR)
    }
}
