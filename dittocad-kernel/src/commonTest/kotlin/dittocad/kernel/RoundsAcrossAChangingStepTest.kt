package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val STEP = 20.0
private const val NEAR = 1e-9
private const val MESHED = 0.01
private const val ON = 1e-6
private const val SAMPLES = 8
private const val TOO_SHORT = "are too short for rounds that run into each other across it"

// The volumes of another modeller's solids for fillets of 1 and of 4 on both edges of the reference shaft's shoulder.
private const val REFERENCE_OF_ONE = 2363.0648860827337
private const val REFERENCE_OF_FOUR = 2389.2486378315825
private const val FITTED = 0.1

/**
 * Fillets on both edges of a step whose width changes along it, too large to lie side by side where it is narrow: a
 * straight step that tapers from one side wall to another, and a round shaft standing off centre on a wider one. The
 * two rounds run into each other wherever they have no room side by side, laid at each place as across a step of one
 * width, and are each the ordinary round where they have, the step's face left between them there. Made each on its
 * own the concave round was left hanging over a groove the convex one cut under the step's face.
 */
class RoundsAcrossAChangingStepTest {
    // The step is 1.45 wide at one end and 0.5 at the other.
    private val tapered: Body = Booleans.union(
        box(5.0, 30.0, STEP, name = "base"),
        Solids.extrude(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(3.55, 0.0), Vec2(4.5, 30.0), Vec2(0.0, 30.0))),
            Frame(Vec3(0.0, 0.0, STEP), Vec3.X, Vec3.Y),
            30.0,
            "upper",
        ).orThrow(),
    ).orThrow()

    // The shoulder is 0.95 wide on one side and 1.95 on the other.
    private val offCentre: Body = Booleans.union(
        cylinder(5.0, STEP, name = "base"),
        cylinder(3.55, 30.0, Frame(Vec3(0.5, 0.0, STEP), Vec3.X, Vec3.Y), "upper"),
    ).orThrow()

    // The shaft another modeller's solids were made of.
    private val reference: Body = Booleans.union(
        cylinder(5.0, STEP, name = "base"),
        cylinder(3.55, STEP, Frame(Vec3(0.5, 0.0, STEP), Vec3.X, Vec3.Y), "upper"),
    ).orThrow()

    private fun onStep(body: Body): List<Edge> =
        body.edges.filter { abs(it.startVertex.position.z - STEP) < NEAR && abs(it.midpoint.z - STEP) < NEAR }

    // The step's convex edge runs along the base's side, its concave one aslant across the base's top.
    private val taperedEdges = onStep(tapered).let { at ->
        val aslant = { edge: Edge -> (edge.endVertex.position - edge.startVertex.position).let { abs(it.x) > NEAR && abs(it.y) > NEAR } }
        listOf(at.single { abs(it.startVertex.position.x - 5.0) < NEAR && abs(it.endVertex.position.x - 5.0) < NEAR }, at.single(aslant))
    }

    private fun assertOrdinary(body: Body, edges: List<Edge>, radius: Double) {
        val made = Blends.filletMade(body, edges, radius, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertTrue(made.faces.none { it.name.value.startsWith("fillet") && it.surface is Plane }, "no face of a groove")
    }

    @Test
    fun roundsWithRoomAllAlongATaperingStepAreEachItsOwn() = assertOrdinary(tapered, taperedEdges, 0.2)

    /** [made] with the rounds of [round] and [fill] run together along the tapering step, all along it or only [inPart]. */
    private fun assertAlongTheTaper(made: Body, round: Double, fill: Double, inPart: Boolean) {
        val said = "$round and $fill"
        // The line the rounds touch along is fitted to the model's resolution, so they turn there by no more than that allows.
        assertSmooth(
            made,
            said,
            Rounds(if (inPart) 3 else 2, 2 * Tolerance.DEFAULT.linear / minOf(round, fill), setOf("base.side0", "base.side2")),
        )
        val left = made.faces.filter { it.name.value == "base.top" }
        assertEquals(if (inPart) 1 else 0, left.size, "$said: the step's face left only where the rounds have room side by side")
        assertTrue(left.all { it.edges.size == 3 }, "$said: what is left runs from the wide end to a point")
        assertTrue(made.faces.none { it.name.value.startsWith("fillet") && it.surface is Plane }, "$said: no face of a groove")
        assertOnTheOtherRound(made, round, fill, said)
    }

    /** Where [made]'s outer round is laid on the inner one, its ball of [round] touches the base's side and the inner round of [fill]. */
    private fun assertOnTheOtherRound(made: Body, round: Double, fill: Double, said: String) {
        val wall = made.faces.single { it.name.value == "base.side1" }.surface
        val inner = made.faces.single { it.name.value == "fillet[base.top|upper.side1]" }.surface
        val laid = made.faces.filter { it.name.value.startsWith("fillet[base.side1|base.top]") }.mapNotNull { face ->
            (face.surface as? Pipe)?.let {
                face to
                    it
            }
        }
        assertEquals(1, laid.size, "$said: one piece of the outer round laid on the inner")
        val (face, pipe) = laid.single()
        face.edges.flatMap { edge ->
            (0..SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / SAMPLES) }
        }.forEach { p ->
            val centre = pipe.spine.point(pipe.spine.parameter(p))
            assertEquals(round, abs(wall.signedDistance(centre)), ON, "$said: the ball touches the base's side")
            val middle = when (inner) {
                is Cylinder -> inner.frame.origin + inner.frame.z * ((centre - inner.frame.origin) dot inner.frame.z)
                is Pipe -> inner.spine.point(inner.spine.parameter(centre))
                else -> error("$said: the inner round is a ${inner::class.simpleName}")
            }
            assertEquals(round + fill, centre.distanceTo(middle), ON, "$said: the ball touches the inner round")
        }
    }

    @Test
    fun roundsThatPassEachOtherOnlyWhereATaperingStepIsNarrowRunTogetherThere() {
        // The step is as wide as two rounds of 0.25 at its narrow end and of 0.725 at its wide one.
        listOf(0.25, 0.3, 0.6, 0.72).forEach { radius ->
            assertAlongTheTaper(Blends.filletMade(tapered, taperedEdges, radius, "fillet").orThrow(), radius, radius, inPart = true)
        }
        listOf(0.9 to 0.3, 0.3 to 0.9, 0.3 to 0.2).forEach { (round, fill) ->
            val made = Blends.filletEach(tapered, mapOf(taperedEdges[0] to round, taperedEdges[1] to fill), "fillet").orThrow()
            assertAlongTheTaper(made, round, fill, inPart = true)
        }
    }

    @Test
    fun roundsThatPassEachOtherAllAlongATaperingStepRunIntoEachOther() {
        // Of 2 and more the inner round rests on the outer edge all along. Of 12 the rounds still touch both walls within
        // their height, their balls' centres far outside the part.
        listOf(0.725, 1.0, 2.0, 6.0, 12.0).forEach { radius ->
            assertAlongTheTaper(Blends.filletMade(tapered, taperedEdges, radius, "fillet").orThrow(), radius, radius, inPart = false)
        }
        listOf(1.5 to 0.2, 0.2 to 1.5, 4.0 to 0.5, 0.5 to 4.0).forEach { (round, fill) ->
            val made = Blends.filletEach(tapered, mapOf(taperedEdges[0] to round, taperedEdges[1] to fill), "fillet").orThrow()
            assertAlongTheTaper(made, round, fill, inPart = false)
        }
    }

    @Test
    fun roundsTooLargeForTheFacesBesideATaperingStepAreRefused() {
        // The base is 5 thick and 20 high.
        listOf(20.0, 30.0).forEach { radius ->
            val made = Blends.filletMade(tapered, taperedEdges, radius, "fillet")
            assertTrue((made as Outcome.Failed).failure.message.endsWith(TOO_SHORT), made.failure.message)
        }
    }

    /** How many [pieces] rounds are in, how nearly smooth they run [within], and the faces across the [ends] of an open step, which they meet at an edge. */
    private class Rounds(val pieces: Int = 3, val within: Double = NEAR, val ends: Set<String> = emptySet())

    /** Every edge along [made]'s rounds is smooth, and its mesh closes facing outward. */
    private fun assertSmooth(made: Body, said: String, like: Rounds = Rounds()) {
        assertEquals(emptyList(), BodyCheck.findings(made), "$said: a sound solid")
        val rounds = made.faces.filter { it.name.value.startsWith("fillet") }
        assertEquals(like.pieces, rounds.size, "$said: the outer round's pieces and the inner one")
        val along = made.edges.filter { edge ->
            made.facesOn(edge).let { on ->
                on.any { it in rounds } &&
                    on.none { it.name.value in like.ends }
            }
        }
        along.forEach { edge ->
            val (a, b) = made.facesOn(edge)
            val at = edge.curve.point((edge.start + edge.end) / 2)
            assertTrue((a.normalAt(at) cross b.normalAt(at)).length < like.within, "$said: smooth from ${a.name} to ${b.name}")
        }
        assertTrue(abs(meshVolume(made) / made.properties.volume - 1) < MESHED, "$said: its mesh faces outward all over")
    }

    /**
     * [made]'s rounds run into each other where the shoulder is narrow and lie side by side where it is wide: what is
     * left of the shoulder there is one face between them, ending in a point either way.
     */
    private fun assertRunTogetherInPart(made: Body, said: String) {
        assertSmooth(made, said)
        val left = made.faces.single { it.name.value == "base.top" }
        assertEquals(2, left.edges.size, "$said: the shoulder left between the two rounds' contacts on it")
        val rounds = made.faces.filter { it.name.value.startsWith("fillet") }
        assertEquals(
            setOf("Torus", "Pipe"),
            rounds.map {
                it.surface::class.simpleName
            }.toSet(),
            "$said: ordinary rounds, and the outer one's piece laid on the inner",
        )
        assertTrue(made.faces.none { it.name.value.startsWith("fillet") && it.surface is Plane }, "$said: no face of a groove")
    }

    @Test
    fun roundsThatPassEachOtherOnlyWhereAnOffCentreShoulderIsNarrowRunTogetherThere() {
        // The shoulder is as wide as two rounds of 0.475 where it is narrowest and of 0.975 where it is widest.
        listOf(0.48, 0.5, 0.6, 0.8, 0.97).forEach { radius ->
            assertRunTogetherInPart(Blends.filletMade(offCentre, onStep(offCentre), radius, "fillet").orThrow(), "$radius")
        }
        val (outer, inner) = onStep(offCentre).sortedByDescending { it.bounds.maxX - it.bounds.minX }
        listOf(0.9 to 0.3, 0.3 to 0.9, 1.5 to 0.2).forEach { (round, fill) ->
            val made = Blends.filletEach(offCentre, mapOf(outer to round, inner to fill), "fillet").orThrow()
            assertRunTogetherInPart(made, "$round and $fill")
        }
    }

    /** [made] has the two rounds, one in two pieces, in place of the shoulder: a sound solid, smooth across every edge of them. */
    private fun assertRunTogether(made: Body, said: String) {
        assertSmooth(made, said)
        assertTrue(made.faces.none { it.name.value == "base.top" }, "$said: nothing of the shoulder is left")
    }

    private fun meshVolume(body: Body): Double = Tessellator().mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
            (p dot (q cross w)) / 6
        }
    }

    @Test
    fun roundsThatPassEachOtherAllRoundAnOffCentreShoulderRunIntoEachOther() {
        // Of 1 and 1.5 the inner round rests on the shoulder where it is wide; of 2 and more it rests on the outer edge all round.
        listOf(1.0, 1.5, 2.0, 4.0).forEach { radius ->
            assertRunTogether(Blends.filletMade(offCentre, onStep(offCentre), radius, "fillet").orThrow(), "$radius")
        }
    }

    @Test
    fun anOutsideRoundOnAnOffCentreShoulderKeepsItsContactWhenTheInsideIsRounded() {
        val (outer, inner) = onStep(offCentre).sortedByDescending { it.bounds.maxX - it.bounds.minX }
        listOf(2.0, 4.0).forEach { radius ->
            val first = Blends.filletMade(offCentre, listOf(outer), radius, "fillet").orThrow()
            val alone = first.faces.single { it.surface is Pipe }
            assertEquals(emptyList(), BodyCheck.findings(first))
            assertTrue(abs(meshVolume(first) / first.properties.volume - 1) < MESHED, "the outside round meshes on its own")
            assertTrue(alone.edges.any { it === inner }, "the outside round ends on the original inside edge")
            val radii = mapOf(outer to radius, inner to radius)
            val both = Blends.filletEach(offCentre, radii, "fillet", outsideFirst = setOf(outer)).orThrow()
            assertRunTogether(both, "outside first at $radius")
            val held = both.faces.single { it.name == alone.name }
            listOf(alone, held).forEach { face ->
                val spine = (face.surface as Pipe).spine
                listOf(-1.0, 1.0).forEach { sign ->
                    val width = 5.0 - 3.55 - sign * 0.5
                    val height = STEP - sqrt(width * (2 * radius - width))
                    val centre = Vec3(sign * (5.0 - radius), 0.0, height)
                    assertEquals(0.0, spine.point(spine.parameter(centre)).distanceTo(centre), ON)
                }
            }
        }
    }

    @Test
    fun roundsOfTwoSizesRoundAnOffCentreShoulderRunIntoEachOther() {
        val (outer, inner) = onStep(offCentre).sortedByDescending { it.bounds.maxX - it.bounds.minX }
        listOf(2.0 to 1.0, 1.0 to 3.0, 4.0 to 0.5, 0.5 to 4.0).forEach { (round, fill) ->
            val made = Blends.filletEach(offCentre, mapOf(outer to round, inner to fill), "fillet").orThrow()
            assertRunTogether(made, "$round and $fill")
        }
    }

    @Test
    fun roundsRoundAnOffCentreShoulderAreTheSolidsAnotherModellerMakes() {
        // Its rounds there are splines fitted to the ball's, some microns off them, so its solids are these only as nearly.
        listOf(1.0 to REFERENCE_OF_ONE, 4.0 to REFERENCE_OF_FOUR).forEach { (radius, volume) ->
            val made = Blends.filletMade(reference, onStep(reference), radius, "fillet").orThrow()
            assertRunTogether(made, "$radius")
            assertEquals(volume, made.properties.volume, FITTED, "$radius: the volume of the other's solid, as this kernel reads its file")
        }
    }
}
