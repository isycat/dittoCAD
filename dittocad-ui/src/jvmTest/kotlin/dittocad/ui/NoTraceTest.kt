package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Parameter
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.TargetScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * An edit that changes nothing leaves no trace: no step to undo, what there was to redo still there, nothing unsaved and
 * no element made. An edit that changes something, or that cannot be made, is never taken for one.
 */
class NoTraceTest {
    private val block = FeatureId("F1")
    private val top = FaceReference("F1.top")
    private val corner = EdgeReference(FaceReference("F1.side0"), top)

    /** A block with a fillet on one edge, saved, with one step undone, there to redo. */
    private fun session(evaluations: Evaluations = EvaluateNow): Session {
        val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
            .adding("round", BlendFeature(listOf(EdgeReference(FaceReference("F1.side1"), FaceReference("F1.side2"))), "5 mm")).first
        return Session(part, "block", evaluations = evaluations).also {
            it.update(block) { feature -> feature.copy(name = "slab") }
            it.undo()
        }
    }

    private fun Session.assertUntouched(what: String) {
        assertEquals(listOf("block", "round"), part.features.map { it.name }, "$what: no element")
        assertFalse(canUndo, "$what: nothing to undo")
        assertEquals(listOf("Rename block to slab"), redoSteps, "$what: what there was to redo")
        assertFalse(dirty, "$what: nothing unsaved")
        redo()
        assertEquals("slab", part.feature(block).name, "$what: redone")
    }

