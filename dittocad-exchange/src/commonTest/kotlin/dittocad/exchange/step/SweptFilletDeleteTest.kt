package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet a file holds along a curved edge is a B-spline face between arcs of its radius, and is a fillet all the
 * same: any face of it deleted takes the whole fillet off, its straight pieces and its turns, and leaves the sharp edge
 * (regression case 425, the reference door-stop STEP fixture: every patch of its fillets refused; geometry defined in a STEP file is
 * never invalid).
 */
class SweptFilletDeleteTest {
    /** A block 40 by 30 with uprights rounded at 6, cut off on a slant: the rim of the cut runs round four ellipse arcs. */
    private fun slanted(): Body {
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow()
        val uprights = block.edges.filter { edge -> abs(edge.curve.derivative(edge.start).normalized().z) > UPRIGHT }
        val cut = Solids.box(Vec3(100.0, 100.0, 20.0), "cut", Frame(Vec3(-30.0, -30.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
            .transformed(Transform.translation(Vec3(0.0, 0.0, 5.0)) after Transform.rotation(Vec3.X, SLANT))
        return Booleans.subtract(Blends.fillet(block, uprights, 6.0, "corner").orThrow(), cut).orThrow()
    }

    /** [slanted] with the rim of its cut rounded at 1, written to a STEP file and read back: the turns come back as B-splines. */
    private fun read(sharp: Body): Body {
        val rim = sharp.faces.single { it.name == FaceName("cut.bottom") }.edges
        val rimmed = Blends.fillet(sharp, rim, 1.0, "rim").orThrow()
        val text = StepExport.write("rimmed", listOf(StepSolid("rimmed", rimmed)), "2026-11-16T00:00:00")
        return StepImport.read(text).single().also { assertEquals(emptyList(), it.findings.map { found -> found.message }) }.body
    }

    @Test
    fun aFilesFilletAlongACurvedEdgeIsOneFilletWithItsStraightPieces() {
        val body = read(slanted())
        val rim = body.faces.filter { it.name.value.startsWith("rim") }
        assertEquals(TURNS, rim.count { it.surface is BSplineSurface }, "the turns round the uprights, as the file holds them")
        val rounds = Rounds.withSwept(body).filter { round -> rim.any { it.name == round.face } }
        assertEquals(rim.map { it.name }.toSet(), rounds.map { it.face }.toSet(), "every face of the rim is a fillet")
        rounds.forEach { round ->
            assertEquals(1.0, round.radius, RADIUS, "${round.face}'s radius")
            assertEquals(rim.map { it.name }.toSet(), round.chain, "${round.face} runs on into the whole rim")
        }
        val moved = Rounds.of(body).filter { round -> rim.any { it.name == round.face && it.surface is BSplineSurface } }
        assertEquals(TURNS, moved.size, "a move reads the turns by the ball that rolls round them")
        moved.forEach { assertEquals(1.0, it.radius, ROLLED, "${it.face}'s radius as a move reads it") }
    }

    /**
     * Each face is fitted as a fillet along a curved edge, and as a ball, once however many faces reach it: a face that
     * is neither was fitted again from every face beside it and for every face of the body (a 0.5 mm face move on a
     * 526-face part of a large imported assembly ran past five minutes asking its B-spline faces the same "no").
     */
    @Test
    fun eachFaceIsFittedOnceWhereTheBodysFilletsAreFound() {
        val body = read(slanted())
        val (sweeps, balls) = RoundWork.sweeps to RoundWork.balls
        Rounds.withSwept(body)
        assertTrue(RoundWork.sweeps - sweeps <= body.faces.size, "${RoundWork.sweeps - sweeps} fillet fits of ${body.faces.size} faces")
        assertTrue(RoundWork.balls - balls <= body.faces.size, "${RoundWork.balls - balls} ball fits of ${body.faces.size} faces")
    }

    @Test
    fun anyFaceOfItDeletedTakesTheWholeFilletOff() {
        val sharp = slanted()
        val body = read(sharp)
        val volume = MassProperties.of(sharp).volume
        body.faces.filter { it.name.value.startsWith("rim") }.forEach { face ->
            val left = Heals.deleteFaces(body, setOf(face.name)).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(left).map { it.message }, "without ${face.name}")
            assertEquals(
                sharp.faces.map {
                    it.name
                }.toSet(),
                left.faces.map { it.name }.toSet(),
                "the faces the block had before its rim was rounded",
            )
            assertTrue(
                abs(MassProperties.of(left).volume - volume) <= VOLUME * volume,
                "${MassProperties.of(left).volume} mm³, sharp $volume mm³",
            )
        }
    }

    private companion object {
        const val UPRIGHT = 0.5
        const val SLANT = 0.3
        const val TURNS = 4
        const val RADIUS = 1e-9

        /** The ball's radius is found to the kernel's own closeness, in millimetres. */
        val ROLLED = Tolerance.DEFAULT.linear
        const val VOLUME = 1e-9
    }
}
