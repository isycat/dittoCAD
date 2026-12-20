package dittocad.exchange.step

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A nested assembly as many files write one: each product's shape a plain SHAPE_REPRESENTATION, related to the solid's
 * ADVANCED_BREP_SHAPE_REPRESENTATION by a SHAPE_REPRESENTATION_RELATIONSHIP of its own, and each use placed by a
 * transformation between placements in the two shapes. A part used by a sub-assembly that the top assembly uses twice
 * stands twice, each where the two placings composed put it (the wabeco file, regression case 356).
 */
class NestedAssemblyTest {
    private val box = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()

    /** Entities appended after a file's own, numbered on from [next]. */
    private class Appended(var next: Int) {
        val text = StringBuilder()

        fun add(entity: String): String = "#${next++}".also { text.appendLine("$it=$entity;") }

        fun point(p: Vec3) = add("CARTESIAN_POINT('',(${StepWriter.real(p.x)},${StepWriter.real(p.y)},${StepWriter.real(p.z)}))")

        fun direction(v: Vec3) = add("DIRECTION('',(${StepWriter.real(v.x)},${StepWriter.real(v.y)},${StepWriter.real(v.z)}))")

        fun placement(frame: Frame) = add("AXIS2_PLACEMENT_3D('',${point(frame.origin)},${direction(frame.z)},${direction(frame.x)})")
    }

    /** The part's own placement in the sub-assembly, and the sub-assembly's two in the top one. */
    private val inSub = Frame(Vec3(100.0, 0.0, 0.0), Vec3.Y, -Vec3.X)
    private val subUses = listOf(Frame(Vec3(0.0, 0.0, 20.0), Vec3.X, Vec3.Y), Frame(Vec3(0.0, 50.0, 0.0), Vec3.X, Vec3.Z))

    private fun relatedShapes(solid: StepSolid = StepSolid("block", box)): String {
        val base = StepExport.write("block", listOf(solid), "2026-11-12T00:00:00")
        val file = StepFile.parse(base)
        val brep = file.ofType("ADVANCED_BREP_SHAPE_REPRESENTATION").single()
        val context = (brep.attributes()[2] as StepValue.Reference).id
        val definitionLink = file.ofType("SHAPE_DEFINITION_REPRESENTATION").single()
        val partDefinition = "#${file.ofType("PRODUCT_DEFINITION").single().id}"
        val productContext = "#${file.ofType("PRODUCT_CONTEXT").single().id}"
        val definitionContext = "#${file.ofType("PRODUCT_DEFINITION_CONTEXT").single().id}"
        val more = Appended(file.entities.keys.max() + 1)
        // The part's shape, as such files write it: a plain representation, related to the solid's by a relationship.
        val partShape = more.add("SHAPE_REPRESENTATION('block',(${more.placement(Frame.WORLD)}),#$context)")
        more.add("SHAPE_REPRESENTATION_RELATIONSHIP('','',$partShape,#${brep.id})")
        fun product(name: String): Pair<String, String> {
            val product = more.add("PRODUCT('$name','$name','',($productContext))")
            val formation = more.add("PRODUCT_DEFINITION_FORMATION('','',$product)")
            val definition = more.add("PRODUCT_DEFINITION('design','',$formation,$definitionContext)")
            val shape = more.add("PRODUCT_DEFINITION_SHAPE('','',$definition)")
            val representation = more.add("SHAPE_REPRESENTATION('$name',(${more.placement(Frame.WORLD)}),#$context)")
            more.add("SHAPE_DEFINITION_REPRESENTATION($shape,$representation)")
            return definition to representation
        }
        fun use(assembly: Pair<String, String>, part: Pair<String, String>, at: Frame, id: String) {
            val usage = more.add("NEXT_ASSEMBLY_USAGE_OCCURRENCE('$id',' ',' ',${assembly.first},${part.first},\$)")
            val usageShape = more.add("PRODUCT_DEFINITION_SHAPE('','',$usage)")
            val placing = more.add("ITEM_DEFINED_TRANSFORMATION('','',${more.placement(Frame.WORLD)},${more.placement(at)})")
            val relation = more.add(
                "(REPRESENTATION_RELATIONSHIP('','',${part.second},${assembly.second})" +
                    "REPRESENTATION_RELATIONSHIP_WITH_TRANSFORMATION($placing)SHAPE_REPRESENTATION_RELATIONSHIP())",
            )
            more.add("CONTEXT_DEPENDENT_SHAPE_REPRESENTATION($relation,$usageShape)")
        }
        val sub = product("sub")
        val top = product("top")
        val part = partDefinition to partShape
        use(sub, part, inSub, "NAUO1")
        subUses.forEachIndexed { index, at -> use(top, sub, at, "NAUO${index + 2}") }
        // The part's definition's shape is the plain representation, not the solid's.
        val linked = base.replace(file.source(definitionLink), file.source(definitionLink).replace("#${brep.id})", "$partShape)"))
        check(linked != base)
        return linked.replace("ENDSEC;\nEND-ISO", "${more.text}ENDSEC;\nEND-ISO")
    }

