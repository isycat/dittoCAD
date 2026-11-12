package dittocad.code.kotlin

import dittocad.code.ControlOrigin
import dittocad.code.ExactQuantity
import dittocad.code.Size
import dittocad.code.driving
import dittocad.code.exactly
import dittocad.code.parseMaths
import dittocad.numbers.Order
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A size of a code volume set on the model, by typing or dragging, writes the one number of the script that drives it,
 * worked back exactly through what the script computes; the rest of the source stays as written. One mechanism, a
 * test for each way a script may compute a size.
 */
class DrivingTest {
    private val scripts = KotlinScripts()

    private fun exact(text: String, model: Map<String, ExactQuantity> = emptyMap()) =
        assertNotNull(accepted(parseMaths(text)).exactly(model::get), text)

    /**
     * [source] with [size] of `block.box0` set to [to]: the script's new text, after checking that it runs and that the
     * size is now exactly [to].
     */
    private fun set(source: String, size: Size, to: String, model: Map<String, ExactQuantity> = emptyMap()): String {
        val quantities = model.mapValues { it.value.quantity }
        val drive = assertNotNull(accepted(scripts.run(source, quantities)).driving("block.box0", size), "no number drives $size")
        val wanted = exact(to)
        val value = assertNotNull(drive.setting(wanted, model::get), "no number gives $to")
        val written = accepted(scripts.withControl(source, drive.control.id, value))
        val now = assertNotNull(accepted(scripts.run(written, quantities)).driving("block.box0", size)).value(model::get)
        assertEquals(Order.Equal, assertNotNull(now).value.compare(wanted.value), "$written gives ${now.quantity}, not $to")
        return written
    }

    private fun unset(source: String, size: Size, model: Map<String, ExactQuantity> = emptyMap()) =
        assertNull(accepted(scripts.run(source, model.mapValues { it.value.quantity })).driving("block.box0", size))

    @Test
    fun aLiteralIsSetToTheSize() {
        val source = "// the block\nval block by volume(box(40.mm, 30.mm, 20.mm))  // tall enough"
        assertEquals("// the block\nval block by volume(box(40.mm, 30.mm, 25.5.mm))  // tall enough", set(source, Size.HEIGHT, "25.5 mm"))
    }

    @Test
    fun aParameterWrittenThereIsSet() {
        val source = "val size by param(40.mm)\nval block by volume(box(size, 30.mm, 20.mm))"
        assertEquals("val size by param(52.mm)\nval block by volume(box(size, 30.mm, 20.mm))", set(source, Size.WIDTH, "52 mm"))
    }

    @Test
    fun aScaledParameterIsSetToTheSizeOverTheScale() {
        val source = "val size by param(10.mm)\nval block by volume(box(size * 2, size / 4, 3 * size))"
        assertEquals("val size by param(25.mm)\nval block by volume(box(size * 2, size / 4, 3 * size))", set(source, Size.WIDTH, "50 mm"))
        assertEquals("val size by param(20.mm)\nval block by volume(box(size * 2, size / 4, 3 * size))", set(source, Size.DEPTH, "5 mm"))
        assertEquals("val size by param(7.mm)\nval block by volume(box(size * 2, size / 4, 3 * size))", set(source, Size.HEIGHT, "21 mm"))
    }

    @Test
    fun anOffsetParameterIsSetAndTheOffsetStays() {
        val source = "val size by param(10.mm)\nval wall = 2.mm\nval block by volume(box(size + wall * 2, 30.mm - size, 20.mm))"
        assertEquals(
            "val size by param(16.mm)\nval wall = 2.mm\nval block by volume(box(size + wall * 2, 30.mm - size, 20.mm))",
            set(source, Size.WIDTH, "20 mm"),
        )
        assertEquals(
            "val size by param(12.5.mm)\nval wall = 2.mm\nval block by volume(box(size + wall * 2, 30.mm - size, 20.mm))",
            set(source, Size.DEPTH, "17.5 mm"),
        )
    }

    @Test
    fun aNegatedNumberKeepsItsSign() {
        val source = "val drop by param(-10.mm)\nval block by volume(box(20.mm, 20.mm, -drop))"
        assertEquals("val drop by param(-14.mm)\nval block by volume(box(20.mm, 20.mm, -drop))", set(source, Size.HEIGHT, "14 mm"))
    }

