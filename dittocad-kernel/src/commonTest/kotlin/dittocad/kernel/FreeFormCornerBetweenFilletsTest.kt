package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FillRim
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.SmoothFill
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Two fillets along a block's top that run on into each other round its rounded upright through a corner a file wrote
 * as a free-form face, which is no fillet itself: resized together, the corner goes back between them at their size.
 *
 * The corner was dropped, its edge left sharp.
 */
class FreeFormCornerBetweenFilletsTest {
    private val block = box(40.0, 30.0, 20.0, Vec3.ZERO, "block")
    private val upright: Body = Blends.fillet(
        block,
        block.edges.filter { it.midpoint.x > 39.9 && it.midpoint.y > 29.9 && abs(it.midpoint.z - 10.0) < NEAR },
        8.0,
        "upright",
    ).orThrow()

    private val rim: List<Edge> = upright.edges.filter { edge ->
        abs(edge.midpoint.z - 20.0) < NEAR && (edge.curve is Circle || edge.midpoint.x > 39.9 || edge.midpoint.y > 29.9)
    }

    /** The rim's fillet with its corner's torus written as a free-form face through the same border. */
    private fun filed(): Body {
        val made = Blends.fillet(upright, rim, 3.0, "f").orThrow()
        val corner = made.faces.single { it.surface is Torus }
        val sides = corner.loops.single().coedges.map { use ->
            val beyond = made.facesOn(use.edge).single { it !== corner }
            FillRim(use.edge.curve, use.startParameter to use.endParameter, normal = beyond::normalAt)
        }
        val patch = checkNotNull(SmoothFill(sides, Tolerance.DEFAULT.linear).surface)
        return carriedBody(made, mapOf(corner to listOf(Face(patch, true, corner.loops, corner.name, corner.origins))), emptyList())
    }

    @Test
    fun theCornerGoesBackBetweenTheFilletsResized() {
        val body = filed()
        val straight = body.faces.filter { it.surface is Cylinder && it.name.value.startsWith("f[") }.map { it.name }.toSet()
        for (radius in listOf(2.4, 4.0)) {
            val exact = Blends.fillet(upright, rim, radius, "f").orThrow()
            // One of the two asked takes the other along: one ball rolled both and the corner, and none is left there otherwise.
            for (asked in listOf(straight, straight.take(1).toSet(), straight.drop(1).toSet())) {
                val made = Rounds.resize(body, asked, radius, alone = true).orThrow()
                assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid at $radius")
                assertEquals(exact.properties.volume, made.properties.volume, CLOSE, "the corner rounded too at $radius")
                assertEquals(exact.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "every face by its name at $radius")
            }
        }
    }

    private companion object {
        const val NEAR = 1e-9
        const val CLOSE = 1e-6
    }
}
