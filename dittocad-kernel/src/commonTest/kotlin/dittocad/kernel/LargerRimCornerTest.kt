package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A top blended by more than the uprights under it are rounded: no ball of the blend's size rolls round an upright. Fillets
 * keep their size up to the corner, and the upright's round rolls on between them
 * ([dittocad.kernel.blend.UprightsUnder]): one face at each corner, smooth to both fillets and to the upright. A chamfer
 * eases down to the upright's radius as it comes to it ([dittocad.kernel.blend.EasedCorner]). What the blend takes runs on from the upright's size as the blend grows past it.
 */
class LargerRimCornerTest {
    private val block = box(40.0, 30.0, 20.0)
    private val boxed: Body = Blends.fillet(block, uprights(block), UPRIGHT, "upright").orThrow()

    /** A block with a hole cut half into one side, the hole's two upright edges rounded: the top's blend runs along the hole's rim too. */
    private val bitten: Body = Booleans.subtract(
        box(40.0, 30.0, 20.0),
        cylinder(5.0, 40.0, Frame.WORLD.copy(origin = Vec3(20.0, 0.0, -10.0))),
    )
        .orThrow()
        .let { cut ->
            Blends.fillet(
                cut,
                uprights(cut).filter {
                    it.curve is Line && abs(it.midpoint.y) < 1e-6 && it.midpoint.x in 10.0..30.0
                },
                UPRIGHT,
                "upright",
            ).orThrow()
        }

    private fun level(body: Body, z: Double): List<Edge> =
        body.edges.filter { edge -> listOf(edge.midpoint, edge.startVertex.position).all { abs(it.z - z) < 1e-6 } }

    private fun uprights(body: Body): List<Edge> = body.edges.filter { abs(it.startVertex.position.z - it.endVertex.position.z) > 1e-6 }

    private fun fillet(body: Body, size: Double) = Blends.fillet(body, level(body, 20.0), size, "top").orThrow()

    private fun chamfer(body: Body, size: Double) = Blends.chamfer(body, level(body, 20.0), size, "top").orThrow()

    @Test
    fun aBoxsTopFilletKeepsItsSizeWithOneFaceAtEachRoundedCorner() = assertOneFaceEach(fillet(boxed, TOP), corners = 4)

    @Test
    fun aBoxsTopChamferEasesDownToItsRoundedCornersWithNoCrease() = assertEasesSmoothly(chamfer(boxed, TOP), corners = 4)

    @Test
    fun aTopFilletKeepsItsSizeAlongTheRimOfAHalfHole() = assertOneFaceEach(fillet(bitten, TOP), corners = 2)

    @Test
    fun aTopChamferEasesDownAlongTheRimOfAHalfHole() = assertEasesSmoothly(chamfer(bitten, TOP), corners = 2)

    /** A millionth of a mm past the uprights' size the blend takes under 0.0002 mm³ more: the corner's face grows out of the ball there. */
    @Test
    fun whatTheBlendTakesRunsOnPastTheUprightsSize() = listOf(boxed, bitten).forEach { body ->
        listOf(::fillet, ::chamfer).forEach { blend ->
            val (at, past) = listOf(UPRIGHT, UPRIGHT + STEP).map { checkedProperties(blend(body, it)).volume }
            assertTrue(at - past in 0.0..RUNS_ON, "from $at to $past")
        }
    }

    /** The uprights' chain, the bottom's fillets and balls of the same size, stays as it was under a larger top. */
    @Test
    fun aLargerTopLeavesTheBottomOfTheSameChainAsItWas() {
        val under = Blends.fillet(boxed, level(boxed, 0.0), UPRIGHT, "bottom").orThrow()
        val taken = { body: Body -> checkedProperties(body).volume - checkedProperties(fillet(body, TOP)).volume }
        assertEquals(taken(boxed), taken(under), 1e-6)
        assertEquals(emptyList(), under.faces.map(Face::name) - fillet(under, TOP).faces.mapTo(HashSet(), Face::name))
    }

    /** A pocket's floor filleted by more than its uprights: the same face at each corner, mirrored. */
    @Test
    fun aPocketsLargerFloorFilletKeepsItsSizeToTheCorners() {
        val pocket = Booleans.subtract(block, box(30.0, 20.0, 12.0, Vec3(5.0, 5.0, 8.0), "cut")).orThrow()
        val inside = uprights(pocket).filter { edge -> pocket.facesOn(edge).all { it.name.value.startsWith("cut") } }
        val rounded = Blends.fillet(pocket, inside, UPRIGHT, "upright").orThrow()
        assertOneFaceEach(Blends.fillet(rounded, level(rounded, 8.0), TOP, "top").orThrow(), corners = 4)
    }

    @Test
    fun aLargerBlendTakesMore() = listOf(boxed, bitten).forEach { body ->
        listOf(::fillet, ::chamfer).forEach { blend ->
            val volumes = listOf(1.2, 1.5, 2.0, 3.0).map { checkedProperties(blend(body, it)).volume }
            assertTrue(volumes.zipWithNext().all { (smaller, larger) -> larger < smaller }, "$volumes")
        }
    }

    /**
     * [body] is valid and nothing in it eases; each of its [corners] has one face between the two blends, running on
     * without a turn over all three of its edges.
     */
    private fun assertOneFaceEach(body: Body, corners: Int) {
        checkedProperties(body)
        assertEquals(emptyList(), body.faces.filter { (it.surface as? Pipe)?.spine is EasedSpine || it.surface is Ruled }.map { it.name })
        val between = body.faces.filter { it.name.value.startsWith("top[top[") }
        assertEquals(corners, between.size, "corner faces of ${body.faces.map { it.name.value }}")
        between.forEach { face ->
            assertEquals(3, face.edges.size, "${face.name}'s edges")
            assertEquals(3, face.edges.count { edge -> runsOn(body, face, edge) }, "${face.name}'s smooth edges")
        }
    }

    private fun runsOn(body: Body, face: Face, edge: Edge): Boolean {
        val other = body.faces.single { it !== face && edge in it.edges }
        return listOf(0.1, 0.5, 0.9).map { edge.curve.point(edge.start + (edge.end - edge.start) * it) }
            .all { p -> (outward(face, p) - outward(other, p)).length < 1e-6 }
    }

    /**
     * [body] is valid and has an eased stretch either side of each of its [corners]; each meets the chamfer it leaves and the
     * cone it ends in without a turn.
     */
    private fun assertEasesSmoothly(body: Body, corners: Int) {
        checkedProperties(body)
        val eased = body.faces.filter { face -> (face.surface as? Pipe)?.spine is EasedSpine || face.surface is Ruled }
        assertEquals(2 * corners, eased.size, "eased stretches")
        eased.forEach { face ->
            val edges = face.edges.filter { edge -> body.faces.count { edge in it.edges && it.name.value.startsWith("top") } == 2 }
            assertEquals(2, edges.size, "${face.name}'s smooth edges")
            edges.forEach { edge ->
                val other = body.faces.single { it !== face && edge in it.edges }
                listOf(0.1, 0.5, 0.9).map { edge.curve.point(edge.start + (edge.end - edge.start) * it) }.forEach { p ->
                    assertNear(outward(face, p), outward(other, p), 1e-6, "${face.name} against ${other.name} at $p:")
                }
            }
        }
    }

    private fun outward(face: Face, p: Vec3): Vec3 = face.surface.normal(face.surface.parameters(p)) * (if (face.forward) 1.0 else -1.0)

    private companion object {
        const val UPRIGHT = 1.0
        const val TOP = 3.0
        const val STEP = 1e-6
        const val RUNS_ON = 2e-4
    }
}
