package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A fillet made as one cut: the wedge a ball cannot reach between the two faces' surfaces, carried on past the edge's
 * ends and along the edges it runs on into smoothly, taken from the solid or, in an inside corner, added to it. Each
 * volume is checked against its closed form: the section between two flat faces at right angles and the ball is
 * `(1 - pi/4) r^2`, swept along a straight edge or, by Pappus, round an arc.
 */
class CarriedCutTest {
    private fun carried(body: Body, vararg picked: Edge): Body = carried(body, picked.toList())

    private fun carried(body: Body, edges: List<Edge>): Body =
        checkNotNull(outcomeOf { CarriedCut.of(body, edges, Section.Round(RADIUS), "f", Tolerance.DEFAULT) }.orThrow()).also {
            assertEquals(emptyList(), BodyCheck.findings(it).map { finding -> finding.message }, "the check")
        }

    private fun Body.line(from: Vec3, to: Vec3): Edge = edges.single { edge ->
        val ends = listOf(edge.startVertex.position, edge.endVertex.position)
        edge.curve is Line && ends.all { p -> listOf(from, to).any { it.distanceTo(p) < NEAR } }
    }

    /** A plate with a block standing on it, flush with the plate's front and back and with its right side. */
    private fun stepped(): Body =
        Booleans.union(box(LONG, WIDE, LOW), box(LONG - STEP, WIDE, HIGH, Vec3(STEP, 0.0, LOW), "block")).orThrow()

    @Test
    fun anEdgeOfABoxIsRoundedFromEndToEndTheWedgeRunningOutOfTheSolidAtBoth() {
        val block = box(LONG, WIDE, LOW)
        val made = carried(block, block.line(Vec3(0.0, 0.0, LOW), Vec3(LONG, 0.0, LOW)))
        assertNear(SECTION * LONG, block.properties.volume - made.properties.volume, EXACT, "what the fillet takes:")
        assertEquals(block.faces.size + 1, made.faces.size, "its faces")
    }

    @Test
    fun anEdgeEndingAtAWallThatRisesFromItsFaceIsRoundedUpToTheWall() {
        val body = stepped()
        val made = carried(body, body.line(Vec3(0.0, 0.0, LOW), Vec3(STEP, 0.0, LOW)))
        assertNear(SECTION * STEP, body.properties.volume - made.properties.volume, EXACT, "what the fillet takes:")
    }

    @Test
    fun anInsideEdgeIsFilledFromEndToEndAndNoFurther() {
        val body = stepped()
        val made = carried(body, body.line(Vec3(STEP, 0.0, LOW), Vec3(STEP, WIDE, LOW)))
        assertNear(SECTION * WIDE, made.properties.volume - body.properties.volume, EXACT, "what the fillet adds:")
    }

    @Test
    fun aRimIsRoundedAllTheWayRoundAsTheSweptFilletRoundsIt() {
        val post = cylinder(BEND, HIGH)
        val rim = post.edges.single { it.isClosed && it.curve is Circle && abs(it.midpoint.z - HIGH) < NEAR }
        val swept = Blends.fillet(post, listOf(rim), RADIUS, "f").orThrow()
        assertNear(swept.properties.volume, carried(post, rim).properties.volume, EXACT, "the volume left:")
    }

    /** A block with one upright corner rounded: its top outline runs line, arc, line without a crease. */
    @Test
    fun aSmoothRunPickedWholeIsRoundedTheSameInWhateverOrderItsEdgesAreNamed() {
        val block = box(LONG, WIDE, LOW)
        val rounded = Blends.fillet(block, listOf(block.line(Vec3(LONG, WIDE, 0.0), Vec3(LONG, WIDE, LOW))), BEND, "bend").orThrow()
        val run = listOf(
            rounded.line(Vec3(LONG, 0.0, LOW), Vec3(LONG, WIDE - BEND, LOW)),
            rounded.edges.single { it.curve is Circle && abs(it.midpoint.z - LOW) < NEAR },
            rounded.line(Vec3(0.0, WIDE, LOW), Vec3(LONG - BEND, WIDE, LOW)),
        )
        val fromSharpCorner = RADIUS - 2 * RADIUS / (3 * (4 - PI))
        val expected = SECTION * (LONG - BEND + WIDE - BEND) + SECTION * (PI / 2) * (BEND - fromSharpCorner)
        listOf(run, run.reversed(), listOf(run[1], run[0], run[2])).forEach { named ->
            val made = carried(rounded, named)
            assertNear(expected, rounded.properties.volume - made.properties.volume, EXACT, "what the fillet takes:")
            assertEquals(rounded.faces.size + run.size, made.faces.size, "its faces")
        }
    }

    /** Two sides of a top crossing at its corner: a level stands in from both, so the square at the corner is taken once. */
    @Test
    fun twoEdgesThatCrossAtACornerAreEachCutOnPastIt() {
        val block = box(LONG, WIDE, LOW)
        val corner = listOf(block.line(Vec3(0.0, 0.0, LOW), Vec3(LONG, 0.0, LOW)), block.line(Vec3(LONG, 0.0, LOW), Vec3(LONG, WIDE, LOW)))
        val twice = RADIUS * RADIUS * RADIUS * (5.0 / 3 - PI / 2)
        val made = carried(block, corner)
        assertNear(SECTION * (LONG + WIDE) - twice, block.properties.volume - made.properties.volume, EXACT, "what the fillets take:")
        assertEquals(block.faces.size + corner.size, made.faces.size, "its faces")
    }

    @Test
    fun edgesThatNeitherRunOnIntoEachOtherNorCrossAreNoRun() {
        val block = box(LONG, WIDE, LOW)
        val apart = listOf(block.line(Vec3(0.0, 0.0, LOW), Vec3(LONG, 0.0, LOW)), block.line(Vec3(0.0, WIDE, LOW), Vec3(LONG, WIDE, LOW)))
        assertEquals(null, outcomeOf { CarriedCut.of(block, apart, Section.Round(RADIUS), "f", Tolerance.DEFAULT) }.orThrow())
    }

    private companion object {
        const val LONG = 10.0
        const val WIDE = 8.0
        const val LOW = 2.0
        const val HIGH = 3.0
        const val STEP = 6.0
        const val BEND = 3.0
        const val RADIUS = 0.5
        const val SECTION = (1 - PI / 4) * RADIUS * RADIUS
        const val NEAR = 1e-9
        const val EXACT = 1e-7
    }
}
