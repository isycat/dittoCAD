package dittocad.exchange.step

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SIDE = 10.0
private const val EXACT = 1e-9

/**
 * A block written with some of its faces turned against the rest, each using its edges the way its neighbours do. A
 * public parts library's cup is written so: its two rim rounds face out of the wall and its other 127 faces into it,
 * and it was read inside out, with four edges used twice in one direction and every cut of it refused. However many
 * of the faces are turned, the block is read with all of them facing out of it.
 */
class FacesAgainstTheRestTest {
    private val written = StepExport.write("block", listOf(StepSolid("block", Solids.box(Vec3(SIDE, SIDE, SIDE), "block").orThrow())), DATE)

    /** [text] with those of its shell's faces that [turn] picks by their place turned, each with its bounds. */
    private fun withFacesTurned(text: String, turn: (Int) -> Boolean): String {
        val entities = Regex("""#(\d+)=([A-Z_]+)\((.*)\);""").findAll(text)
            .associate { it.groupValues[1] to (it.groupValues[2] to it.groupValues[3]) }
        val references = { of: String -> Regex("""#(\d+)""").findAll(of).map { it.groupValues[1] }.toList() }
        val faces = references(entities.values.single { it.first == "CLOSED_SHELL" }.second).filterIndexed { at, _ -> turn(at) }
        val bounds = faces.flatMap { face -> references(entities.getValue(face).second.substringBeforeLast("),")) }
        val flip = { line: String -> line.replace(Regex("""\.(T|F)\.\);$""")) { if (it.groupValues[1] == "T") ".F.);" else ".T.);" } }
        return text.lines().joinToString("\n") { line ->
            if (Regex("""^#(\d+)=""").find(line)?.groupValues?.get(1) in faces + bounds) flip(line) else line
        }
    }

    private fun assertSound(text: String, what: String) {
        assertTrue(text != written, "$what: no face was turned")
        val read = StepImport.read(text).single()
        assertEquals(emptyList(), read.findings.map { it.message }, "$what: the block is read with findings")
        assertEquals(emptyList(), BodyCheck.findings(read.body).map { it.message }, "$what: the block is not sound")
        val volume = SIDE * SIDE * SIDE
        val holds = read.body.properties.volume
        assertTrue(abs(holds - volume) <= volume * EXACT, "$what: the block holds $holds, not $volume")
    }

    @Test
    fun oneFaceWrittenAgainstTheRestIsReadFacingOut() = assertSound(withFacesTurned(written) { it == 0 }, "one face turned")

    @Test
    fun allButTwoFacesWrittenAgainstThemAreReadFacingOut() = assertSound(withFacesTurned(written) { it > 1 }, "all but two turned")

    private companion object {
        const val DATE = "2026-11-16T00:00:00"
    }
}
