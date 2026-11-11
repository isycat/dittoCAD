package dittocad.exchange.step

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The colours a STEP file gives its solids and faces read, written and carried through a split, as the file has them (304). */
class StepColoursTest {
    private val box = Solids.box(Vec3(10.0, 20.0, 30.0), "box", Frame.WORLD).orThrow()
    private val red = Colour(200, 30, 40)
    private val teal = Colour(0, 128, 128)

    @Test
    fun aColourIsItsHex() {
        assertEquals("#c81e28", red.hex)
        assertEquals(red, Colour.of("#c81e28"))
        assertEquals(red, Colour.of("C81E28"))
        assertNull(Colour.of("#c81e2"))
        assertNull(Colour.of("#c81e2g"))
    }

    @Test
    fun aSolidsColourAndAFacesComeBack() {
        val top = box.faces.first().name
        val text = StepExport.write("part", listOf(StepSolid("box", box, red, mapOf(top to teal))), "2026-11-11T00:00:00")
        val read = StepImport.read(text).single()
        assertEquals(red, read.colour)
        assertEquals(mapOf(top to teal), read.faceColours)
    }

    @Test
    fun aSolidWithoutAColourHasNone() {
        val read = StepImport.read(StepExport.write("part", listOf(StepSolid("box", box)), "2026-11-11T00:00:00")).single()
        assertNull(read.colour)
        assertEquals(emptyMap(), read.faceColours)
    }

    @Test
    fun eachSolidOfASplitKeepsItsColours() {
        val other = Solids.box(Vec3(5.0, 5.0, 5.0), "small", Frame(Vec3(50.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val text = StepExport.write(
            "part",
            listOf(StepSolid("box", box, red), StepSolid("small", other, teal, mapOf(other.faces.first().name to red))),
            "2026-11-11T00:00:00",
        )
        val colours = StepSplit.of(text, "part").associate { use ->
            val solid = StepImport.read(use.step).single()
            use.name to (solid.colour to solid.faceColours)
        }
        assertEquals(mapOf("box" to (red to emptyMap()), "small" to (teal to mapOf(other.faces.first().name to red))), colours)
    }

    /** An over-riding style, as an assembly recolouring a use writes, wins over the plain one; a named colour reads as its RGB. */
    @Test
    fun anOverridingStyleWinsAndANamedColourIsRead() {
        val text = StepExport.write("part", listOf(StepSolid("box", box, red)), "2026-11-11T00:00:00")
        val file = StepFile.parse(text)
        val styled = file.ofType("STYLED_ITEM").single()
        val item = StepStyles.attributesOf(styled)[2] as StepValue.Reference
        var next = file.entities.keys.max() + 1
        val added = buildString {
            val colour = next++
            appendLine("#$colour=DRAUGHTING_PRE_DEFINED_COLOUR('blue');")
            val fill = next++
            appendLine("#$fill=FILL_AREA_STYLE_COLOUR('',#$colour);")
            val area = next++
            appendLine("#$area=FILL_AREA_STYLE('',(#$fill));")
            val side = next++
            appendLine("#$side=SURFACE_STYLE_FILL_AREA(#$area);")
            val sides = next++
            appendLine("#$sides=SURFACE_SIDE_STYLE('',(#$side));")
            val usage = next++
            appendLine("#$usage=SURFACE_STYLE_USAGE(.BOTH.,#$sides);")
            val assignment = next++
            appendLine("#$assignment=PRESENTATION_STYLE_ASSIGNMENT((#$usage));")
            appendLine("#${next++}=OVER_RIDING_STYLED_ITEM('',(#$assignment),#${item.id},#${styled.id});")
        }
        val read = StepImport.read(text.replace("ENDSEC;\nEND-ISO", "${added}ENDSEC;\nEND-ISO")).single()
        assertEquals(Colour(0, 0, 255), read.colour)
    }

    @Test
    fun aFaceNamedInTheMapIsTheOneColoured() {
        val faces = box.faces.map { it.name }
        val chosen = mapOf(faces[1] to teal, faces[3] to red)
        val read = StepImport.read(
            StepExport.write("part", listOf(StepSolid("box", box, faceColours = chosen)), "2026-11-11T00:00:00"),
        ).single()
        assertEquals(chosen, read.faceColours)
        assertEquals(setOf<FaceName>(), read.faceColours.keys - faces.toSet())
    }
}
