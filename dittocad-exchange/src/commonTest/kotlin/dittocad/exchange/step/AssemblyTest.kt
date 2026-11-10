package dittocad.exchange.step

import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Assemblies: a document of several parts is written as an assembly of products, and an assembly read places every use
 * of every part where its transformations put it, each named by the uses that put it there.
 */
class AssemblyTest {
    private fun box(x: Double, y: Double, z: Double, at: Vec3, name: String) =
        Solids.box(Vec3(x, y, z), name, Frame(at, Vec3.X, Vec3.Y)).orThrow()

    private fun near(a: Vec3, b: Vec3) = a.distanceTo(b) <= 1e-9

    @Test
    fun twoPartsAreAnAssemblyOfTwoProducts() {
        val base = box(40.0, 30.0, 5.0, Vec3.ZERO, "base")
        val post = box(5.0, 5.0, 20.0, Vec3(10.0, 10.0, 5.0), "post")
        val text = StepExport.writeAssembly(
            "stand",
            listOf(StepPart("Base", listOf(StepSolid("base", base))), StepPart("Post", listOf(StepSolid("post", post)))),
            "2026-11-10T00:00:00",
        )
        val file = StepFile.parse(text)
        assertEquals(3, file.ofType("PRODUCT").size, "the assembly and its two parts")
        assertEquals(2, file.ofType("NEXT_ASSEMBLY_USAGE_OCCURRENCE").size)
        val read = StepImport.read(text)
        assertEquals(listOf("Base/base", "Post/post"), read.map { it.name })
        assertEquals(MassProperties.of(base).volume, MassProperties.of(read[0].body).volume)
        assertTrue(
            near(post.bounds.min, read[1].body.bounds.min) && near(post.bounds.max, read[1].body.bounds.max),
            "the post stands where it was",
        )
    }

    /** A part used twice: once where it is, once turned a quarter about z and moved: each use stands where it is put. */
    @Test
    fun eachUseOfAPartStandsWhereItsTransformationPutsIt() {
        val block = box(10.0, 4.0, 2.0, Vec3.ZERO, "block")
        val turned = Frame(Vec3(50.0, 0.0, 0.0), Vec3.Y, -Vec3.X)
        val text = StepExport.writeAssembly(
            "row",
            listOf(StepPart("Block", listOf(StepSolid("block", block)), listOf(Frame.WORLD, turned))),
            "2026-11-10T00:00:00",
        )
        val read = StepImport.read(text)
        assertEquals(listOf("Block/block", "Block 2/block"), read.map { it.name })
        assertEquals(block.bounds.min, read[0].body.bounds.min, "the first use as it is")
        val expected: Body = block.transformed(
            Transform(Vec3(0.0, -1.0, 0.0), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 0.0, 1.0), Vec3(50.0, 0.0, 0.0)),
        )
        assertTrue(
            near(expected.bounds.min, read[1].body.bounds.min) && near(expected.bounds.max, read[1].body.bounds.max),
            "the second turned and moved: ${read[1].body.bounds} against ${expected.bounds}",
        )
        assertEquals(emptyList(), read[1].findings)
        val (once, twice) = MassProperties.of(block).volume to MassProperties.of(read[1].body).volume
        assertTrue(kotlin.math.abs(once - twice) <= 1e-12 * once)
    }
}
