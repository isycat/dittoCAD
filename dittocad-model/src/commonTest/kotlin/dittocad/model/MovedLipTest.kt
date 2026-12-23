package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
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

        val pieceOne = FaceName("left.piece1")
        val pieceTwo = FaceName("left.piece2")
        val splitHeld = HeldBlend(setOf(pieceOne, pieceTwo, second), 1.0, 1.0, setOf(pieceOne) to setOf(second))
        assertTrue(move.follows(row, splitHeld, fit, names) { if (it == second) setOf(second) else setOf(first) })

        val third = FaceName("corner")
        val extra = FaceName("other")
        val wider = MovedLip(setOf(first, second, third), 1.0, "0.25 mm")
        val partOne = HeldBlend(setOf(first), 1.0, 1.0, setOf(first) to setOf(second))
        val partTwo = HeldBlend(setOf(second, third), 1.0, 1.0, setOf(second) to setOf(third))
        val foreign = HeldBlend(setOf(first, extra), 1.0, 1.0, setOf(first) to setOf(extra))
        fun subsetCount(n: Int): Int {
            val filed = setOf(first, second, third) + List(n) { FaceName("pad$it") }
            var read = 0
            val from = { name: FaceName -> setOf(name).also { read++ } }
            assertTrue(wider.follows(row, partOne, fit, filed, from))
            assertTrue(wider.follows(row, partTwo, fit, filed, from))
            return read
        }

        assertEquals(3, subsetCount(10))
        assertEquals(3, subsetCount(1000))
        assertFalse(wider.follows(row, foreign, fit, setOf(first, second, third, extra)) { setOf(it) })
    }

    @Test
    fun aMovedCornerSphereFollowsAcrossSplitRows() {
        val stock = Solids.extrude(Profile.rectangle(20.0, 20.0), Frame.WORLD, 20.0, "box").orThrow()
        val corner = stock.vertices.first { it.position.x > 1.0 && it.position.y > 1.0 && it.position.z > 1.0 }
        val meeting = stock.edgesEnding(corner)
        assertEquals(3, meeting.size)
        val rounded = Blends.fillet(stock, meeting, 2.0, "corner").orThrow()
        val step = StepExport.write("box", listOf(StepSolid("box", rounded)), "")
        val opened = StepDocuments.read(step, "box.step", asDocument = false).document.parts.single()
        val base = Evaluator().evaluate(opened)
        assertTrue(base.problems.isEmpty(), "${base.problems}")
        val body = base.bodies.values.single().laidOut()
        val ball = body.faces.single { it.surface is Sphere }
        val row = opened.features.single { it.definition is BlendFeature }
        val blend = row.definition as BlendFeature
        assertEquals(3, blend.edges.size)
        val split = opened.updating(row.id) { it.copy(definition = blend.copy(edges = blend.edges.take(1))) }
            .adding("Fillet 2", blend.copy(edges = blend.edges.drop(1))).first

        val moved = split.pressingOrPulling(ball.name, "-0.5 mm").first
        val after = Evaluator().evaluate(moved)
        assertTrue(after.problems.isEmpty(), "${after.problems}")
        val made = after.bodies.values.single().laidOut()
        assertTrue(BodyCheck.findings(made).isEmpty())
        val resizedBall = made.faces.single { it.surface is Sphere }.surface as Sphere
        assertTrue(resizedBall.radius > 2.0 + 0.5, "corner sphere radius grew: ${resizedBall.radius}")
        val cylinders = made.faces.mapNotNull { it.surface as? Cylinder }
        assertEquals(3, cylinders.size)
        cylinders.forEach { assertEquals(resizedBall.radius, it.radius, fit) }
        val expected = Blends.fillet(stock, meeting, resizedBall.radius, "check").orThrow()
        assertEquals(MassProperties.of(expected).volume, MassProperties.of(made).volume, 1e-4)
    }

    /** A box with its upright edge rounded at [size], a slot cut through the round parting it in two. */
    private fun slotted(size: Double): Body {
        val stock = Solids.extrude(Profile.rectangle(20.0, 20.0), Frame.WORLD, 30.0, "box").orThrow()
        val upright = stock.edges.single { it.midpoint.x > 1.0 && it.midpoint.y > 1.0 && abs(it.midpoint.z - 15.0) < fit }
        val level = Frame(Vec3(0.0, 0.0, 12.0), Frame.WORLD.x, Frame.WORLD.y)
        val slot = Solids.extrude(Profile.rectangle(20.0, 20.0, Vec2(12.0, 12.0)), level, 6.0, "slot").orThrow()
        return Booleans.subtract(Blends.fillet(stock, listOf(upright), size, "round").orThrow(), slot).orThrow()
    }

    @Test
    fun bothPiecesOfAPartedFilletFollowTheMoveOfOne() {
        val step = StepExport.write("slotted", listOf(StepSolid("slotted", slotted(2.0))), "")
        val opened = StepDocuments.read(step, "slotted.step", asDocument = false).document.parts.single()
        assertEquals(2, opened.features.count { it.definition is BlendFeature })
        val body = Evaluator().evaluate(opened).bodies.values.single().laidOut()
        body.faces.filter { it.surface is Cylinder }.map { it.name }.also { assertEquals(2, it.size) }.forEach { pick ->
            val moved = opened.pressingOrPulling(pick, "${(2.0 - 3.0) * (sqrt(2.0) - 1.0)} mm").first
            val after = Evaluator().evaluate(moved)
            assertTrue(after.problems.isEmpty(), "${after.problems}")
            val made = after.bodies.values.single().laidOut()
            assertTrue(BodyCheck.findings(made).isEmpty())
            val rounds = made.faces.mapNotNull { it.surface as? Cylinder }
            assertEquals(2, rounds.size)
            rounds.forEach { assertEquals(3.0, it.radius, fit) }
            assertEquals(MassProperties.of(slotted(3.0)).volume, MassProperties.of(made).volume, 1e-6)
        }
    }
}
