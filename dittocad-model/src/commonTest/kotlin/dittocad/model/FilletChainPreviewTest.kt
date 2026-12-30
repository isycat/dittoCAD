package dittocad.model

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.numbers
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.DragRefits
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FilletChainPreviewTest {
    private val fit = Tolerance.DEFAULT
    private val post = ExtrudeFeature(ProfileDefinition.Rectangle("1 mm", "1 mm"), "2 mm")

    private fun bent(): Body {
        val box = Solids.box(Vec3(6.0, 5.0, 4.0), "box").orThrow()
        val corner = Blends.edgesBetween(box, FaceName("box.side0"), FaceName("box.side1")).single()
        return Blends.filletMade(box, listOf(corner), 1.5, "bend").orThrow()
    }

    private fun step(body: Body) = StepExport.write("block", listOf(StepSolid("block", body)), "")

    private fun Part.sized(row: FeatureId, radius: Double) = updating(row) {
        it.copy(definition = (it.definition as BlendFeature).copy(size = "$radius mm"))
    }

    private fun sameRound(expected: Body, shown: Body) {
        assertEquals(expected.properties.volume, shown.properties.volume, fit.linear)
        assertEquals(expected.properties.area, shown.properties.area, fit.linear)
        assertEquals(expected.faces.map { it.name }, shown.faces.map { it.name })
        assertEquals(expected.faces.map { it.origins }, shown.faces.map { it.origins })
    }

    private fun Evaluator.passing(document: Document) =
        assertNotNull(evaluateAsMade(document, document.parts.single().id, passing = true)).also {
            assertEquals(emptyList(), it.problems)
        }

    private fun Part.withPostFollowing(block: BodyId, row: FeatureId, corner: Vec3): Pair<Document, BodyId> {
        val (part, at) = adding("post", post.copy(origin = listOf("10 mm", "0 mm", "0 mm")))
        val made = Evaluator().evaluate(part).solids.getValue(block)
        val faces = made.faces.filter { face ->
            face.edges.any { edge ->
                edge.startVertex.position.distanceTo(corner) <= fit.linear || edge.endVertex.position.distanceTo(corner) <= fit.linear
            }
        }.map { FaceLink(block, it.name.value) }
        assertEquals(3, faces.size)
        assertTrue(faces.any { it.made.startsWith(row.value) })
        val anchor = Anchor.Corner(id, faces, listOf(corner.x, corner.y, corner.z))
        val handle = SnappedHandle(id, HandleOwner.Feature(at), listOf(HandleNames.DISTANCE))
        return Document.of(part).linkingSnap(SnapLink(handle, anchor)) to BodyId.of(at)
    }

    private enum class Round(val sides: List<String>, val corner: Vec3 = Vec3(0.0, 0.0, 3.5)) {
        BENT(listOf("bend[box.side0|box.side1]", "box.side0", "box.side1")),
        PAST_BEVEL(listOf("box.side0")),
        ARC(listOf("box.side0"), Vec3(6.0, -8.0, 3.5)),
    }

    private fun clipped(): Body {
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(5.8, 0.0), Vec2(6.0, 0.2), Vec2(6.0, 5.0), Vec2(0.0, 5.0)),
        )
        return Solids.extrude(outline, Frame.WORLD, 4.0, "box").orThrow()
    }

    private fun lens(): Body {
        val rim = ProfileLoop.Path(
            Vec2(6.0, -8.0),
            listOf(
                Segment.ArcTo(Vec2(6.0, 8.0), Vec2(0.0, 0.0), counterclockwise = true),
                Segment.ArcTo(Vec2(6.0, -8.0), Vec2(12.0, 0.0), counterclockwise = true),
            ),
        )
        return Solids.extrude(Profile(rim), Frame.WORLD, 4.0, "box").orThrow()
    }

    private fun blank(round: Round) = when (round) {
        Round.BENT -> bent()
        Round.PAST_BEVEL -> clipped()
        Round.ARC -> lens()
    }

    private fun Evaluator.firstStep(round: Round, start: Document) {
        if (round == Round.ARC) forgetLately()
        val before = TracingWork.walkSteps
        val cuts = Booleans.runs
        assertFalse(passing(start).provisional)
        if (round == Round.ARC) {
            assertTrue(TracingWork.walkSteps > before)
            assertEquals(cuts, Booleans.runs)
        }
    }

    private fun work(count: Int, round: Round): List<Int> {
        val apart = (1..count).fold(Part()) { part, index ->
            part.adding("other $index", post.copy(origin = listOf("${index * 20} mm", "0 mm", "0 mm"))).first
        }
        val cut = round == Round.PAST_BEVEL
        val file = ImportedFeature("block.step", PackedText.of(step(blank(round))), Transform.IDENTITY.numbers())
        val (stock, at) = apart.adding("block", file)
        val block = BodyId.of(at)
        val top = FaceReference("${at.value}/box.top")
        val run = round.sides.map {
            EdgeReference(FaceReference("${at.value}/$it"), top)
        }
        val (part, row) = stock.adding("round", BlendFeature(run, "0.5 mm"))
        val (start, held) = part.withPostFollowing(block, row, round.corner)
        fun resized(radius: Double) = start.updatingPart(part.id) { it.sized(row, radius) }
        val previews = DragRefits()
        val evaluator = Evaluator(previews = previews)
        evaluator.firstStep(round, start)
        assertTrue(previews.tracksFillet(row))
        assertEquals(0, previews.volumesExamined)
        val first = Booleans.runs
        val proof = evaluator.passing(resized(0.55))
        assertFalse(proof.provisional)
        assertEquals(if (cut) 1L else 0L, Booleans.runs - first)
        assertEquals(if (cut) 1 else 0, previews.starts)
        assertEquals(if (cut) 1 else 0, previews.attempts)
        val last = resized(0.6)
        assertSame(start.parts.single().blendPlaces, last.parts.single().blendPlaces)
        assertEquals(1, last.parts.single().blendPlaces.size)
        val before = Booleans.runs
        val work = evaluator.counts()
        val examined = previews.volumesExamined
        assertTrue(examined > 0)
        val shown = evaluator.passing(last)
        val spent = evaluator.counts().zip(work, Int::minus)
        assertEquals(1, previews.volumesExamined - examined)
        assertEquals(cut, shown.provisional)
        assertEquals(if (cut) 2 else 0, previews.attempts)
        assertEquals(before, Booleans.runs)
        assertSame(proof.bodies.getValue(BodyId("F1")), shown.bodies.getValue(BodyId("F1")))
        assertEquals(3.45, proof.bodies.getValue(held).bounds.maxZ, fit.linear)
        assertEquals(3.4, shown.bodies.getValue(held).bounds.maxZ, fit.linear)
        evaluator.endPreview()
        val typed = Evaluator().evaluate(last, part.id)
        val settled = evaluator.evaluate(last, part.id)
        assertFalse(settled.provisional)
        assertFalse(previews.tracksFillet(row))
        if (cut) assertNotSame(shown.solids.getValue(block), settled.solids.getValue(block))
        listOf(shown, settled).forEach {
            assertEquals(emptyList(), it.problems)
            assertEquals(typed.outcomes, it.outcomes)
            assertEquals(typed.bodies.getValue(held).bounds.maxZ, it.bodies.getValue(held).bounds.maxZ, fit.linear)
            sameRound(typed.solids.getValue(block), it.solids.getValue(block))
        }
        return spent
    }

    private fun Evaluator.counts() = listOf(computations, stepsTaken, instructionsBuilt)

    @Test
    fun aPostFollowsDirectAndCheckedRoundsAmongUnrelatedVolumes() {
        for (round in Round.entries) {
            val small = work(10, round)
            assertTrue(small.first() > 0)
            assertEquals(small, work(1_000, round))
        }
    }

    @Test
    fun resizingAnOriginalDirectRunKeepsItsFullResult() {
        val stock = bent()
        val arc = assertNotNull(stock.faceCalled(FaceName("box.top"))).edges.single { it.curve !is Line }
        val rounded = Blends.filletMade(stock, listOf(arc), 0.4, "round", chain = true).orThrow()
        val part = StepDocuments.read(step(rounded), "block.step", asDocument = false).document.parts.single()
        val row = part.features.single { (it.definition as? BlendFeature)?.edges?.size == 3 }.id
        val previews = DragRefits()
        val evaluator = Evaluator(previews = previews)
        assertEquals(emptyList(), evaluator.evaluate(part).problems)
        fun drag(radius: Double) = evaluator.passing(Document.of(part.sized(row, radius)))
        assertFalse(drag(0.5).provisional)
        assertFalse(drag(0.55).provisional)
        assertEquals(0, previews.starts)
        assertEquals(0, previews.attempts)
        val before = Booleans.runs
        val shown = drag(0.6)
        assertFalse(shown.provisional)
        assertEquals(0, previews.starts)
        assertEquals(0, previews.attempts)
        assertEquals(before, Booleans.runs)
        evaluator.endPreview()
        val last = part.sized(row, 0.6)
        val full = Evaluator().evaluate(last)
        val released = evaluator.evaluate(last)
        assertFalse(released.provisional)
        assertEquals(emptyList(), released.problems)
        assertFalse(previews.tracksFillet(row))
        sameRound(full.solids.values.single(), shown.solids.values.single())
        sameRound(full.solids.values.single(), released.solids.values.single())
    }
}
