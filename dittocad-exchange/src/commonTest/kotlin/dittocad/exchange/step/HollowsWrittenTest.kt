package dittocad.exchange.step

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val BLOCK = 10.0
private const val EXACT = 1e-9

/**
 * Every closed hollow of a solid is in the STEP file written of it. A wheel shelled closed came out full: its hollow
 * touched the outside along a few edges, and the one corner asked whether the hollow lay inside was one of those.
 */
class HollowsWrittenTest {
    private fun cube(size: Double, at: Vec3, name: String, x: Vec3 = Vec3.X, y: Vec3 = Vec3.Y) =
        Solids.box(Vec3(size, size, size), name, Frame(at, x, y)).orThrow()

    private fun centred(size: Double, name: String) = cube(size, Vec3(1.0, 1.0, 1.0) * ((BLOCK - size) / 2), name)

    private val block = centred(BLOCK, "block")

    /** [hollow] taken out of this solid by its shell alone, as a hollow that touches the outside is left by a closed shell. */
    private fun Body.hollowed(hollow: Body) = Body(
        faces + hollow.faces.map {
            Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name)
        },
    )

    private fun written(body: Body) = StepExport.write("block", listOf(StepSolid("block", body)), "2026-11-16T00:00:00")

    private fun assertReadBack(body: Body, solids: Int = 1) {
        val read = StepImport.read(written(body)).map { it.body }
        assertEquals(solids, read.size, "solids")
        assertEquals(body.shells.size, read.sumOf { it.shells.size }, "shells")
        assertEquals(body.faces.size, read.sumOf { it.faces.size }, "faces")
        val volume = read.sumOf { it.properties.volume }
        assertTrue(abs(volume - body.properties.volume) <= body.properties.volume * EXACT, "holds $volume, not ${body.properties.volume}")
    }

    @Test
    fun aClosedShellKeepsItsHollow() {
        val shelled = Shells.shell(block, 1.0, emptySet(), "shell").orThrow()
        assertEquals(2, shelled.shells.size)
        assertReadBack(shelled)
    }

    @Test
    fun aBlockKeepsBothItsHollows() {
        val one = Booleans.subtract(block, cube(2.0, Vec3(1.0, 1.0, 1.0), "one")).orThrow()
        assertReadBack(Booleans.subtract(one, cube(3.0, Vec3(5.0, 5.0, 5.0), "two")).orThrow())
    }

    @Test
    fun aHollowThatTouchesTheOutsideAlongAnEdgeIsKept() {
        val slant = 1 / sqrt(2.0)
        val hollow = cube(2.0, Vec3(sqrt(2.0), BLOCK / 2, BLOCK / 2), "hollow", Vec3(slant, slant, 0.0), Vec3(-slant, slant, 0.0))
        // Each of its faces first in turn: whichever corner is asked first, one on the outside among them, it is kept.
        hollow.faces.indices.forEach { first ->
            assertReadBack(block.hollowed(Body(hollow.faces.drop(first) + hollow.faces.take(first))))
        }
    }

    @Test
    fun aHollowInABlockLooseInAHollowIsWrittenOnce() {
        val loose = centred(6.0, "loose").hollowed(centred(2.0, "inner"))
        assertReadBack(Body(block.hollowed(centred(8.0, "room")).faces + loose.faces), solids = 2)
    }

    @Test
    fun aHollowInsideNoWallIsNamedAndNothingIsWritten() {
        val stray = block.hollowed(cube(2.0, Vec3(BLOCK * 2, 0.0, 0.0), "stray"))
        val said = assertFailsWith<StepException> { written(stray) }.message.orEmpty()
        assertTrue("block cannot be written as STEP: its hollow at (2" in said, said)
    }
}