    private fun Session.sized(distance: String) = update(block) {
        it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = distance))
    }

    @Test
    fun whatChangesNothingAppliedAsItIsMadeIsNotMade() {
        val round = session().evaluation.solids.values.single().faces.single { it.name.value.startsWith("F2") }
        val smooth = EdgeReference(FaceReference("F1.side1"), FaceReference(round.name.value))
        val rectangle = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val nothing: Map<String, FeatureDefinition> = mapOf(
            "a fillet of no radius" to BlendFeature(listOf(corner), "0 mm"),
            "a fillet of the round's own radius" to BlendFeature(listOf(smooth), "5 mm"),
            "a chamfer of no distance" to BlendFeature(listOf(corner), "0 mm", shape = BlendShape.CHAMFER),
            "a chamfer of a smooth edge" to BlendFeature(listOf(smooth), "1 mm", shape = BlendShape.CHAMFER),
            "a shell with no room" to ShellFeature("40 mm", bodies = listOf(BodyId("F1"))),
            "a draft of no angle" to DraftFeature(listOf(FaceReference("F1.side0")), "0 deg"),
            "a revolve of no angle" to RevolveFeature(rectangle, angle = "0 deg"),
            "an extrusion of no length" to ExtrudeFeature(rectangle, "0 mm"),
            "a face moved nowhere" to FaceMoveFeature(top, "0 mm"),
            "a cut of no depth" to ExtrudeFeature(rectangle, "0 mm", operation = Operation.Cut(TargetScope())),
        )
        nothing.forEach { (what, definition) ->
            val session = session()
            session.add("made", definition)
            session.openMadeAsTool()
            assertEquals(emptyList(), session.evaluation.problems, what)
            session.applyTool()
            session.assertUntouched(what)
        }
    }

    @Test
    fun appliedBeforeItsEvaluationComesItIsNotMadeOnceItDoes() {
        val held = HeldEvaluations()
        val session = session(held)
        held.runAll()
        session.add("made", BlendFeature(listOf(corner), "0 mm"))
        session.openMadeAsTool()
        session.applyTool()
        held.runAll()
        session.assertUntouched("a fillet of no radius")
    }

    @Test
    fun whatChangesSomethingOrCouldIsKept() {
        val session = session()
        session.add("made", BlendFeature(listOf(corner), "2 mm"))
        session.openMadeAsTool()
        session.applyTool()
        assertEquals(listOf("block", "round", "made"), session.part.features.map { it.name }, "a real corner rounded")
        assertTrue(session.canUndo && !session.canRedo && session.dirty)

        val meeting = session()
        meeting.add("made", BlendFeature(listOf(EdgeReference(FaceReference("F1.side1"), top)), "2 mm"))
        meeting.openMadeAsTool()
        meeting.applyTool()
        assertEquals("made", meeting.part.features.last().name, "a fillet made together with the one it meets")

        val cutter = session()
        val beside = ExtrudeFeature(
            ProfileDefinition.Rectangle("10 mm", "10 mm"),
            "10 mm",
            origin = listOf("90 mm", "0 mm", "0 mm"),
            operation = Operation.Cut(TargetScope()),
        )
        cutter.add("made", beside)
        cutter.openMadeAsTool()
        cutter.applyTool()
        assertEquals("made", cutter.part.features.last().name, "a cutter that meets nothing where it stands")
        assertTrue("right now" in cutter.view.announced?.name.orEmpty(), "and the heads-up says so")

        val inside = session()
        inside.add("made", beside.copy(origin = listOf("0 mm", "0 mm", "5 mm"), operation = Operation.Add(TargetScope())))
        inside.openMadeAsTool()
        inside.applyTool()
        assertEquals("made", inside.part.features.last().name, "a shape added wholly inside the block")
        assertTrue("right now" in inside.view.announced?.name.orEmpty(), "and the heads-up says so")

        val driven = session()
        driven.change(driven.part.copy(parameters = listOf(Parameter("none", "0 mm"))))
        driven.add("made", BlendFeature(listOf(corner), "none"))
        driven.openMadeAsTool()
        driven.applyTool()
        assertEquals("made", driven.part.features.last().name, "0 now, as its parameter is")

        val made = session.part.features.last().id
        session.update(made) { it.copy(definition = (it.definition as BlendFeature).copy(size = "0 mm")) }
        assertEquals(made, session.part.features.last().id, "an element made before stays, its size set to 0")
        assertTrue(session.canUndo)
    }

    @Test
    fun aValueSetToWhatItIsLeavesNoTrace() = session().run {
        sized("20 mm")
        assertUntouched("the size it has")
    }

    @Test
    fun editsMadeOneStepThatComeBackLeaveNoTrace() = session().run {
        oneStep.of {
            sized("30 mm")
            sized("20 mm")
        }
        assertUntouched("there and back in one step")
    }

    @Test
    fun aDragThatComesBackLeavesNoTrace() = session().run {
        beginGesture()
        sized("30 mm")
        sized("20 mm")
        endGesture()
        assertUntouched("a drag let go where it began")
    }

    @Test
    fun aToolAppliedAsItWasOpenedLeavesNoTrace() = session().run {
        toolEdit.open()
        sized("30 mm")
        sized("20 mm")
        toolEdit.apply()
        assertUntouched("a tool applied with all as it was")
    }

    @Test
    fun aValueTypedLiveAndBackLeavesNoTraceKeptOrNot() = listOf(true, false).forEach { kept ->
        session().run {
            typed.begin()
            sized("30 mm")
            if (kept) sized("20 mm")
            typed.end(kept)
            assertUntouched("typed, kept $kept")
        }
    }

    @Test
    fun picksAddedAndTakenOutInAnOpenOperationLeaveNoTrace() = session().run {
        val round = part.features.last().id
        val was = part.feature(round).definition as BlendFeature
        view.enter(view.editing, round)
        update(round) { it.copy(definition = was.copy(edges = was.edges + corner)) }
        update(round) { it.copy(definition = was) }
        applyTool()
        assertUntouched("an edge added and taken out")
    }

    @Test
    fun aToolCancelledGivesBackWhatThereWasToRedo() = session().run {
        add("made", BlendFeature(listOf(corner), "2 mm"))
        openMadeAsTool()
        cancelTool()
        assertUntouched("a fillet cancelled")
    }

    @Test
    fun whatIsNotKeptAsItFailsGivesBackWhatThereWasToRedo() = session().run {
        val picked = view.selection
        val (next, id) = part.adding("made", CodeFeature("volume(\"b\", box(0.mm, 30.mm, 20.mm))\n"))
        change(next)
        madeWhole(listOf(id), picked)
        assertUntouched("a making refused")
    }

    @Test
    fun aGroupSetToWhatItHoldsIsNothingUnsaved() = session().run {
        view.select(Selection.Feature(block))
        setGroup(1)
        assertTrue(dirty, "a group set")
        markSaved("block", null)
        setGroup(1)
        assertFalse(dirty, "set to what it holds")
    }

    /** An engine that evaluates only when told to. */
    private class HeldEvaluations : Evaluations {
        private val waiting = ArrayDeque<() -> Unit>()

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            waiting += { done(ended(work)) }
        }

        fun runAll() {
            while (waiting.isNotEmpty()) waiting.removeFirst()()
        }
    }
}
