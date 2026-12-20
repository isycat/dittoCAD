package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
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
 * A sector of a thick ring about x with a wider sector stacked on its end as a shoulder, the edge between the ring's
 * curved outer wall and one of its flat sides rounded, and the edges where the shoulder's face meets the ring rounded
 * smaller: a closed chain of small fillets, one of them running over the end of the big round (a corner of the reference
 * RC buggy file). The wall moved, the big round beside it comes off, and the small fillets laid over it, which round an
 * edge of it, come off first and go back after it. (The small fillet over the big round alone is left out: where it
 * runs into the wall and the side its end is taken by the last digits of the body, docs/kernel.md, Fillets.)
 */
class RoundOverARoundMoveTest {
    @Test
    fun theWallMovedTakesTheFilletsOverTheRoundOffFirst() {
        val body = shouldered(WALL)
        val wall = body.faces.single { (it.surface as? Cylinder)?.radius?.let { radius -> abs(radius - WALL) < 1e-9 } == true }.name
        listOf(0.2, -0.2).forEach { distance ->
            val moved = Shells.moveFace(body, wall, distance).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the wall moved $distance: the check")
            assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "the wall moved $distance: its faces")
            val afresh = shouldered(WALL + distance).properties.volume
            assertNear(afresh, moved.properties.volume, 1e-9, "the wall moved $distance, beside one made so:")
        }
    }

    /**
     * The ring's sector, its outer wall at [wall], the shoulder on its end, the wall's edge with the side at [TO] rounded
     * [BIG], and the shoulder face's edges with the ring's faces rounded [SMALL].
     */
    private fun shouldered(wall: Double): Body {
        val ring = sector(INNER..wall, 0.0..LONG, FROM..TO, "a")
        val shoulder = sector(INNER - STEP..WALL + STEP, LONG..LONG + STEP, FROM - WIDER..TO + WIDER, "b")
        val body = Booleans.union(ring, shoulder).orThrow()
        val edge = body.edges.single { edge ->
            edge.curve is Line && ends(edge).all { abs(hypot(it.y, it.z) - wall) < 1e-9 && abs(atan2(it.z, it.y) - TO) < 1e-9 }
        }
        val rounded = Blends.fillet(body, listOf(edge), BIG, "big").orThrow()
        val face = rounded.faces.single { face -> face.surface is Plane && face.name.value == "b.bottom" }
        val beside = face.edges.filter { edge ->
            rounded.faces.any { it !== face && edge in it.edges && !it.name.value.startsWith("b.") }
        }
        return Blends.fillet(rounded, beside, SMALL, "small").orThrow()
    }

    private fun ends(edge: Edge): List<Vec3> = listOf(edge.startVertex.position, edge.endVertex.position)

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
        const val BIG = 2.0
        const val SMALL = 0.5
        const val FROM = -60.0 * PI / 180
        const val TO = -45.0 * PI / 180

        // How much further round the shoulder runs than the ring, each way, in radians.
        const val WIDER = 0.2
    }
}
