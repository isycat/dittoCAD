package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Anchor
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeChain
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.DragRefits
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.PreviewEdit
import dittocad.model.evaluation.PreviewRefits
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ProvisionalTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")

    private fun lift(id: FeatureId, amount: Int) = FaceMoveFeature(FaceReference("${id.value}.top"), "$amount mm")

    private fun Evaluator.passing(part: Part) = checkNotNull(evaluate(part, passing = true) { false }).also {
        assertEquals(emptyList(), it.problems)
    }

    private fun Evaluation.volume(id: FeatureId) = MassProperties.of(solids.getValue(BodyId.of(id))).volume

    /** Reuse the last full solid unchanged so accidental reuse of a preview is visible in the volume. */
    private class Previous(private val target: FeatureId) : PreviewRefits {
        var seen: PreviewEdit? = null
            private set
        private var last: Body? = null

        override fun refit(edit: PreviewEdit): Body? {
            seen = edit
            return last?.takeIf { edit.feature == target }
        }

        override fun made(edit: PreviewEdit, result: Body) {
            if (edit.feature == target) last = result
        }

        override fun endGesture() {
            seen = null
            last = null
        }
    }

    @Test
    fun aPointHeldWhereThreePlanesMeetAlwaysReadsTheFullPart() {
        val (base, block) = Part().adding("plate", plate)
        val (raised, move) = base.adding("move", lift(block, 1))
        val floor = Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "5 mm"))
        val (one, xy) = raised.adding("floor", ConstructionFeature(floor))
        val (two, xz) = one.adding("front", ConstructionFeature(Datum.Plane(SketchPlane.XZ)))
        val (three, yz) = two.adding("side", ConstructionFeature(Datum.Plane(SketchPlane.YZ)))
        val (part, point) = three.adding("point", ConstructionFeature(Datum.Point()))
        val places = listOf(xy, xz, yz).map { Anchor.Construction(part.id, it) }
        val handle = SnappedHandle(part.id, HandleOwner.Feature(point), HandleNames.LOCATION)
        val document = Document.of(part).linkingSnap(SnapLink(handle, Anchor.Meeting(part.id, places)))
        val previous = Previous(move)
        val made = checkNotNull(Evaluator(previews = previous).evaluateAsMade(document, part.id, passing = true))
        assertEquals(emptyList(), made.problems)
        assertFalse(made.provisional)
        assertEquals(null, previous.seen)
        assertEquals(1, made.links.held.size)
        val at = assertIs<DatumGeometry.Point>(made.datums[point]).at
        assertTrue(at.distanceTo(Vec3(0.0, 0.0, 5.0)) <= Tolerance.DEFAULT.linear)
    }

    @Test
    fun aShellMadeOnAPreviewIsNeverLentOrSettled() {
        val (part, block) = Part().adding("plate", plate)
        val (raised, move) = part.adding("move", lift(block, 1))
        val shell = ShellFeature("2 mm", open = listOf(FaceReference("${block.value}.top")))
        val (first, _) = raised.adding("shell", shell)
        val next = first.updating(move) { it.copy(definition = lift(block, 3)) }
        val previews = Previous(move)
        val evaluator = Evaluator(previews = previews)
        val made = evaluator.passing(first)
        assertFalse(made.provisional)
        val shown = evaluator.passing(next)
        assertTrue(shown.provisional)
        assertEquals(3.0, assertIs<PreviewEdit.Move>(previews.seen).distance)
        assertEquals(made.volume(block), shown.volume(block))
        val fresh = Evaluator().evaluate(next)
        assertEquals(emptyList(), fresh.problems)
        assertNotEquals(shown.volume(block), fresh.volume(block))
        val asked = previews.seen
        listOf(evaluator.lending().evaluate(next), evaluator.evaluate(next)).forEach {
            assertFalse(it.provisional)
            assertEquals(fresh.outcomes, it.outcomes)
            assertEquals(fresh.volume(block), it.volume(block))
        }
        assertSame(asked, previews.seen)
        val again = next.updating(move) { it.copy(definition = lift(block, 4)) }
        assertTrue(evaluator.passing(again).provisional)
        evaluator.endPreview()
        val remade = evaluator.passing(again)
        assertFalse(remade.provisional)
        assertEquals(Evaluator().evaluate(again).volume(block), remade.volume(block))
    }

    @Test
    fun aDraftInsideAnElementIsRemadeAtRest() {
        val (base, element) = Part().addingElement("box", joined = false)
        val (part, block) = base.adding("plate", plate, element = element)
        val sides = (0..3).map { FaceReference("${block.value}.side$it") }
        val (first, draft) = part.adding("draft", DraftFeature(sides, "3 deg"), element = element)
        val next = first.updating(draft) { it.copy(definition = DraftFeature(sides, "5 deg")) }
        val previews = Previous(draft)
        val evaluator = Evaluator(previews = previews)
        val made = evaluator.passing(first)
        val shown = evaluator.passing(next)
        assertTrue(shown.provisional)
        assertEquals(4, assertIs<PreviewEdit.Draft>(previews.seen).faces.size)
        assertEquals(made.volume(block), shown.volume(block))
        val settled = evaluator.evaluate(next)
        assertFalse(settled.provisional)
        assertEquals(emptyList(), settled.problems)
        assertNotEquals(shown.volume(block), settled.volume(block))
        assertEquals(Evaluator().evaluate(next).volume(block), settled.volume(block))
        assertSame(settled.bodies.getValue(BodyId.of(block)), settled.elementBodies.getValue(element).getValue(BodyId.of(block)))
    }

    @Test
    fun aLongDragKeepsRecentFullResultsAvailableForUndo() {
        val (part, block) = Part().adding("plate", plate)
        val (first, move) = part.adding("move", lift(block, 1))
        val evaluator = Evaluator(previews = Previous(move))
        fun at(height: Int) = first.updating(block) { it.copy(definition = plate.copy(distance = "$height mm")) }
        val original = evaluator.evaluate(first)
        assertEquals(emptyList(), original.problems)
        val second = at(21)
        val full = evaluator.passing(second)
        assertFalse(full.provisional)
        assertNotEquals(original.volume(block), full.volume(block))
        // Changing the plate grows the cache before each refit and forces it to discard old entries.
        val steps = 64
        repeat(steps) { assertTrue(evaluator.passing(at(22 + it)).provisional) }
        evaluator.endPreview()
        assertTrue(evaluator.cachedResults < steps)
        val reader = evaluator.lending()
        val restored = reader.evaluate(second)
        assertEquals(emptyList(), restored.problems)
        assertFalse(restored.provisional)
        assertEquals(full.volume(block), restored.volume(block))
        assertEquals(0, reader.computations)
    }

    @Test
    fun previewsLeaveBothFullExtrusionInstructionsAvailable() {
        val (part, block) = Part().adding("plate", plate)
        val (first, move) = part.adding("move", lift(block, 1))
        val evaluator = Evaluator(previews = Previous(move))
        val original = evaluator.evaluate(first)
        assertEquals(emptyList(), original.problems)
        val second = first.updating(block) { it.copy(definition = plate.copy(distance = "21 mm")) }
        assertFalse(evaluator.passing(second).provisional)
        val next = second.updating(move) { it.copy(definition = lift(block, 2)) }
        assertTrue(evaluator.passing(next).provisional)
        evaluator.endPreview()
        // Splitting disconnected pieces changes the feature key while keeping the extrusion instruction.
        val before = evaluator.instructionsBuilt
        val restored = evaluator.evaluate(first.updating(block) { it.copy(apart = true) })
        assertEquals(emptyList(), restored.problems)
        assertEquals(original.volume(block), restored.volume(block))
        assertEquals(before, evaluator.instructionsBuilt)
    }

    private fun topEdge(block: FeatureId) = EdgeReference(FaceReference("${block.value}.side0"), FaceReference("${block.value}.top"))

    @Test
    fun aFilletMadeWithoutABooleanNeverTriesARefit() {
        val (part, block) = Part().adding("plate", plate)
        val round = BlendFeature(listOf(topEdge(block)), "1 mm")
        val (first, blend) = part.adding("round", round)
        val previews = DragRefits()
        val evaluator = Evaluator(previews = previews)
        val before = Booleans.runs
        val volumes = (1..3).map { radius ->
            val next = first.updating(blend) { it.copy(definition = round.copy(size = "$radius mm")) }
            val made = evaluator.passing(next)
            assertFalse(made.provisional)
            made.volume(block)
        }
        assertTrue(volumes.zipWithNext().all { (small, large) -> small > large })
        assertEquals(before, Booleans.runs)
        assertEquals(0, previews.attempts)
    }

    @Test
    fun onlyToolAccurateEdgeFilletsAskForAPreview() {
        val (part, block) = Part().adding("plate", plate)
        val edge = topEdge(block)
        val round = BlendFeature(listOf(edge), "1 mm")
        listOf(
            round.copy(corner = BlendCorner.EVEN),
            round.copy(shape = BlendShape.CHAMFER),
            round.copy(edges = emptyList(), faces = listOf(edge.second)),
        ).forEach { definition ->
            val (first, blend) = part.adding("round", definition)
            val previews = Previous(blend)
            assertFalse(Evaluator(previews = previews).passing(first).provisional)
            assertEquals(null, previews.seen)
        }
    }

    @Test
    fun edgeChainsAndTangentSelectionsKeepTheirFullOperation() {
        val (part, block) = Part().adding("plate", plate)
        val edge = topEdge(block)
        val round = BlendFeature(listOf(edge), "1 mm")
        listOf(
            round.copy(edges = emptyList(), chains = listOf(EdgeChain(listOf(edge), edge.second))),
            round.copy(tangentFromOldFile = true),
        ).forEach { definition ->
            val (first, blend) = part.adding("round", definition)
            val previews = Previous(blend)
            val evaluator = Evaluator(previews = previews)
            val made = evaluator.passing(first)
            val picked = assertIs<PreviewEdit.Fillet>(previews.seen)
            assertFalse(made.provisional)
            assertFalse(picked.resized)
            assertEquals(definition.tangentFromOldFile, picked.chain)
            assertEquals(Evaluator().evaluate(first).volume(block), made.volume(block))
            val next = first.updating(blend) { it.copy(definition = definition.copy(size = "2 mm")) }
            assertTrue(evaluator.passing(next).provisional)
            assertTrue(picked.samePick(assertIs<PreviewEdit.Fillet>(previews.seen)))
            evaluator.endPreview()
            assertEquals(Evaluator().evaluate(next).volume(block), evaluator.evaluate(next).volume(block))
        }
    }

    @Test
    fun aResizedFileFilletUsesTheSharpEdgesLeftByRemovingItsRound() {
        val (part, block) = Part().adding("plate", plate)
        val edges = (0..3).map { EdgeReference(FaceReference("${block.value}.side$it"), topEdge(block).second) }
        val rounded = part.adding("round", BlendFeature(edges, "3 mm")).first
        val made = Evaluator().evaluate(rounded).solids.values.single()
        val step = StepExport.write("plate", listOf(StepSolid("plate", made)), "")
        val read = StepDocuments.read(step, "plate.step", asDocument = false).document.parts.single()
        val row = read.features.single { it.definition is BlendFeature }.id
        fun resized(size: String) = read.updating(row) { it.copy(definition = (it.definition as BlendFeature).copy(size = size)) }
        val previews = Previous(row)
        val evaluator = Evaluator(previews = previews)
        val first = resized("2 mm")
        val full = evaluator.passing(first)
        val picked = assertIs<PreviewEdit.Fillet>(previews.seen)
        assertTrue(picked.resized)
        assertFalse(picked.chain)
        assertEquals(edges.size, picked.edges.size)
        assertEquals(Evaluator().evaluate(first).solids.values.single().properties.volume, full.solids.values.single().properties.volume)
        val next = resized("1 mm")
        assertTrue(evaluator.passing(next).provisional)
        val edit = assertIs<PreviewEdit.Fillet>(previews.seen)
        assertSame(picked.from, edit.from)
        assertTrue(picked.samePick(edit))
        evaluator.endPreview()
        val released = evaluator.evaluate(next)
        assertFalse(released.provisional)
        assertEquals(emptyList(), released.problems)
        val expected = Evaluator().evaluate(next).solids.values.single()
        assertEquals(expected.properties.volume, released.solids.values.single().properties.volume)
    }

    @Test
    fun theResolvedEdgeOrderAndBothFilletFlagsBelongToThePick() {
        val (part, block) = Part().adding("plate", plate)
        val one = topEdge(block)
        val other = EdgeReference(FaceReference("${block.value}.side2"), one.second)
        val (first, blend) = part.adding("round", BlendFeature(listOf(one, other), "1 mm"))
        val previews = Previous(blend)
        Evaluator(previews = previews).passing(first)
        val edit = assertIs<PreviewEdit.Fillet>(previews.seen)
        val edges = edit.edges.toMutableList()
        fun next(name: String = edit.name, chain: Boolean = false, resized: Boolean = false) =
            PreviewEdit.Fillet(blend, edit.from, edit.tolerance, edges, 2.0, name, chain, resized)
        val original = next()
        assertTrue(edit.samePick(original))
        assertFalse(edit.samePick(next(name = "other")))
        assertFalse(edit.samePick(next(chain = true)))
        assertFalse(edit.samePick(next(resized = true)))
        edges.reverse()
        assertFalse(edit.samePick(next()))
        edges.removeAt(0)
        assertFalse(edit.samePick(next()))
        assertTrue(edit.samePick(original))
    }

    @Test
    fun aFilletPreviewAndItsReleaseOnlyComputeTheEditedFeature() {
        fun work(count: Int): Int {
            val (part, block) = amongOtherPlates(count).adding("plate", plate)
            val round = BlendFeature(listOf(topEdge(block)), "1 mm")
            val (first, blend) = part.adding("round", round)
            val previews = Previous(blend)
            val evaluator = Evaluator(previews = previews)
            val made = evaluator.passing(first)
            val initial = assertIs<PreviewEdit.Fillet>(previews.seen)
            val next = first.updating(blend) { it.copy(definition = round.copy(size = "2 mm")) }
            val start = evaluator.computations
            val shown = evaluator.passing(next)
            val edit = assertIs<PreviewEdit.Fillet>(previews.seen)
            assertSame(initial.from, edit.from)
            assertSame(initial.edges.single(), edit.edges.single())
            assertEquals(blend.value, edit.name)
            assertEquals(2.0, edit.radius)
            assertTrue(shown.provisional)
            assertEquals(made.volume(block), shown.volume(block))
            evaluator.endPreview()
            val settled = evaluator.evaluate(next)
            assertFalse(settled.provisional)
            assertEquals(emptyList(), settled.problems)
            assertTrue(settled.volume(block) < shown.volume(block))
            assertSame(made.bodies.getValue(BodyId("F1")), settled.bodies.getValue(BodyId("F1")))
            return evaluator.computations - start
        }
        assertEquals(2, work(10))
        assertEquals(2, work(1_000))
    }

    private fun amongOtherPlates(count: Int) = (1..count).fold(Part()) { part, index ->
        part.adding("other $index", plate.copy(origin = listOf("${index * 50} mm", "0 mm", "0 mm"))).first
    }

    @Test
    fun onlyTheChangedVolumeIsComputedAgain() {
        fun work(count: Int): Int {
            val (part, block) = amongOtherPlates(count).adding("plate", plate)
            val (first, move) = part.adding("move", lift(block, 1))
            val evaluator = Evaluator(previews = Previous(move))
            val before = evaluator.passing(first)
            val next = first.updating(move) { it.copy(definition = lift(block, 2)) }
            val start = evaluator.computations
            val shown = evaluator.passing(next)
            assertTrue(shown.provisional)
            val settled = evaluator.evaluate(next)
            assertFalse(settled.provisional)
            assertNotEquals(shown.volume(block), settled.volume(block))
            assertSame(before.bodies.getValue(BodyId("F1")), settled.bodies.getValue(BodyId("F1")))
            return evaluator.computations - start
        }
        assertEquals(2, work(10))
        assertEquals(2, work(1_000))
    }
}