    private fun placing(frame: Frame) = Transform(
        Vec3(frame.x.x, frame.y.x, frame.z.x),
        Vec3(frame.x.y, frame.y.y, frame.z.y),
        Vec3(frame.x.z, frame.y.z, frame.z.z),
        frame.origin,
    )

    @Test
    fun aPartOfASubAssemblyUsedTwiceStandsWhereBothPlacingsPutIt() {
        val read = StepImport.read(relatedShapes())
        assertEquals(2, read.size, read.map { it.name }.toString())
        val expected = subUses.map { at -> box.transformed(placing(at) after placing(inSub)).bounds }
        val got = read.map { it.body.bounds }
        expected.zip(got) { want, have ->
            assertTrue(want.min.distanceTo(have.min) < 1e-9 && want.max.distanceTo(have.max) < 1e-9, "expected $want, read $have")
        }
    }

    @Test
    fun theSplitPlacesEachUseAsTheWholeFileReadsIt() {
        val text = relatedShapes()
        val whole = StepImport.read(text).map { it.body.bounds }
        val split = StepSplit.of(text, "assembly").map { use ->
            StepImport.read(use.step).single().body.transformed(use.placing).bounds
        }
        assertEquals(2, split.size)
        whole.zip(split) { a, b -> assertTrue(a.min.distanceTo(b.min) < 1e-9 && a.max.distanceTo(b.max) < 1e-9, "$a and $b") }
    }

    /** Some writers name every use "NAUO1" and on: a use the file gives no name of its own is named after the part it uses (355). */
    @Test
    fun aUseWithoutANameIsNamedAfterItsPart() {
        val text = relatedShapes()
        assertEquals(listOf("block", "block 2"), StepSplit.of(text, "assembly").map { it.name })
        assertTrue(StepImport.read(text).none { "NAUO" in it.name }, StepImport.read(text).map { it.name }.toString())
    }

    @Test
    fun eachUseOfASubAssemblyIsWithinItsOwnUse() {
        val uses = StepSplit.of(relatedShapes(), "file")
        assertEquals(2, uses.size)
        assertEquals(listOf(listOf("sub"), listOf("sub")), uses.map { use -> use.within.map { it.name } })
        assertEquals(2, uses.map { it.within.single().key }.toSet().size, "the two uses of the sub-assembly are told apart")
    }

    /** A coloured solid used through a sub-assembly keeps its colour and its face's at every use, whole or split (report 482). */
    @Test
    fun aColouredSolidKeepsItsColoursThroughTheSubAssembly() {
        val red = Colour(200, 30, 40)
        val teal = Colour(0, 128, 128)
        val top = box.faces.first().name
        val text = relatedShapes(StepSolid("block", box, red, mapOf(top to teal)))
        val whole = StepImport.read(text)
        assertEquals(2, whole.size)
        assertEquals(listOf(red, red), whole.map { it.colour })
        assertEquals(listOf(mapOf(top to teal), mapOf(top to teal)), whole.map { it.faceColours })
        val split = StepSplit.of(text, "assembly").map { use -> StepImport.read(use.step).single() }
        assertEquals(listOf(red, red), split.map { it.colour })
        assertEquals(listOf(mapOf(top to teal), mapOf(top to teal)), split.map { it.faceColours })
    }
}
