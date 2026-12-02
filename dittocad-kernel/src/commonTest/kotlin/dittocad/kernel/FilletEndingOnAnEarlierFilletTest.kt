package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block on a plate, its foot along one side rounded first at r8, then at r4 its upright corner beside that foot, or its
 * foot along the next side, or both: the r4 ends on the r8, the corner round in a flat end across it. Deleting the r8
 * deletes the r8 alone: the r4 goes back on what is left, as if it had been put on the sharp block, and nothing else
 * comes or goes.
 */
class FilletEndingOnAnEarlierFilletTest {
    private val big = FaceName("big[block.side2|plate.top]")

    @Test
    fun theEarlierFilletIsStillReadAsAFilletWhereALaterOnesEndCutsItsRail() {
        val made = later(corner = true, foot = true)
        assertTrue(Rounds.withSwept(made).any { it.face == big }, "the r8 is a fillet: ${Rounds.withSwept(made).map { it.face.value }}")
    }

    @Test
    fun deletingTheEarlierFilletUnderACornerRoundAndAFootRoundDeletesItAlone() = assertDeletesAlone(corner = true, foot = true)

    @Test
    fun deletingTheEarlierFilletUnderACornerRoundEndingOnItDeletesItAlone() = assertDeletesAlone(corner = true, foot = false)

    @Test
    fun deletingTheEarlierFilletUnderAFootRoundRunningIntoItDeletesItAlone() = assertDeletesAlone(corner = false, foot = true)

    /**
     * Taken off alone, the r8 would leave the r4 stopped at its end, the sharp edge it rounds running on below it: the r4
     * is never left so. Taken off as a fillet, as a file's fillet deleted is, the r4 comes off with it and goes back on
     * what is left, as where its face is deleted.
     */
    @Test
    fun aFilletIsNeverLeftStoppedWhereTheOneTakenOffStoppedIt() = assertDeletesAlone(corner = true, foot = false) { made ->
        Rounds.remove(made, setOf(big)).orThrow()
    }

    /**
     * A block whose rounded corner is joined onto a block below it is sound: its fillet stops on the ledge partway along
     * the corner's edge because that is the shape asked for. Only a fillet taken off can leave one stopped wrongly.
     */
    @Test
    fun aFilletStoppedOnALedgeByAJoinIsSound() {
        val upper = Solids.box(Vec3(20.0, 20.0, 15.0), "upper").orThrow()
        val rounded = Blends.fillet(upper, listOf(edgeAt(upper, Vec3(20.0, 20.0, 7.5))), 4.0, "round").orThrow()
        val lower = Solids.box(Vec3(20.0, 20.0, 8.0), "lower", Frame(Vec3(0.0, 0.0, -8.0), Vec3.X, Vec3.Y)).orThrow()
        val joined = Booleans.union(rounded, lower).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(joined).map { it.message })
    }

    private fun assertDeletesAlone(
        corner: Boolean,
        foot: Boolean,
        delete: (Body) -> Body = { made -> Heals.deleteFaces(made, setOf(big)).orThrow() },
    ) {
        val made = later(corner, foot)
        val deleted = delete(made)
        assertEquals(emptyList(), BodyCheck.findings(deleted).map { it.message }, "the check")
        // The same as the r4 alone on the sharp block: its faces under the names that fillet gives them, a corner where
        // its rounds now meet included, and its volume.
        val alone = rounded(sharp(), corner, foot)
        val names = { body: Body -> body.faces.map { it.name.value }.sorted() }
        assertEquals(names(alone), names(deleted), "the faces left are the r4's on the sharp block, named as it names them")
        val volume = MassProperties.of(deleted).volume
        val expected = MassProperties.of(alone).volume
        assertTrue(abs(volume - expected) <= 1e-6 * expected, "volume $volume, the r4 alone $expected")
    }

    private fun sharp(): Body {
        val plate = Solids.box(Vec3(60.0, 60.0, 5.0), "plate", Frame(Vec3(-20.0, -20.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.union(plate, Solids.box(Vec3(20.0, 20.0, 15.0), "block").orThrow()).orThrow()
    }

    private fun later(corner: Boolean, foot: Boolean): Body {
        val sharp = sharp()
        val first = Blends.fillet(sharp, listOf(edgeAt(sharp, Vec3(10.0, 20.0, 0.0))), 8.0, "big").orThrow()
        return rounded(first, corner, foot)
    }

    private fun rounded(body: Body, corner: Boolean, foot: Boolean): Body {
        val edges = listOfNotNull(
            edgeAt(body, Vec3(20.0, 20.0, 12.0)).takeIf { corner },
            edgeAt(body, Vec3(20.0, 5.0, 0.0)).takeIf { foot },
        )
        return Blends.fillet(body, edges, 4.0, "small").orThrow()
    }

    private fun edgeAt(body: Body, at: Vec3): Edge = body.edges.minBy { edge ->
        (0..10).minOf { edge.curve.point(edge.start + (edge.end - edge.start) * it / 10).distanceTo(at) }
    }
}
