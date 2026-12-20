package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A rib, a sector of a thick ring about x with its wall's edge with one side rounded, standing on a shoulder whose flat
 * face turns into a cone exactly at the wall's radius, a web under the rib: the round runs out tangent to the wall where
 * the flat, the cone, the wall and the round meet at one corner (a rib of the reference RC buggy file). Pulled out, the
 * flat face rises over the cone: the corner splits, the cone's crease running down the round's foot, and past the
 * round's far end the crease runs on along the rib's side. Each pull comes out as the body built with the flat face
 * there.
 */
class ShoulderPulledPastARoundsFootTest {
    @Test
    fun theFlatFacePulledOutRunsItsCreaseDownTheRoundsFoot() {
        for (pull in listOf(0.3, 0.5)) {
            val body = ribbed()
            val flat = body.faces.filter { face ->
                (face.surface as? Plane)?.let { abs(it.frame.origin.x - LONG) < 1e-9 } == true
            }.maxBy { face -> face.bounds.max.let { hypot(it.y, it.z) } }
            val moved = Shells.moveFace(body, flat.name, pull).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "pulled $pull: the check")
            assertNear(ribbed(pull).properties.volume, moved.properties.volume, 1e-9, "pulled $pull, beside one built so:")
        }
    }

    /** The rib on the shoulder and web, the shoulder's flat face out past the wall [pull] further towards the rib. */
    private fun ribbed(pull: Double = 0.0): Body {
        val bare = sector(INNER..WALL, 0.0..LONG, FROM..TO, "a")
        val rib = Blends.fillet(bare, listOf(roundEdge(bare)), ROUND, "big").orThrow()
        val shoulder = sector(INNER - STEP..WALL + STEP, LONG..LONG + STEP, FROM - WIDER..TO + WIDER, "b")
        val body = Booleans.union(Booleans.union(rib, shoulder).orThrow(), web(FROM - WIDER..TO + WIDER)).orThrow()
        if (pull == 0.0) return body
        // Pulled, the flat face lies where the cone has fallen by the pull: from there out it is all shoulder.
        val run = (WALL - (INNER - 1.0)) / RISE
        val slab = sector(WALL - pull * run..WALL + STEP, LONG - pull..LONG, FROM - WIDER..TO + WIDER, "s")
        return Booleans.union(body, slab).orThrow()
    }

    /** The line edge between the wall and the side at [TO]. */
    private fun roundEdge(body: Body): Edge = body.edges.single { edge ->
        edge.curve is Line &&
            listOf(edge.startVertex, edge.endVertex).map { it.position }.all {
                abs(hypot(it.y, it.z) - WALL) < 1e-9 && abs(atan2(it.z, it.y) - TO) < 1e-9
            }
    }

    /** Under the shoulder's flat face, through the angles [turn], a cone from the wall's radius down past the rib's inside. */
    private fun web(turn: ClosedFloatingPointRange<Double>): Body {
        val top = Vec2(LONG, WALL)
        val path = ProfileLoop.Path(
            top,
            listOf(Segment.LineTo(Vec2(LONG, INNER - 1.0)), Segment.LineTo(Vec2(LONG - RISE, INNER - 1.0)), Segment.LineTo(top)),
        )
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3(0.0, cos(turn.start), sin(turn.start)))
        return Solids.revolve(Profile(path), frame, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), turn.endInclusive - turn.start, "c").orThrow()
    }

    /** A sector of a ring about x, its radii [radii], over [along] in x, through the angles [turn]. */
    private fun sector(
        radii: ClosedFloatingPointRange<Double>,
        along: ClosedFloatingPointRange<Double>,
        turn: ClosedFloatingPointRange<Double>,
        name: String,
    ): Body {
        val (inner, outer) = radii.start to radii.endInclusive
        val (a0, a1) = turn.start to turn.endInclusive
        val at = { radius: Double, angle: Double -> Vec2(radius * cos(angle), radius * sin(angle)) }
        val path = ProfileLoop.Path(
            at(inner, a0),
            listOf(
                Segment.LineTo(at(outer, a0)),
                Segment.ArcTo(at(outer, a1), Vec2(0.0, 0.0), true),
                Segment.LineTo(at(inner, a1)),
                Segment.ArcTo(at(inner, a0), Vec2(0.0, 0.0), false),
            ),
        )
        val frame = Frame(Vec3(along.start, 0.0, 0.0), Vec3.Y, Vec3.Z)
        return Solids.extrude(Profile(path), frame, along.endInclusive - along.start, name).orThrow()
    }

    private companion object {
        const val WALL = 34.5
        const val INNER = 26.5
        const val LONG = 20.0
        const val STEP = 5.0
        const val ROUND = 2.0

        // How far the web rises from the shoulder's face.
        const val RISE = 2.0
        const val FROM = -60.0 * PI / 180
        const val TO = -45.0 * PI / 180

        // How much further round the shoulder runs than the rib, each way, in radians.
        const val WIDER = 0.2
    }
}
