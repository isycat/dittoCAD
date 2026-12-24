package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.LoneFillet
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An arm runs into a round hub, the corner between them filleted upright and the rim over both rounded. Without the
 * rim's face over the corner, the rim's faces along the arm and the hub meet in an edge that never comes to the upright
 * fillet, which touches the walls they round: that fillet goes too, and the walls meet sharp down to the floor.
 */
class FilletBetweenTangentWallsOffTest {
    private val plate: Body = Solids.extrude(
        Profile(
            ProfileLoop.Path(
                Vec2(-HUB, 0.0),
                listOf(
                    Segment.LineTo(Vec2(REACH, 0.0)),
                    Segment.LineTo(Vec2(REACH, WIDTH)),
                    Segment.LineTo(cornerAt(0.0)),
                    Segment.ArcTo(Vec2(-HUB, 0.0), Vec2(0.0, 0.0), counterclockwise = true),
                ),
            ),
        ),
        Frame.WORLD,
        HEIGHT,
        "p",
    ).orThrow()

    /** Where the walls, drawn in by [inset], meet. */
    private fun cornerAt(inset: Double) = Vec2(sqrt((HUB - inset) * (HUB - inset) - (WIDTH - inset) * (WIDTH - inset)), WIDTH - inset)

    private fun Edge.along(z: Double) = abs(startVertex.position.z - z) < NEAR && abs(endVertex.position.z - z) < NEAR

    @Test
    fun theRimMeetsItselfInAnEdgeAndTheWallsBelowItToo() {
        val corner = plate.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { Vec2(it.position.x, it.position.y).distanceTo(cornerAt(0.0)) < NEAR }
        }
        val upright = Blends.fillet(plate, listOf(corner), CORNER, "c").orThrow()
        val fillet = upright.faces.map(Face::name) - plate.faces.map(Face::name).toSet()
        val rim = upright.edges.filter { it.along(HEIGHT) && it.midpoint.y > NEAR && it.midpoint.x < REACH - NEAR }
        val rounded = Blends.fillet(upright, rim, RIM, "r").orThrow()
        val over = rounded.faces.single { face -> (face.surface as? Torus)?.let { abs(it.major - CORNER - RIM) < NEAR } == true }
        val lone = Rounds.withSwept(rounded, Tolerance.DEFAULT).single { it.face in fillet }
        // Read as the upright fillet running on between the rim's two faces, as a patch where fillets meet is.
        val rails = over.edges.filter { abs(it.startVertex.position.z - it.endVertex.position.z) > NEAR }.toSet()
        val rounds = mapOf(over.name to Round(over.name, lone.sides, lone.arc, rails, lone.chain), lone.face to lone)
        val made = checkNotNull(LoneFillet(rounded, rounds, Tolerance.DEFAULT).removed(over)) { "the fillet stays" }
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(rounded), Tolerance.DEFAULT))
        assertEquals((rounded.faces.map(Face::name) - over.name - fillet.toSet()).toSet(), made.faces.map(Face::name).toSet())
        assertEquals(filled(), checkedProperties(rounded).volume - checkedProperties(made).volume, WITHIN)
    }

    /** What the two fillets hold: the corner's section up to the rim, and over the rim that of the walls drawn in, by Simpson's rule. */
    private fun filled(): Double {
        val step = PI / 2 / STEPS
        val over = (0..STEPS).sumOf { i ->
            val weight = when {
                i == 0 || i == STEPS -> 1
                i % 2 == 0 -> 2
                else -> 2 * 2
            }
            weight * section(RIM - RIM * cos(i * step)) * RIM * cos(i * step)
        } * step / 3
        return section(0.0) * (HEIGHT - RIM) + over
    }

    /** The area between the walls drawn in by [inset] and the arc that touches both. */
    private fun section(inset: Double): Double {
        val centre = Vec2(sqrt((HUB + CORNER) * (HUB + CORNER) - (WIDTH + CORNER) * (WIDTH + CORNER)), WIDTH + CORNER)
        val (hub, radius) = HUB - inset to CORNER + inset
        val (onHub, onArm) = centre * (hub / (HUB + CORNER)) to Vec2(centre.x, WIDTH - inset)
        val corner = cornerAt(inset)
        val turn = angle(onHub - centre, onArm - centre)
        val bulge = angle(onHub, corner)
        val kite = (abs((onHub - centre) cross (corner - centre)) + abs((corner - centre) cross (onArm - centre))) / 2
        return kite - radius * radius * turn / 2 - hub * hub * (bulge - sin(bulge)) / 2
    }

    private fun angle(a: Vec2, b: Vec2) = acos((a.x * b.x + a.y * b.y) / (hypot(a.x, a.y) * hypot(b.x, b.y)))

    private companion object {
        const val HUB = 4.0
        const val WIDTH = 3.5
        const val REACH = 10.0
        const val HEIGHT = 2.0
        const val CORNER = 0.5
        const val RIM = 0.3
        const val STEPS = 200
        const val NEAR = 1e-9
        const val WITHIN = 1e-6
    }
}
