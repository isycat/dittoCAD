package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer cut or filled as a wedge leaves only the wedge's bevel in the part: where an end or a side of the wedge would
 * stay standing beside it, the chamfer is made another way or refused.
 */
class ChamferToolWallsTest {
    /** A block with a step whose side turns by a little over a degree, half way along: each part of its foot ends beside the other. */
    @Test
    fun aChamferAlongPartOfAStepsFootEndsWithoutACap() {
        val step = listOf(Vec2(5.0, 5.0), Vec2(12.0, 5.0), Vec2(12.4, 6.0), Vec2(15.0, 12.0), Vec2(6.0, 11.0))
        assertNoWalls(Booleans.union(plate(), prism(step, 7.0, "step")).orThrow())
    }

    /** A pin through the edge of a step lower than the chamfer is wide: its foot on the plate ends at the step. */
    @Test
    fun aChamferRoundAPinEndsWithoutACapAtALowStep() {
        val step = listOf(Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(20.0, 9.0), Vec2(0.0, 9.0))
        val stepped = Booleans.union(plate(), prism(step, PLATE + 0.3, "step")).orThrow()
        val pin = Solids.extrude(Profile.circle(4.0, Vec2(10.0, 10.0)), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 8.0, "pin").orThrow()
        assertNoWalls(Booleans.union(stepped, pin).orThrow())
    }

    /** The bevel is the wedge's first side, whichever way round its outline was drawn. */
    @Test
    fun aChamferOfABlocksEdgeKeepsItsBevel() {
        val block = plate()
        block.edges.forEach { edge ->
            val made = Blends.chamfer(block, listOf(edge), SMALL, NAME).orThrow()
            assertEquals(1, made.faces.count { it !in block.faces && it.surface !in block.faces.map(Face::surface) })
            assertTrue(walls(made).isEmpty())
        }
    }

    private fun assertNoWalls(body: Body) {
        val sizes = listOf(SMALL, LARGE)
        val made = sizes.flatMap { size -> body.edges.map { it to Blends.chamfer(body, listOf(it), size, NAME) } }
        assertTrue(made.count { it.second is Outcome.Done } > body.edges.size / 2, "most edges are chamfered")
        made.forEach { (edge, chamfered) ->
            assertEquals(emptyList(), (chamfered as? Outcome.Done)?.let { walls(it.value) }.orEmpty(), "the edge at ${edge.midpoint}")
        }
    }

    private fun walls(made: Body): List<String> = made.faces.filter { face -> face.origins.all { TOOL_WALL.matches(it.value) } }
        .map { it.name.value }

    private fun plate(): Body = prism(listOf(Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(20.0, 20.0), Vec2(0.0, 20.0)), PLATE, "plate")

    private fun prism(outline: List<Vec2>, high: Double, name: String): Body =
        Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), high, name).orThrow()

    private companion object {
        const val PLATE = 5.0
        const val SMALL = 0.5
        const val LARGE = 1.5
        const val NAME = "bevel"
        val TOOL_WALL = Regex("bevel\\.chamfer\\.(low|high|bottom|top|start|end|side[12]).*")
    }
}
