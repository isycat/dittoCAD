package dittocad.exchange

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

/** A file's text reads as UTF-8 where it is, and as Latin-1 where it is not, as some writers write accented names (336). */
class FileTextTest {
    @Test
    fun utf8ReadsAsUtf8() = assertEquals("Enlèv. mat.", fileText("Enlèv. mat.".encodeToByteArray()))

    @Test
    fun latin1ReadsAsLatin1() {
        val bytes = "Enlèv. Répétition".map { it.code.toByte() }.toByteArray()
        assertEquals("Enlèv. Répétition", fileText(bytes))
    }

    @Test
    fun aSolidNamedInLatin1KeepsItsAccents() {
        val box = Solids.box(Vec3(1.0, 2.0, 3.0), "box", Frame.WORLD).orThrow()
        val text = StepExport.write("part", listOf(StepSolid("only", box)), "2026-11-11T00:00:00")
            .replace("'only'", "'Enlèv. mat.-Extru.2'")
        val latin1 = text.map { it.code.toByte() }.toByteArray()
        assertEquals("Enlèv. mat.-Extru.2", StepImport.read(fileText(latin1)).single().name)
    }
}
