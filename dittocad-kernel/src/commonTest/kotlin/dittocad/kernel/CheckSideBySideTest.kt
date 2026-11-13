package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What a solid's check asks of each face alone (its edges on its surface, its boundary simple and bounding an area) is
 * a piece of work for each face, handed to the tasks together: reading the wabeco file waited on its one slowest
 * solid, whose faces were checked in turn (report 335). The findings are the same, in the same order, however the work
 * was run.
 */
class CheckSideBySideTest {
    /** Runs the work last first, counting the pieces it is given. */
    private class Backwards : Tasks {
        val pieces = mutableListOf<Int>()

        override fun <T> all(work: List<() -> T>): List<T> {
            pieces += work.size
            return work.asReversed().map { it() }.asReversed()
        }
    }

    @Test
    fun eachFaceIsOnePieceOfWorkAndASoundSolidHasNoFindings() {
        val body = longWallPrism(PIECES)
        val tasks = Backwards()
        assertEquals(emptyList(), BodyCheck.findings(body, tasks = tasks))
        assertEquals(
            listOf(body.faces.size, body.faces.size),
            tasks.pieces,
            "one piece of work for each face, in one go: what it is alone, then whether its edges cross",
        )
    }

    @Test
    fun theFindingsComeInTheFacesOrderHoweverTheWorkIsRun() {
        val wrong = longWallPrism(PIECES).boundariesTurned()
        val plain = BodyCheck.findings(wrong)
        val named = plain.filter { "bounds no area" in it.message }.map { it.faces.single() }
        assertEquals(wrong.faces.map { it.name }, named, "every face is found, in the solid's order")
        assertEquals(plain, BodyCheck.findings(longWallPrism(PIECES).boundariesTurned(), tasks = Backwards()))
    }

    private companion object {
        const val PIECES = 40
    }
}

/** The body with every face's boundary run the other way round: each face then bounds no area. */
internal fun Body.boundariesTurned() = Body(
    faces.map { face ->
        Face(
            face.surface,
            face.forward,
            face.loops.map { loop ->
                Loop(loop.coedges.asReversed().map { Coedge(it.edge, !it.forward) })
            },
            face.name,
        )
    },
)
