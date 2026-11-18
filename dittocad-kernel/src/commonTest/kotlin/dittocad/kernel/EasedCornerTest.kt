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
 * A top blended by more than the uprights under it are rounded: no ball of the blend's size rolls round an upright.
 * The blend eases down to the upright's radius as it comes to it and ends in the ball that closes over the upright
 * when the blend is just as wide, with no crease anywhere: every edge of the eased stretch is smooth, and what the
 * blend takes runs on from the upright's size as the blend grows past it. Before, the straight blends ran
 * on until they met and cut the upright's rounding in a crease, which left more at a size just over the upright's
 * than at its size.
 */
class EasedCornerTest {
    private val block = box(40.0, 30.0, 20.0)
    private val boxed: Body = Blends.fillet(block, uprights(block), UPRIGHT, "upright").orThrow()

    /** A block with a hole cut half into one side, the hole's two upright edges rounded: the top's blend eases along the hole's rim too. */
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
    fun aBoxsTopFilletEasesDownToItsRoundedCornersWithNoCrease() = assertEasesSmoothly(fillet(boxed, TOP), corners = 4, along = true)

    @Test
    fun aBoxsTopChamferEasesDownToItsRoundedCornersWithNoCrease() = assertEasesSmoothly(chamfer(boxed, TOP), corners = 4, along = false)

    @Test
    fun aTopFilletEasesDownAlongTheRimOfAHalfHole() = assertEasesSmoothly(fillet(bitten, TOP), corners = 2, along = true)

    @Test
    fun aTopChamferEasesDownAlongTheRimOfAHalfHole() = assertEasesSmoothly(chamfer(bitten, TOP), corners = 2, along = false)

    /**
     * A millionth of a mm past the uprights' size the blend takes under 0.0002 mm³ more, at its rate along its edges:
     * the crease the straight blends cut left about 0.05 mm³ more at each corner however little larger the blend was.
     * The ball over the corner stays as it is at the uprights' size, so what the blend takes grows at its straight
     * stretches' rate past it, and at a corner's too under it.
     */
    @Test
    fun whatTheBlendTakesRunsOnPastTheUprightsSize() = listOf(boxed, bitten).forEach { body ->
        listOf(::fillet, ::chamfer).forEach { blend ->
            val (at, past) = listOf(UPRIGHT, UPRIGHT + STEP).map { checkedProperties(blend(body, it)).volume }
            assertTrue(at - past in 0.0..RUNS_ON, "from $at to $past")
        }
    }

    @Test
    fun aLargerBlendTakesMore() = listOf(boxed, bitten).forEach { body ->
        listOf(::fillet, ::chamfer).forEach { blend ->
            val volumes = listOf(1.2, 1.5, 2.0, 3.0).map { checkedProperties(blend(body, it)).volume }
            assertTrue(volumes.zipWithNext().all { (smaller, larger) -> larger < smaller }, "$volumes")
        }
    }

    /**
     * [body] is valid and has an eased stretch either side of each of its [corners]; each meets the blend it leaves and the
     * ball it ends in without a turn, and, [along] its contacts as a fillet's, the faces it touches.
     */
    private fun assertEasesSmoothly(body: Body, corners: Int, along: Boolean) {
        checkedProperties(body)
        val eased = body.faces.filter { face -> (face.surface as? Pipe)?.spine is EasedSpine || face.surface is Ruled }
        assertEquals(2 * corners, eased.size, "eased stretches")
        eased.forEach { face ->
            val edges = face.edges.filter { edge -> along || body.faces.count { edge in it.edges && it.name.value.startsWith("top") } == 2 }
            assertEquals(if (along) 4 else 2, edges.size, "${face.name}'s smooth edges")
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