    @Test
    fun aParameterDeclaredFromAnotherSetsTheOneItIsWrittenFrom() {
        val source = "val size by param(10.mm)\nval half by param(size / 2)\nval block by volume(box(half, 20.mm, 20.mm))"
        assertEquals(
            "val size by param(30.mm)\nval half by param(size / 2)\nval block by volume(box(half, 20.mm, 20.mm))",
            set(source, Size.WIDTH, "15 mm"),
        )
    }

    @Test
    fun aNumberIsWrittenInItsOwnUnit() {
        val source = "val block by volume(box(1.inch, 20.mm, 20.mm))"
        assertEquals("val block by volume(box(2.inch, 20.mm, 20.mm))", set(source, Size.WIDTH, "50.8 mm"))
        assertEquals("val block by volume(box(0.5.inch, 20.mm, 20.mm))", set(source, Size.WIDTH, "12.7 mm"))
    }

    @Test
    fun theModelsParametersAreReadExactly() {
        val model = mapOf("gap" to exact("0.1 mm"))
        val source = "val block by volume(box(10.mm + gap, 20.mm, 20.mm))"
        assertEquals("val block by volume(box(10.2.mm + gap, 20.mm, 20.mm))", set(source, Size.WIDTH, "10.3 mm", model))
    }

    @Test
    fun aParametersValueComesBeforeAnyOtherNumber() {
        val source = "val size by param(10.mm)\nval block by volume(box(2.mm + size, 20.mm, 20.mm))"
        val drive = assertNotNull(accepted(scripts.run(source, emptyMap())).driving("block.box0", Size.WIDTH))
        assertEquals(ControlOrigin.PARAMETER, drive.control.origin)
        assertEquals("val size by param(13.mm)\nval block by volume(box(2.mm + size, 20.mm, 20.mm))", set(source, Size.WIDTH, "15 mm"))
    }

    @Test
    fun aDivisorIsNeverSet() {
        val source = "val size by param(10.mm)\nval block by volume(box(100.mm * 1.mm / size, 20.mm, 20.mm))"
        val doubled = "val size by param(10.mm)\nval block by volume(box(200.mm * 1.mm / size, 20.mm, 20.mm))"
        assertEquals(doubled, set(source, Size.WIDTH, "20 mm"))
    }

    @Test
    fun aSizeNoNumberGivesExactlyIsNotSet() {
        val source = "val size by param(10.mm)\nval block by volume(box(size * 3, 20.mm, 20.mm))"
        val drive = assertNotNull(accepted(scripts.run(source, emptyMap())).driving("block.box0", Size.WIDTH))
        assertNull(drive.setting(exact("10 mm"), { null }), "a third of 10 mm has no decimal")
        assertNull(drive.setting(exact("10 deg"), { null }), "an angle is no width")
    }

    @Test
    fun aSizeThatFollowsNoNumberInProportionHasNoDrive() {
        unset("val size by param(10.mm)\nval block by volume(box(size * size / 1.mm, 20.mm, 20.mm))", Size.WIDTH)
        unset("val size by param(10.mm)\nval block by volume(box(max(size, 4.mm), 20.mm, 20.mm))", Size.WIDTH)
        unset("val block by volume(box(width * 2, 20.mm, 20.mm))", Size.WIDTH, mapOf("width" to exact("10 mm")))
        unset("val block by volume(box(20.mm, 20.mm, 20.mm))", Size.RADIUS)
    }

    @Test
    fun aDriveIsDirectOnlyWhereTheSizeIsTheNumberAsWritten() {
        val script = accepted(scripts.run("val size by param(10.mm)\nval block by volume(box(size, size * 2, 5.mm))", emptyMap()))
        assertTrue(assertNotNull(script.driving("block.box0", Size.WIDTH)).isDirect)
        assertTrue(!assertNotNull(script.driving("block.box0", Size.DEPTH)).isDirect)
        assertTrue(assertNotNull(script.driving("block.box0", Size.HEIGHT)).isDirect)
    }
}
