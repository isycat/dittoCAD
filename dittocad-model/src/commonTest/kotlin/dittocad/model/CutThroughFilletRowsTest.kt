package dittocad.model

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.edgeReferenceOn
import dittocad.model.evaluation.makerOf
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CutThroughFilletRowsTest {
    private val top = FaceName("F1.top")
    private val sides = (0..3).map { FaceName("F1.side$it") }

    private fun Evaluator.solid(part: Part): Body {
        val result = evaluate(part)
        assertEquals(emptyList(), result.problems)
        return result.solids.values.single().also { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun rim(evaluator: Evaluator): Part {
        val base = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")
        return sides.foldIndexed(Part().adding("block", base).first) { index, part, side ->
            val body = evaluator.solid(part)
            val pick = assertNotNull(edgeReferenceOn(body, Blends.edgesBetween(body, side, top).single()))
            part.adding("round $index", BlendFeature(listOf(pick), "2 mm")).first
        }
    }

    private fun checkCorners(part: Part, body: Body) {
        val rows = part.features.filter { it.definition is BlendFeature }.map { it.id }
        val rounds = body.faces.filter { it.surface is Cylinder && makerOf(it.name) in rows }.toSet()
        sides.forEach { side -> assertEquals(emptyList(), Blends.edgesBetween(body, side, top), "sharp edge at $side") }
        rows.forEachIndexed { index, row ->
            val own = rounds.filter { makerOf(it.name) == row }
            assertTrue(own.isNotEmpty(), "missing round for $row")
            val beside = own.flatMap(body::facesBeside).filter { it in rounds }.map { makerOf(it.name) }.toSet() - row
            val previous = rows[(index + rows.lastIndex) % rows.size]
            val next = rows[(index + 1) % rows.size]
            assertEquals(setOf(previous, next), beside, "both corners of $row")
            own.forEach { assertEquals(2.0, (it.surface as Cylinder).radius, 1e-9) }
        }
    }

    private fun throughRim(profile: ProfileDefinition, x: String, y: String): Body {
        val evaluator = Evaluator()
        val rounded = rim(evaluator)
        checkCorners(rounded, evaluator.solid(rounded))
        val tool = ExtrudeFeature(profile, "-30 mm", origin = listOf(x, y, "25 mm"), operation = Operation.Cut())
        val (withTool, id) = rounded.adding("notch", tool)
        val cut = withTool.updating(id) { it.copy(apart = true) }
        val body = evaluator.solid(cut)
        checkCorners(cut, body)
        val rebuilt = Evaluator().solid(cut)
        checkCorners(cut, rebuilt)
        assertEquals(body.properties.volume, rebuilt.properties.volume, 1e-6)
        return body
    }

    @Test
    fun aBlockAcrossOneOfFourSeparateFilletsLeavesAllFourCornersRounded() {
        val body = throughRim(ProfileDefinition.Rectangle("10 mm", "10 mm"), "15 mm", "-5 mm")
        val section = 4.0 - PI
        // At each corner the two strips overlap by the square of the inset at each height.
        val corner = 8.0 * (5.0 / 3.0 - PI / 2.0)
        val stock = (40.0 * 40.0 - 10.0 * 5.0) * 20.0
        assertEquals(stock - (4 * 40.0 - 10.0) * section + 4 * corner, body.properties.volume, 1e-6)
    }

    @Test
    fun aHoleAcrossOneOfFourSeparateFilletsLeavesAllFourCornersRounded() {
        val body = throughRim(ProfileDefinition.Circle("5 mm"), "20 mm", "0 mm")
        val before = 40 * 40 * 20 - 160 * (4 - PI) + 32 * (5.0 / 3.0 - PI / 2.0)
        val area = PI * 5 * 5 / 2
        val removed = before - body.properties.volume
        assertTrue(removed > 18 * area && removed < 20 * area, "half bore removed $removed")
    }
}
