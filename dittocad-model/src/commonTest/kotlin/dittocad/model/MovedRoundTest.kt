package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.pressingOrPulling
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MovedRoundTest {
    private val height = 8.0
    private val size = 10.0
    private val start = 1.5
    private val stock = Solids.box(Vec3(size, size, height), "block", Frame.WORLD).orThrow()
    private val edge = Blends.edgesBetween(stock, FaceName("block.side0"), FaceName("block.side1"))
    private val block = Blends.fillet(stock, edge, start, "round").orThrow()
    private val step = StepExport.write("block", listOf(StepSolid("block", block)), "")
    private val part = StepDocuments.read(step, "block.step", asDocument = false).document.parts.single()
    private val evaluator = Evaluator()

    private fun moved(radius: Double): Part {
        val before = evaluator.evaluate(part).bodies.values.single().laidOut()
        val picked = before.faces.single { it.surface is Cylinder }
        val by = (start - radius) * (sqrt(2.0) - 1.0)
        return part.pressingOrPulling(picked.name, "$by mm").first
    }

    private fun check(part: Part, radius: Double) {
        val after = evaluator.evaluate(part)
        assertTrue(after.problems.isEmpty(), "${after.problems}")
        val made = after.bodies.values.single().laidOut()
        assertTrue(BodyCheck.findings(made).isEmpty())
        val fit = Tolerance.DEFAULT.linear
        assertEquals(radius, made.faces.mapNotNull { it.surface as? Cylinder }.single().radius, fit)
        val corner = (1 - PI / 4) * radius * radius
        assertEquals(height * (size * size - corner), MassProperties.of(made).volume, fit)
    }

    @Test
    fun aSingleImportedRoundCanGrowAndShrink() {
        check(moved(2.0), 2.0)
        check(moved(0.5), 0.5)
    }

    @Test
    fun anExplicitRadiusTakesPrecedence() {
        val changed = moved(2.0)
        val row = changed.features.single { it.definition is BlendFeature }
        val revised = changed.updating(row.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = "1 mm")) }
        check(revised, 1.0)
    }
}
