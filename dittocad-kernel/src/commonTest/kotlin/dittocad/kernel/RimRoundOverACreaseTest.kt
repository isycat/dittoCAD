package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val BOSS = 15.0
private const val HEIGHT = 20.0
private const val DRAFT = PI / 180
private const val CHORD = 5.0
private const val NOTCH = -5.0

/**
 * A drafted boss whose top is cut a degree lower past a chord, and notched away down its side (Wabeco Boitier's Fillet
 * 5 resized): the round on the flat top's rim runs on past the crease, over the cut facet, for as long as the boss goes
 * on under it, and stops at the notch, as where the whole rim was rounded first and then cut. The facet is turned a
 * degree from the top, so the round's contact on the wall never crosses it: nothing there cuts the round off.
 */
class RimRoundOverACreaseTest {
    /** The boss: radius 15 at its top, z = 0, a degree of draft wider down to z = -20. */
    private fun boss(): Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, -HEIGHT),
                listOf(
                    Vec2(BOSS + HEIGHT * tan(DRAFT), -HEIGHT),
                    Vec2(BOSS, 0.0),
                    Vec2(0.0, 0.0),
                    Vec2(0.0, -HEIGHT),
                ).map(Segment::LineTo),
            ),
        ),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "boss",
    ).orThrow()

    /** [body] with its top cut a degree lower past x = 5 and the boss notched away past y = -5, down to z = -8. */
    private fun cut(body: Body): Body {
        val facet = Solids.extrude(
            Profile.polygon(listOf(Vec2(CHORD, 0.0), Vec2(20.0, -(20.0 - CHORD) * tan(DRAFT)), Vec2(20.0, 5.0), Vec2(CHORD, 5.0))),
            Frame(Vec3(0.0, 20.0, 0.0), Vec3.X, Vec3.Z),
            20.0 - NOTCH,
            "facet",
        ).orThrow()
        val notch = box(40.0, 20.0, 13.0, Vec3(-20.0, NOTCH - 20.0, -8.0), "notch")
        return Booleans.subtract(Booleans.subtract(body, facet).orThrow(), notch).orThrow()
    }

    private fun pointsOf(edge: Edge): List<Vec3> = listOf(edge.startVertex.position, edge.endVertex.position, edge.midpoint)

    @Test
    fun theRimsRoundRunsOnOverTheFacetToTheNotch() {
        val step = cut(boss())
        val rim = step.edges.single { edge ->
            edge.curve is Circle && abs(edge.midpoint.z) < 1e-9 && edge.midpoint.x < CHORD
        }
        listOf(0.5, 1.0).forEach { radius ->
            val filleted = Blends.fillet(step, listOf(rim), radius, "round").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid at $radius")
            val round = filleted.faces.filter { it.name.value.startsWith("round") }
            val points = round.flatMap { face -> face.edges.flatMap(::pointsOf) }
            assertTrue(points.any { it.x > BOSS - 1.0 && it.y < 0.0 }, "the round runs on over the facet: $points")
            assertTrue(points.all { it.y >= NOTCH - 1e-7 }, "the round stops at the notch: $points")
            // As if the whole rim had been rounded first, and then the facet and the notch cut.
            val whole = boss().let { b -> b to b.edges.filter { it.isClosed && abs(it.midpoint.z) < 1e-9 } }
            val first = Blends.fillet(whole.first, whole.second, radius, "round").orThrow()
            assertNear(cut(first).properties.volume, filleted.properties.volume, relative = 1e-9, what = "volume at $radius:")
        }
    }
}
