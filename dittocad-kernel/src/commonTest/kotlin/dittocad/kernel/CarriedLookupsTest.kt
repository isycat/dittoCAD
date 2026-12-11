package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.TrieWork
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A blend's result carries the lookups of the solid it was made from, changed where the blend changed faces: each is
 * what making it from the result's faces makes, in the same order, and carrying it costs the faces changed, the same
 * in a solid of a hundred faces and of ten thousand.
 */
class CarriedLookupsTest {
    private fun boxes(count: Int): Body = Body(
        (0 until count).flatMap { index ->
            val at = Frame(Vec3((index % ROW) * SPACING, (index / ROW) * SPACING, 0.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(SIDE, SIDE, SIDE), "b$index", at).orThrow().faces
        },
    )

    private fun Body.edgesOf(box: Int, vararg pairs: Pair<String, String>): List<Edge> =
        pairs.flatMap { (a, b) -> Blends.edgesBetween(this, FaceName("b$box.$a"), FaceName("b$box.$b")) }

    /** Every lookup a result can carry, made on [body] as a reader would. */
    private fun warmed(body: Body): Body = body.also {
        it.facesOf
        it.usesOf
        it.facesAt
        it.faces.forEach { face -> it.facesCalled(face.name) + it.facesAnswering(face.name) }
    }

    private fun assertCarriedAsMade(made: Body) {
        assertTrue(made.facesOfHeld.isInitialized() && made.usesOfHeld.isInitialized(), "the lookups were carried")
        val anew = Body(made.faces)
        assertEquals(anew.facesOf.entries.map { it.toPair() }, made.facesOf.entries.map { it.toPair() }, "faces of each edge")
        assertEquals(anew.usesOf.entries.map { it.toPair() }, made.usesOf.entries.map { it.toPair() }, "uses of each edge")
        assertEquals(anew.facesAt.entries.map { it.toPair() }, made.facesAt.entries.map { it.toPair() }, "faces at each vertex")
        made.faces.flatMap { it.origins + it.name }.distinct().forEach { name ->
            assertEquals(anew.facesCalled(name), made.facesCalled(name), "faces called $name")
            assertEquals(anew.facesAnswering(name), made.facesAnswering(name), "faces answering $name")
        }
    }

    @Test
    fun aBlendCarriesItsLookupsAsMadeAnew() {
        val body = warmed(boxes(BOXES))
        val one = Blends.fillet(body, body.edgesOf(1, "top" to "side0"), RADIUS, "f").orThrow()
        assertCarriedAsMade(one)
        val corner = Blends.fillet(body, body.edgesOf(2, "top" to "side0", "top" to "side1", "side0" to "side1"), RADIUS, "g").orThrow()
        assertCarriedAsMade(corner)
        val chamfered = Blends.chamfer(body, body.edgesOf(3, "bottom" to "side2"), RADIUS, "c").orThrow()
        assertCarriedAsMade(chamfered)
        // Carried again from a body carried itself.
        val again = Blends.fillet(warmed(corner), corner.edgesOf(4, "top" to "side3", "bottom" to "side3"), RADIUS, "h").orThrow()
        assertCarriedAsMade(again)
    }

    @Test
    fun carryingCostsTheFacesChangedNotTheSolid() {
        val entries = listOf(FEW, MANY).map { count ->
            val body = warmed(boxes(count))
            val edges = body.edgesOf(0, "bottom" to "side2", "bottom" to "side3")
            // The first blend makes the solid's own lookups ready to carry; it is made once for the solid.
            Blends.fillet(body, edges, RADIUS, "f").orThrow()
            val before = TrieWork.entries
            Blends.fillet(body, edges, RADIUS, "f").orThrow()
            TrieWork.entries - before
        }
        assertTrue(entries[0] > 0, "the lookups were carried")
        assertEquals(entries[0], entries[1], "entries put or taken carrying a blend of two edges among $FEW and $MANY boxes")
    }

    private companion object {
        const val ROW = 40
        const val SPACING = 20.0
        const val SIDE = 10.0
        const val RADIUS = 1.0
        const val BOXES = 6
        const val FEW = 17
        const val MANY = 1700
    }
}
