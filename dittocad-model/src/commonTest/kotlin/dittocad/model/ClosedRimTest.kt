package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.MovedEdge
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.locatingFace
import dittocad.model.evaluation.ClosedRim
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.RimPaths
import dittocad.model.evaluation.Watched
import dittocad.model.evaluation.pressingOrPulling
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ClosedRimTest {
    private val hole = FaceName("F2.side0")
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first
    private val drilled = block.adding(
        "bore",
        ExtrudeFeature(
            ProfileDefinition.Circle("8 mm"),
            "-30 mm",
            origin = listOf("30 mm", "20 mm", "25 mm"),
            operation = Operation.Cut(),
        ),
    ).first

    private fun round(side: String) = BlendFeature(listOf(EdgeReference(FaceReference(hole.value), FaceReference(side))), "1 mm")

    @Test
    fun theFilletReturnsWithTheRim() {
        val evaluator = Evaluator()
        val (rounded, blend) = drilled.adding("round", round("F1.top"))
        val (closed, move) = rounded.pressingOrPulling(hole, "8 mm")
        val open = closed.updating(move) { it.copy(definition = (it.definition as FaceMoveFeature).copy(distance = "0 mm")) }
        fun volume(part: Part): Double {
            val result = evaluator.evaluate(part)
            assertTrue(result.problems.isEmpty())
            assertIs<FeatureOutcome.Done>(result.outcomes[blend])
            val solid = result.bodies.values.single().solid
            assertTrue(BodyCheck.findings(solid).isEmpty())
            return MassProperties.of(solid).volume
        }
        val original = volume(rounded)
        assertEquals(48000.0, volume(closed))
        assertEquals(original, volume(open))
        assertEquals(48000.0, volume(closed))
    }

    @Test
    fun aFilletOnBothEdgesOfABevelThatClosesUpFollowsTheRimAsOneOnEitherEdgeDoes() {
        val evaluator = Evaluator()
        val rim = EdgeReference(FaceReference(hole.value), FaceReference("F1.top"))
        val bevelled = drilled.adding("bevel", BlendFeature(listOf(rim), "2 mm", BlendShape.CHAMFER)).first
        val bevel = evaluator.evaluate(bevelled).bodies.values.single().solid.faces.single { it.surface is Cone }.name
        fun closed(vararg sides: String): Pair<FeatureOutcome?, Double> {
            val edges = sides.map { EdgeReference(FaceReference(bevel.value), FaceReference(it)) }
            val (rounded, blend) = bevelled.adding("round", BlendFeature(edges, "0.5 mm"))
            val result = evaluator.evaluate(rounded.pressingOrPulling(bevel, "1.5 mm").first)
            val solid = result.bodies.values.single().solid
            assertTrue(BodyCheck.findings(solid).isEmpty())
            return result.outcomes[blend] to MassProperties.of(solid).volume
        }
        val (one, followed) = closed("F1.top")
        assertIs<FeatureOutcome.Done>(one)
        val (both, same) = closed("F1.top", hole.value)
        assertIs<FeatureOutcome.Done>(both)
        assertEquals(followed, same)
        assertIs<FeatureOutcome.Failed>(closed("F1.top", "F1.side0").first)
    }

    /** A block with round upright edges, its whole top rim bevelled, read from a file: flat bevels run into cones. */
    private fun bevelledFile(leg: Double): Part {
        val fit = Tolerance.DEFAULT
        val height = 10.0
        val raw = Solids.box(Vec3(30.0, 20.0, height), "stock").orThrow()
        val upright = raw.edges.filter { abs(it.midpoint.z - height / 2) < fit.linear }
        val stock = Blends.fillet(raw, upright, 5.0, "corner").orThrow()
        val top = stock.faces.single { it.name.value == "stock.top" }
        val bevelled = Blends.chamfer(stock, top.edges, leg, "bevel").orThrow()
        val file = StepExport.write("bevelled", listOf(StepSolid("bevelled", bevelled)), "")
        return StepDocuments.read(file, "bevelled.step", asDocument = false).document.parts.single()
    }

    @Test
    fun aFilletBesideABevelPulledOutUntilItClosesRoundsTheCornerLeftBetweenItsRoundEnds() {
        val leg = 0.5
        val radius = 0.4
        val part = bevelledFile(leg)
        val evaluator = Evaluator()
        val body = evaluator.evaluate(part).bodies.values.single().laidOut()
        val slope = Vec3(0.0, -1.0, 1.0).normalized()
        val bevel = body.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).distanceTo(slope) < 1e-6 }
        val wall = body.facesBeside(bevel).single { it.surface is Plane && abs(it.normalAt(it.edges.first().midpoint).y + 1.0) < 1e-6 }
        val edge = EdgeReference(FaceReference(bevel.name.value), FaceReference(wall.name.value))
        val (round, fillet) = part.adding("round", BlendFeature(listOf(edge), "$radius mm"))
        fun volume(of: Part): Double {
            val result = evaluator.evaluate(of)
            assertTrue(result.problems.isEmpty(), result.problems.joinToString { it.message })
            val solid = result.bodies.values.single().laidOut()
            assertTrue(BodyCheck.findings(solid).isEmpty())
            if (fillet in result.outcomes) assertIs<FeatureOutcome.Done>(result.outcomes[fillet])
            return MassProperties.of(solid).volume
        }
        fun pulled(from: Part, by: Double) = (slope * by).let { to ->
            from.locatingFace(FaceLocation(FaceReference(bevel.name.value), listOf(to.x, to.y, to.z).map { "$it mm" }), null)
        }
        // Past half the bevel's own width it is gone, and the wall and the top meet square.
        val gone = leg
        val length = 20.0
        assertEquals(volume(part) + leg * leg / 2 * length, volume(pulled(part, gone)), 1e-6)
        val rounded = radius * radius * (1 - PI / 4) * length
        assertEquals(volume(pulled(part, gone)) - rounded, volume(pulled(round, gone)), 1e-6)
        assertEquals(volume(round), volume(pulled(round, 0.0)), 1e-9)
    }

    /** A shaft with a bevelled rim, read from a file: three notches shallower than the bevel part its edge with the shaft. */
    private fun notchedShaftFile(leg: Double): Part {
        val height = 6.0
        val radius = 15.0
        val raw = Solids.cylinder(radius, height, "shaft").orThrow()
        val rim = raw.edges.filter { it.curve is Circle && abs(it.midpoint.z - height) < Tolerance.DEFAULT.linear }
        val bevelled = Blends.chamfer(raw, rim, leg, "bevel").orThrow()
        val notched = listOf(0.0, 1.0, 3.0).foldIndexed(bevelled) { i, body, angle ->
            val out = Vec3(cos(angle), sin(angle), 0.0)
            val along = Vec3(-sin(angle), cos(angle), 0.0)
            val at = Frame(out * (radius - leg / 2) - along + Vec3(0.0, 0.0, 2.0), out, along)
            Booleans.subtract(body, Solids.box(Vec3(1.0, 2.0, height), "notch$i", at).orThrow()).orThrow()
        }
        val file = StepExport.write("shaft", listOf(StepSolid("shaft", notched)), "")
        return StepDocuments.read(file, "shaft.step", asDocument = false).document.parts.single()
    }

    @Test
    fun aFilletOnOnePieceOfANotchedRimFollowsThatPieceWhenTheBevelCloses() {
        val leg = 0.5
        val part = notchedShaftFile(leg)
        val evaluator = Evaluator()
        val body = evaluator.evaluate(part).bodies.values.single().laidOut()
        val bevel = body.faces.single { it.surface is Cone }
        val shaft = body.faces.single { it.surface is Cylinder }
        val pieces = Blends.edgesBetween(body, bevel.name, shaft.name)
        assertEquals(3, pieces.size)
        fun pulled(from: Part): Double {
            val result = evaluator.evaluate(from.pressingOrPulling(bevel.name, "$leg mm").first)
            assertTrue(result.problems.isEmpty(), result.problems.joinToString { it.message })
            val solid = result.bodies.values.single().laidOut()
            assertTrue(BodyCheck.findings(solid).isEmpty())
            assertTrue(solid.faces.none { it.surface is Cone })
            return MassProperties.of(solid).volume
        }
        val plain = pulled(part)
        fun taken(near: List<Double>?): Double {
            val edge = EdgeReference(FaceReference(bevel.name.value), FaceReference(shaft.name.value), near)
            return plain - pulled(part.adding("round", BlendFeature(listOf(edge), "0.4 mm")).first)
        }
        val whole = taken(null)
        val turns = pieces.map { it.end - it.start }
        val each = pieces.map { piece -> taken(piece.midpoint.let { listOf(it.x, it.y, it.z) }) }
        // The whole rim's fillet also runs over the notches, so the pieces take a little less.
        assertTrue(each.sum() < whole)
        each.zip(turns).forEach { (one, turn) -> assertEquals(turn / turns.sum(), one / whole, 0.01) }
    }

    @Test
    fun aFilletWhoseEdgeIsToldApartByAPointFollowsThatEdgeUpTheStep() {
        val body = Evaluator().evaluate(block).bodies.values.single().solid
        val top = body.faces.single { it.name.value == "F1.top" }
        val base = body.faces.single { it.name.value == "F1.bottom" }
        val feet = base.edges.toList()
        val tops = feet.map { foot -> top.edges.minBy { it.midpoint.distanceTo(foot.midpoint) } }
        val wall = FaceName("wall")
        val paths = RimPaths(carried = mapOf(wall to feet.zip(tops, ::MovedEdge)))
        val rim = ClosedRim(top.name, emptySet(), emptyMap(), paths)
        fun followed(near: Vec3?): List<Edge>? {
            val at = near?.let { listOf(it.x, it.y, it.z) }
            val edge = EdgeReference(FaceReference(top.name.value), FaceReference(wall.value), at)
            return rim.continuedOn(body, BodyId("F1"), BlendFeature(listOf(edge), "1 mm"))
        }
        feet.zip(tops).forEach { (foot, moved) -> assertEquals(listOf(moved), followed(foot.midpoint)) }
        assertEquals(tops, followed(null))
    }

    @Test
    fun movingOneWallAcrossASlotClosesBothFacesOfItsFillet() {
        val cut = ExtrudeFeature(
            ProfileDefinition.Rectangle("1 mm", "5 mm"),
            "-10 mm",
            origin = listOf("30 mm", "20 mm", "25 mm"),
            operation = Operation.Cut(),
        )
        val side = FaceReference("F2.side3")
        val edge = EdgeReference(side, FaceReference("F2.side0"))
        val (part, blend) = block.adding("slot", cut).first.adding("round", BlendFeature(listOf(edge), "0.25 mm"))
        val evaluator = Evaluator()
        fun volume(distance: String): Double {
            val location = FaceLocation(side, listOf(distance, "0 mm", "0 mm"))
            val result = evaluator.evaluate(part.locatingFace(location, null))
            assertTrue(result.problems.isEmpty())
            assertIs<FeatureOutcome.Done>(result.outcomes[blend])
            val solid = result.bodies.values.single().solid
            assertTrue(BodyCheck.findings(solid).isEmpty())
            return MassProperties.of(solid).volume
        }
        val initial = volume("0 mm")
        assertTrue(initial < 48000.0)
        assertEquals(48000.0, volume("1 mm"))
        assertEquals(48000.0, volume("1.2 mm"))
        assertEquals(initial, volume("0 mm"))
    }

    @Test
    fun aMissingEdgeThatWasNeverOnTheBoreIsStillAnError() {
        val (bad, blend) = drilled.adding("round", round("F1.side0"))
        val closed = bad.pressingOrPulling(hole, "8 mm").first
        assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(closed).outcomes[blend])
    }

    @Test
    fun onlyAChangedVolumeIsAskedWhetherItsRimClosed() {
        val (rounded, _) = drilled.adding("round", round("F1.top"))
        val evaluator = Evaluator()
        val closed = evaluator.evaluate(rounded.pressingOrPulling(hole, "8 mm").first).bodies.values.single()
        val original = evaluator.evaluate(block).bodies.values.single()
        val blend = round("F1.top")
        val changed = BodyId("F1")
        for (size in listOf(10, 1000)) {
            val before = (1..size).associate { BodyId("F$it") to original }
            val keys = before.keys.associateWith { it.value }
            val watched = Watched(before, keys, Tolerance.DEFAULT.linear)
            var checks = 0
            watched.havingVolumes("rim") { id, volume ->
                checks++
                volume.closed?.consumed(id, blend) == true
            }
            checks = 0
            val after = before + (changed to closed)
            val next = keys + (changed to "closed")
            assertTrue(watched.seen.none { it.holdsBeside(after, next, Tolerance.DEFAULT.linear, setOf(changed)) })
            assertEquals(1, checks)
        }
    }
}
