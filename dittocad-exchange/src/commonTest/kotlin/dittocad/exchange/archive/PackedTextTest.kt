package dittocad.exchange.archive

import dittocad.exchange.step.NIST_FTC_11
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A STEP file's text kept in memory as it was read is held packed, and given back exactly: the RC buggy's solids held
 * 37 MB of text (2026-12-01).
 */
class PackedTextTest {
    private val texts = listOf(
        "",
        "a",
        "abc",
        "abcd",
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        "abcabcabcabcabcabcabcabcabcabcx",
        "Café ° µm ∅ 直径 😀 Café ° µm ∅ 直径 😀",
        "#1=CARTESIAN_POINT('',(0.,0.,0.));\n#2=CARTESIAN_POINT('',(0.,0.,1.));\n",
        NIST_FTC_11,
        NIST_FTC_11.repeat(3),
        (0 until 5000).joinToString(",") { "#$it=(${it * 7919 % 1013})" },
    )

    @Test
    fun aTextIsGivenBackExactly() {
        texts.forEach { text ->
            val packed = PackedText.of(text)
            assertEquals(text, packed.text())
            assertEquals(text.length, packed.characters)
            assertEquals(text.isEmpty(), packed.isEmpty)
        }
    }

    @Test
    fun equalTextsAreEqualAndHashAsTheTextDoes() {
        texts.forEach { text ->
            assertEquals(PackedText.of(text), PackedText.of(text))
            assertEquals(text.hashCode(), PackedText.of(text).hashCode())
        }
        assertNotEquals(PackedText.of("#1=A;"), PackedText.of("#1=B;"))
    }

    @Test
    fun aSolidsStepTextIsHeldInLessThanHalfItsBytes() {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "F1").orThrow()
        val rounded = Blends.fillet(box, box.edges, 3.0, "F2").orThrow()
        val text = StepExport.write("block", listOf(StepSolid("block", rounded)), "")
        val packed = PackedText.of(text)
        val bytes = text.encodeToByteArray().size
        assertEquals(text, packed.text())
        assertTrue(packed.heldBytes * 2 < bytes, "${packed.heldBytes} bytes held for $bytes")
    }

    /**
     * Packing reads each character a few times at most: once as the runs roll on, and once more where it is written as it
     * is or twice where it is matched with what came before. Reading four for each run and four for the one it matched,
     * it read each about five times.
     */
    @Test
    fun packingReadsEachCharacterAboutOnce() {
        val text = NIST_FTC_11.repeat(3)
        val reads = PackedText.reads(text)
        assertTrue(reads <= text.length * 3, "$reads characters read packing ${text.length}")
    }

    @Test
    fun everyUseOfASolidHoldsItsOnePackedText() {
        val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
        val placings = (0 until PLACINGS).map { Frame(Vec3(50.0 * it, 0.0, 0.0), Vec3.X, Vec3.Y) }
        val text = StepExport.writeAssembly("stand", listOf(StepPart("Block", listOf(StepSolid("block", block)), placings)), "")
        val uses = StepSplit.of(text, "stand")
        assertEquals(PLACINGS, uses.size)
        uses.forEach { assertSame(uses.first().packed, it.packed, "each use packs the solid's text again") }
        assertEquals(uses.first().step, uses.first().packed.text())
    }

    private companion object {
        const val PLACINGS = 3
    }
}
