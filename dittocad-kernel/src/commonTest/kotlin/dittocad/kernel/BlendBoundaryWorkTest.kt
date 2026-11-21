package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Report 403: a straight fillet between flat faces asks whether the blend's new edge runs into the rest of each face's
 * boundary. Every pair of the boundary's pieces was asked, exactly: a plate's top with a hundred holes, each drawn in
 * 24 pieces, is 2,404 pieces and 2.9 million pairs. Pieces are now swept along x and only those whose boxes meet are
 * asked: the work, counted, grows with the pieces, not their square.
 */
class BlendBoundaryWorkTest {
    /** A plate 110 square and 10 thick with [rows] by [rows] holes of radius 2 through it, 10 apart. */
    private fun plate(rows: Int): Body = (0 until rows * rows).fold(box(110.0, 110.0, 10.0, name = "plate")) { body, k ->
        val at = Vec3(10.0 + 10.0 * (k % rows), 10.0 + 10.0 * (k / rows), -1.0)
        Booleans.subtract(body, cylinder(2.0, 12.0, Frame.WORLD.copy(origin = at), "hole$k")).orThrow()
    }

    private fun pairs(body: Body): Long {
        val front = Blends.edgesBetween(body, FaceName("plate.top"), FaceName("plate.side0"))
        val before = BlendWork.pairs
        checkedProperties(Blends.fillet(body, front, 1.0, "f").orThrow())
        return BlendWork.pairs - before
    }

    @Test
    fun aFilletBesideAFaceWithManyHolesAsksFewPairsOfItsBoundary() {
        val (few, many) = pairs(plate(3)) to pairs(plate(10))
        // Ten times the holes take a few times the pairs at most, where every pair would be a hundred times.
        assertTrue(many <= few * GROWTH, "pairs asked: $few with 9 holes, $many with 100")
        assertTrue(many <= MOST, "pairs asked with 100 holes: $many")
    }

    /**
     * A blend finds the turns its corners are made of, each face's use of an edge arriving at a corner and the next, at
     * the blended edge's two corners alone: the same few however many holes the plate has. Every turn of every face
     * round every corner of the body was found for each blend, the most of a chamfer's set-up on a file's part of
     * hundreds of faces, edited (MiniSB's cowling, 2026-11-21).
     */
    @Test
    fun aBlendFindsTheTurnsAtItsOwnCornersAlone() {
        val turns = listOf(3, 6).map { rows ->
            val body = plate(rows)
            val front = Blends.edgesBetween(body, FaceName("plate.top"), FaceName("plate.side0"))
            val before = BlendWork.turns
            Blends.chamfer(body, front, 1.0, "c").orThrow()
            BlendWork.turns - before
        }
        assertTrue(turns[0] == turns[1] && turns[0] <= MOST_TURNS, "turns found with 9 and 36 holes: $turns")
    }

    private companion object {
        const val MOST_TURNS = 24L
        const val GROWTH = 20
        const val MOST = 5_000L
    }
}
