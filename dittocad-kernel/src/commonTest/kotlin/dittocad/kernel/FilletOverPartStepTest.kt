package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A block's top edge rounded where, along part of it only, the wall below falls less far than the fillet reaches down
 * it before a ledge stands out from it, as a step along a plate's slot. Beside the ledge the fillet is whole; over it the
 * fillet keeps its surface and ends on the ledge's top, as other modellers' keep-surface does, and cuts no notch into it.
 */
class FilletOverPartStepTest {
    @Test
    fun overAShortWallTheFilletEndsOnTheLedgeAndRunsOnWholeBeside() {
        val made = sharp().let { Blends.fillet(it, listOf(topEdge(it)), RADIUS, "f") }.orThrow()
        val whole = RADIUS * RADIUS * (1 - PI / 4)
        val expected = volume() - whole * (LENGTH - LEDGE_LENGTH) - overLedge() * LEDGE_LENGTH
        assertEquals(expected, checkedProperties(made).volume, VOLUME * expected, "whole beside the ledge, cut off at its top over it")
    }

    /** The section the fillet takes off above the ledge's top: between the wall, the top and its arc, above the ledge. */
    private fun overLedge(): Double {
        val below = HEIGHT - RADIUS
        val (low, high) = (HEIGHT - DROP - below) to RADIUS
        val swept = { u: Double -> u / 2 * sqrt(RADIUS * RADIUS - u * u) + RADIUS * RADIUS / 2 * asin(u / RADIUS) }
        return RADIUS * (high - low) - (swept(high) - swept(low))
    }

    private fun volume() = LENGTH * DEPTH * HEIGHT + LEDGE_LENGTH * LEDGE_WIDTH * (HEIGHT - DROP)

    /** The block, its wall at y = 0 facing -y, and a ledge [DROP] below its top standing out from the wall along part of it. */
    private fun sharp(): Body {
        val block = box(LENGTH, DEPTH, HEIGHT, Vec3.ZERO, "block")
        val ledge = box(LEDGE_LENGTH, LEDGE_WIDTH, HEIGHT - DROP, Vec3(LEDGE_START, -LEDGE_WIDTH, 0.0), "ledge")
        return Booleans.union(block, ledge).orThrow()
    }

    /** The edge where the top meets the wall. */
    private fun topEdge(body: Body): Edge = body.edges.single { edge ->
        val normals = body.facesOn(edge).mapNotNull { (it.surface as? Plane)?.frame?.z }
        normals.size == 2 && normals.any { it.z * it.z == 1.0 } && normals.any { it.y * it.y == 1.0 } &&
            edge.midpoint.z == HEIGHT && edge.midpoint.y == 0.0
    }

    private companion object {
        const val LENGTH = 40.0
        const val DEPTH = 20.0
        const val HEIGHT = 10.0
        const val LEDGE_START = 10.0
        const val LEDGE_LENGTH = 10.0
        const val LEDGE_WIDTH = 3.0
        const val DROP = 0.8
        const val RADIUS = 1.2
        const val VOLUME = 1e-9
    }
}
