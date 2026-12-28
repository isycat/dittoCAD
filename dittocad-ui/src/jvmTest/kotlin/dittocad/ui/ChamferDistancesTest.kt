package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ChamferDistancesTest {
    private val edge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))
    private val blend = BlendFeature(listOf(edge), "3 mm", BlendShape.CHAMFER)

    @Test
    fun switchingEitherWayNeverWritesTheRoundedAngleBack() = uiTest {
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")
        val (part, id) = Part().adding("block", block).first.adding("bevel", blend)
        val session = Session(part, "block")
        session.view.select(Selection.Feature(id))
        setContent { DittoTheme { InspectorContent(session) } }
        fun type(label: String, text: String) {
            val field = onNodeWithTag("$NUMBER_FIELD:$label")
            field.performClick()
            field.performTextReplacement(text)
            field.performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
        }
        type("Second distance", "2")
        val before = session.document
        assertEquals("2 mm", (session.part.feature(id).definition as BlendFeature).second)
        repeat(2) {
            onNodeWithText("Angle").performClick()
            onNodeWithText("Second distance").performClick()
        }
        waitForIdle()
        assertSame(before, session.document)
        onNodeWithText("Angle").performClick()
        type("Angle", "45°")
        assertEquals("3 mm", (session.part.feature(id).definition as BlendFeature).second)
        type("Distance", "4")
        onNodeWithText("Second distance").performClick()
        waitForIdle()
        assertEquals("4 mm", (session.part.feature(id).definition as BlendFeature).second)
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun anAngleScalesTheWholeExpressionAndKeepsReadingItsParameter() {
        val first = blend.copy(size = "lip + 1 mm")
        val sizes = ChamferDistances(first, null, mapOf("lip" to Quantity.length(2.0)))
        assertEquals("45°", sizes.angle)
        val angle = assertIs<FieldCheck.Valid>(sizes.checkAngle("30 deg"))
        val change = sizes.edit(SizeField.ANGLE, angle.definition)
        val result = assertIs<BlendFeature>(first.withNumber(change.number, change.expression))
        assertEquals(first.size, result.size)
        val changed = mapOf("lip" to Quantity.length(5.0))
        assertEquals(6.0 / sqrt(3.0), checkNotNull(quantityOf(result.second, changed, Dimension.LENGTH)).value, 1e-9)
        assertEquals("30°", ChamferDistances(result, null, changed).angle)
        listOf("0", "-1 deg", "90°", "120", "2 mm").forEach { assertIs<FieldCheck.Invalid>(sizes.checkAngle(it)) }
    }

    @Test
    fun readingAndSettingTheAngleOnlyLooksUpTheParametersOfItsDistances() {
        fun reads(count: Int): Int {
            val parameters = (1..count).associate { "p$it" to Quantity.length(it.toDouble()) }
            val scope = object : Map<String, Quantity> by parameters {
                var reads = 0

                override fun get(key: String): Quantity? {
                    assertTrue(key == "p1" || key == "p2")
                    reads++
                    return parameters[key]
                }
            }
            val sizes = ChamferDistances(blend.copy(size = "p1", second = "p2"), null, scope)
            val change = sizes.edit(SizeField.ANGLE, "45 deg")
            assertEquals(1.0, checkNotNull(quantityOf(change.expression, scope, Dimension.LENGTH)).value, 1e-9)
            return scope.reads
        }
        val small = reads(10)
        assertTrue(small > 0)
        assertEquals(small, reads(1000))
    }

    @Test
    fun anIndependentSecondParameterSurvivesAnAngleEditOnAnUnlinkedHalf() {
        val wall = FaceReference("F3.side0")
        val forked = blend.unlinking(wall, "2 mm", "lip")
        val sizes = ChamferDistances(forked, wall, mapOf("lip" to Quantity.length(4.0)))
        val change = sizes.edit(SizeField.ANGLE, "45 deg")
        val result = assertIs<BlendFeature>(forked.withNumber(change.number, change.expression))
        assertEquals("", result.second)
        val changed = mapOf("lip" to Quantity.length(6.0))
        assertEquals(3.0, checkNotNull(quantityOf(result.secondAt(wall), changed, Dimension.LENGTH)).value, 1e-9)
    }
}
