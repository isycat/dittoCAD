package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.HeldBlend
import dittocad.model.evaluation.MovedLip
import dittocad.model.evaluation.pressingOrPulling
import dittocad.model.exchange.StepDocuments
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MovedLipTest {
    private val radius = 1.5
    private val old = 0.25
    private val height = 4.0
    private val fit = Tolerance.DEFAULT.linear

    private fun plate(size: Double): Body {
        val rim = Profile.rectangle(12.0, 12.0, Vec2(-6.0, -6.0)).outer
        val y = sqrt(radius * radius - 1.0)
        val start = Vec2(0.0, -y)
        val along = Segment.ArcTo(Vec2(0.0, y), Vec2(1.0, 0.0), true)
        val back = Segment.ArcTo(start, Vec2(-1.0, 0.0), true)
        val opening = ProfileLoop.Path(start, listOf(along, back))
        val profile = Profile(rim, listOf(opening.reversed()))
        val stock = Solids.extrude(profile, Frame.WORLD, height, "plate").orThrow()
        val lips = stock.edges.filter { it.curve is Circle && abs(it.midpoint.z - height) < fit }
        assertEquals(2, lips.size)
        return Blends.fillet(stock, lips, size, "round").orThrow()
    }

    private fun pressed(): Part {
        val step = StepExport.write("plate", listOf(StepSolid("plate", plate(old))), "")
        val part = StepDocuments.read(step, "plate.step", asDocument = false).document.parts.single()
        val base = Evaluator().evaluate(part)
        assertTrue(base.problems.isEmpty())
        val pick = base.bodies.values.single().laidOut().faces.first { it.surface is Torus }.name
        val travel = (old - 1.0) * (sqrt(2.0) - 1.0)
        return part.pressingOrPulling(pick, "$travel mm").first
    }

    private fun checkSize(part: Part, size: Double) {
        val after = Evaluator().evaluate(part)
        assertTrue(after.problems.isEmpty(), "${after.problems}")
        val made = after.bodies.values.single().laidOut()
        assertTrue(BodyCheck.findings(made).isEmpty())
        val tori = made.faces.mapNotNull { it.surface as? Torus }
        assertEquals(2, tori.size)
        tori.forEach { assertEquals(size, it.minor, fit) }
        assertEquals(MassProperties.of(plate(size)).volume, MassProperties.of(made).volume, fit)
    }

    @Test
    fun aMovedLipKeepsItsRadiusUntilTheRowSetsOne() {
        val moved = pressed()
        val row = moved.features.single { it.definition is BlendFeature }
        checkSize(moved, 1.0)
        val set = moved.updating(row.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = "0.5 mm")) }
        checkSize(set, 0.5)
        val driven = moved.withParameter("rim", "0.25 mm").updating(row.id) {
            it.copy(definition = (it.definition as BlendFeature).copy(size = "rim"))
        }
        checkSize(driven, old)
    }

    @Test
    fun onlyTheOriginalChainCanFollowTheMove() {
        val first = FaceName("left")
        val second = FaceName("right")
        val names = setOf(first, second)
        val move = MovedLip(names, 1.0, "0.25 mm")
        val held = HeldBlend(names, 1.0, 1.0, setOf(first) to setOf(second))
        val row = BlendFeature(emptyList(), "0.25 mm")
        fun count(n: Int): Int {
            val filed = names + List(n) { FaceName("other$it") }
            var read = 0
            val from = { name: FaceName -> setOf(name).also { read++ } }
            assertTrue(move.follows(row, held, fit, filed, from))
            return read
        }

        assertEquals(2, count(10))
        assertEquals(2, count(1000))
        assertFalse(move.follows(row, held, fit, setOf(first)) { setOf(it) })
        assertFalse(move.follows(row.copy(size = "rim"), held, fit, names) { setOf(it) })
        assertFalse(move.follows(row, held, fit, names) { setOf(first) })
    }
}
