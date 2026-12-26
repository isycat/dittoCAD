package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A fillet of the whole floor of a pocket with sharp uprights, larger than the pocket is deep: along each wall the ball
 * rolls on the floor and over the wall's top edge, and the rounds of two walls meet in a mitre up each corner.
 */
class FilletInAShallowSharpPocketTest {
    private val block = box(90.0, 60.0, 24.0, Vec3.ZERO, "block")
    private val pocket: Body = Booleans.subtract(block, box(LONG, BROAD, DEEP + 1.0, Vec3(20.0, 15.0, 24.0 - DEEP), "pocket")).orThrow()

    private fun floor(body: Body): List<Edge> = body.edges.filter { edge ->
        listOf(edge.startVertex.position, edge.endVertex.position).all { abs(it.z - (24.0 - DEEP)) < NEAR }
    }

    /**
     * What stands under the ball: at each distance from the nearest wall as high as the ball's arc is there, and at one
     * distance the places lie on a rectangle that much smaller all round.
     */
    private fun filled(radius: Double): Double {
        val reach = sqrt(DEEP * (2 * radius - DEEP))
        val step = reach / PARTS
        return step * (0 until PARTS).sumOf { i ->
            val off = (i + 0.5) * step
            (radius - sqrt(radius * radius - (reach - off) * (reach - off))) * (2 * (LONG + BROAD) - 8 * off)
        }
    }

    @Test
    fun theRoundsOfTheWallsMeetInAMitreUpEachCorner() {
        for (radius in listOf(4.5, 6.0, 10.0)) {
            val made = Blends.filletMade(pocket, floor(pocket), radius, "fillet").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid at $radius")
            assertEquals(4, made.faces.count { it.name.value.startsWith("fillet") }, "a round along each wall at $radius")
            assertEquals(filled(radius), made.properties.volume - pocket.properties.volume, CLOSE, "volume at $radius")
        }
    }

    private companion object {
        const val LONG = 50.0
        const val BROAD = 30.0
        const val DEEP = 4.0
        const val PARTS = 20_000
        const val NEAR = 1e-9
        const val CLOSE = 1e-3
    }
}
