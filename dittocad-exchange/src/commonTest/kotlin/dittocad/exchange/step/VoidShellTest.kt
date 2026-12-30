package dittocad.exchange.step

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val OUTER = 10.0
private const val INNER = 4.0
private const val EXACT = 1e-9

/**
 * A block with a hollow inside, written as a solid with a void. STEP writes a void's shell facing out of the void and
 * turned by its flag; some writers write the shell facing into the void already and turn it all the same. A public
 * profile's foot came in so with its void facing out, and every cut of it was a shell inside out. Read either way the
 * void faces in, and the block is sound with the hollow taken out.
 */
class VoidShellTest {
    private val hollow = Booleans.subtract(
        Solids.box(Vec3(OUTER, OUTER, OUTER), "block").orThrow(),
        Solids.box(Vec3(INNER, INNER, INNER), "hollow", Frame(Vec3(1.0, 1.0, 1.0) * ((OUTER - INNER) / 2), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()

    private val written = StepExport.write("hollow", listOf(StepSolid("hollow", hollow)), "2026-11-16T00:00:00")

    /** [written] with its void's shell facing into the void, as some writers write it, every face and bound of it turned. */
    private fun voidFacingIn(text: String): String {
        val entities = Regex("""#(\d+)=([A-Z_]+)\((.*)\);""").findAll(text).associate {
            it.groupValues[1] to
                (it.groupValues[2] to it.groupValues[3])
        }
        val around = entities.values.single {
            it.first == "ORIENTED_CLOSED_SHELL"
        }.second.let { Regex("""#(\d+)""").find(it)!!.groupValues[1] }
        val faces = Regex("""#(\d+)""").findAll(entities.getValue(around).second).map { it.groupValues[1] }.toList()
        val bounds = faces.flatMap { face ->
            Regex("""#(\d+)""").findAll(entities.getValue(face).second.substringBeforeLast("),")).map { it.groupValues[1] }
        }
        val flip = { line: String -> line.replace(Regex("""\.(T|F)\.\);$""")) { if (it.groupValues[1] == "T") ".F.);" else ".T.);" } }
        return text.lines().joinToString("\n") { line ->
            val id = Regex("""^#(\d+)=""").find(line)?.groupValues?.get(1)
            if (id in faces || id in bounds) flip(line) else line
        }
    }

    private fun assertSound(text: String, what: String) {
        val body = StepImport.read(text).single().body
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message }, "$what: the block is not sound")
        val volume = OUTER * OUTER * OUTER - INNER * INNER * INNER
        assertTrue(abs(body.properties.volume - volume) <= volume * EXACT, "$what: the block holds ${body.properties.volume}, not $volume")
    }

    @Test
    fun aVoidWrittenFacingOutOfItIsRead() = assertSound(written, "as STEP writes it")

    @Test
    fun aVoidWrittenFacingIntoItAndTurnedIsRead() {
        val turned = voidFacingIn(written)
        assertTrue(turned != written, "the void's faces were not turned")
        assertSound(turned, "facing into the void")
    }

    @Test
    fun theFacesOfAVoidAFileLeftUnnamedAreNamedApartFromTheOuterShells() {
        val unnamed = written.replace(Regex("""ADVANCED_FACE\('[^']*'"""), "ADVANCED_FACE(''")
        val names = StepImport.read(unnamed).single().body.faces.map { it.name }
        assertEquals(12, names.size, "the block's six faces and the hollow's six")
        assertEquals(names.size, names.toSet().size, "each face is named apart from the rest: $names")
    }
}
