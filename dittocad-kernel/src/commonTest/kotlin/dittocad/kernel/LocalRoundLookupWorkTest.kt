package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counted scale tests for [Blends.smoothAlongNoRound], [Heals.deleteFaces], and [dittocad.kernel.construct.MeetingRounds]:
 * resolving rounds locally through `Rounds.roundOf` instead of scanning the entire body via `Rounds.withSwept` keeps
 * [RoundWork.readings] at zero and [FaceReads.faces] identical between 10 and 1,000 unrelated boxes.
 */
class LocalRoundLookupWorkTest {
    private fun boxWithFillet(): Triple<Body, FaceName, FaceName> {
        val base = box(4.0, 4.0, 4.0, name = "main")
        val first = base.faces.first()
        val second = base.facesBeside(first).first()
        val edge = Blends.edgesBetween(base, first.name, second.name).single()
        val filleted = (Blends.filletMade(base, listOf(edge), 0.5, "fillet") as Outcome.Done).value
        val roundFace = filleted.faces.first { it.name.value.startsWith("fillet[") }.name
        return Triple(filleted, first.name, roundFace)
    }

    private fun withUnrelatedBoxes(target: Body, count: Int): Body {
        val extra = ArrayList<Face>(count * 6)
        for (i in 0 until count) {
            extra += box(1.0, 1.0, 1.0, at = Vec3(20.0 + i * 3.0, 0.0, 0.0), name = "extra$i").faces
        }
        return carriedBody(target, emptyMap(), extra)
    }

    @Test
    fun smoothEdgeNoOpFilletReadsZeroWholeBodyRoundsAcross10And1000UnrelatedBoxes() {
        val (target, sideFace, roundFace) = boxWithFillet()
        val small = withUnrelatedBoxes(target, count = 10)
        val large = withUnrelatedBoxes(target, count = 1_000)

        fun smoothEdge(body: Body) = Blends.edgesBetween(body, sideFace, roundFace).single()

        val smallReadingsBefore = RoundWork.readings
        val smallReadsBefore = FaceReads.faces
        val smallOut = (Blends.filletMade(small, listOf(smoothEdge(small)), 0.5, "noop") as Outcome.Done).value
        val smallReadings = RoundWork.readings - smallReadingsBefore
        val smallReads = FaceReads.faces - smallReadsBefore

        val largeReadingsBefore = RoundWork.readings
        val largeReadsBefore = FaceReads.faces
        val largeOut = (Blends.filletMade(large, listOf(smoothEdge(large)), 0.5, "noop") as Outcome.Done).value
        val largeReadings = RoundWork.readings - largeReadingsBefore
        val largeReads = FaceReads.faces - largeReadsBefore

        assertEquals(0L, smallReadings, "smoothAlongNoRound must not trigger whole-body RoundReading (10 boxes)")
        assertEquals(0L, largeReadings, "smoothAlongNoRound must not trigger whole-body RoundReading (1,000 boxes)")
        assertEquals(smallReads, largeReads, "FaceReads must stay identical between 10 ($smallReads) and 1,000 ($largeReads) boxes")
        assertEquals(small.faces.size, smallOut.faces.size)
        assertEquals(large.faces.size, largeOut.faces.size)
    }

    @Test
    fun deletingFlatFaceReadsZeroWholeBodyRoundsAndScalesIndependentlyOf1000Boxes() {
        val base = box(4.0, 4.0, 4.0, name = "main")
        val first = base.faces.first()
        val second = base.facesBeside(first).first()
        val edge = Blends.edgesBetween(base, first.name, second.name).single()
        val chamfered = (Blends.chamfer(base, listOf(edge), 0.5, "ch") as Outcome.Done).value
        val chamferFace = chamfered.faces.first { it.name.value.startsWith("ch[") }.name

        val small = withUnrelatedBoxes(chamfered, count = 10)
        val large = withUnrelatedBoxes(chamfered, count = 1_000)

        val smallReadingsBefore = RoundWork.readings
        val smallOut = (Heals.deleteFaces(small, setOf(chamferFace)) as Outcome.Done).value
        val smallReadings = RoundWork.readings - smallReadingsBefore

        val largeReadingsBefore = RoundWork.readings
        val largeOut = (Heals.deleteFaces(large, setOf(chamferFace)) as Outcome.Done).value
        val largeReadings = RoundWork.readings - largeReadingsBefore

        assertEquals(0L, smallReadings, "Heals.deleteFaces on flat chamfer must not scan whole-body rounds (10 boxes)")
        assertEquals(0L, largeReadings, "Heals.deleteFaces on flat chamfer must not scan whole-body rounds (1,000 boxes)")
        assertTrue(smallOut.faces.size < small.faces.size)
        assertTrue(largeOut.faces.size < large.faces.size)
    }
}
