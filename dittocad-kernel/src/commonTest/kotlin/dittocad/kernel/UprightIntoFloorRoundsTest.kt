package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A tray's inside upright filleted after its floor was: the floor's fillets meet in a mitre under the upright and run on
 * round from both walls past its foot (owner report 638, on her shelled part). The upright's fillet fills the corner
 * between the walls on down between the floor's rounds, as far as the hollow inside both goes, and meets their
 * surfaces there; it stopped at the upright's foot in a small flat shelf over that hollow.
 */
class UprightIntoFloorRoundsTest {
    /** A block 60 by 20 by 15 shelled 2 thick open at the top, its floor's four edges inside filleted by [FLOOR]. */
    private val tray: Body = box(60.0, 20.0, 15.0).let { block ->
        val top = block.faces.single { it.bounds.min.z > 14.9 }.name
        val shelled = Shells.shell(block, WALL, setOf(top), "s").orThrow()
        val floor = shelled.faces.single { abs(it.bounds.min.z - WALL) < 1e-9 && abs(it.bounds.max.z - WALL) < 1e-9 }
        Blends.fillet(shelled, floor.edges, FLOOR, "f").orThrow()
    }

    /** The inside upright at x = y = 2, from the floor's rounds up to the rim. */
    private val upright: Edge = tray.edges.single { edge ->
        abs(edge.startVertex.position.z - edge.endVertex.position.z) > 1.0 &&
            listOf(edge.startVertex.position, edge.endVertex.position).all { abs(it.x - WALL) < 1e-9 && abs(it.y - WALL) < 1e-9 }
    }

    @Test
    fun anInsideUprightsFilletRunsOnDownBetweenTheFloorsRounds() {
        val filleted = Blends.fillet(tray, listOf(upright), RADIUS, "g").orThrow()
        val before = checkedProperties(tray).volume
        val after = checkedProperties(filleted).volume
        assertTrue(filleted.faces.none { it.name.value.endsWith(".end") }, "no end face: ${filleted.faces.map { it.name }}")
        val round = filleted.faces.single { it.name.value.startsWith("g[") }
        assertTrue(round.surface is Cylinder, "the fillet is the upright's round: ${round.surface}")
        val foot = WALL + FLOOR
        assertTrue(round.bounds.min.z < foot - 1.0, "the fillet runs on below the rounds' top at $foot: ${round.bounds}")
        // Below the foot no flat face lies across the corner.
        assertTrue(
            filleted.faces.none { face ->
                face.surface is Plane && abs(face.bounds.max.z - foot) < 1e-6 && abs(face.bounds.min.z - foot) < 1e-6
            },
            "a flat shelf at the foot",
        )
        // Down to the foot it adds what a straight fillet does; below it, more, while the hollow between the rounds lasts.
        val straight = (4 - PI) * RADIUS * RADIUS / 4 * (HEIGHT - foot)
        assertTrue(after - before > straight + 1e-3, "the fill added ${after - before}, a straight fillet $straight")
        assertTrue(after - before < straight + RADIUS * RADIUS * FLOOR, "the fill added ${after - before}")
    }

    private companion object {
        const val WALL = 2.0
        const val FLOOR = 3.0
        const val RADIUS = 2.0
        const val HEIGHT = 15.0
    }
}
