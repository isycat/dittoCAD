package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A STEP file opened shows its solids as read at once, and its fillets and chamfers become Fillets and Chamfers beside
 * the engine, as part of opening it: nothing to undo, nothing to save. Where the user changed the document first, it is
 * left as they made it.
 */
class BlendsOnImportTest {
    private val rounded = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        .adding("round", BlendFeature((0..3).map { EdgeReference(FaceReference("F1.side$it"), FaceReference("F1.top")) }, "3 mm")).first

    /** Evaluations where work behind the engine runs at once, as there were a thread beside it: a test's. */
    private val behindNow = object : Evaluations by EvaluateNow {
        override val hasBesides: Boolean get() = true
    }

    private fun read(solids: Int = 1): Document {
        val body = Evaluator().evaluate(rounded).bodies.values.single()
        val step = StepExport.write("block", (1..solids).map { StepSolid(if (solids == 1) "block" else "block $it", body) }, "")
        return StepDocuments.read(step, "block.step", asDocument = false).document
    }

    private fun opened(): Session = Session(read(), "block", evaluations = behindNow)

    /**
     * Evaluations that keep what is asked behind the engine for the test to run ([behind]), and count what is asked
     * aside, where the view places what it draws and the window measures what is picked.
     */
    private class Held : Evaluations by EvaluateNow {
        val behind = ArrayDeque<() -> Unit>()
        var aside = 0

        override val hasBesides: Boolean get() = true

        override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) {
            aside++
            done(work())
        }

        override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) {
            behind.addLast { done(work()) }
        }

        override fun <T : Any> runOpeningBehind(work: () -> T, done: (T) -> Unit) = runBehind(work, done)
    }

    /** Evaluations that keep the steps of the search for clashes and those of what an opening finds apart, for the test to run. */
    private class Lanes : Evaluations by EvaluateNow {
        val clashes = ArrayDeque<() -> Unit>()
        val opening = ArrayDeque<() -> Unit>()

        override val hasBesides: Boolean get() = true

        override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) {
            clashes.addLast { done(work()) }
        }

        override fun <T : Any> runOpeningBehind(work: () -> T, done: (T) -> Unit) {
            opening.addLast { done(work()) }
        }
    }

    /** Three parts, each the block with its fillets as a file has them, at the same place: each two clash. */
    private fun threeParts(): Document {
        val imported = read().parts.single()
        val first = Document().let { it.updatingPart(it.parts.single().id) { part -> imported.copy(id = part.id, name = "block 0") } }
        return (1..2).fold(first) { more, at ->
            more.addingPart("block $at").let { (next, id) -> next.updatingPart(id) { imported.copy(id = it.id, name = "block $at") } }
        }
    }

    /**
     * A file of several parts has its fillets found beside the search for clashes, never one step of each in turn: on
     * the RC buggy, sharing a thread, the search answered one pair for each solid looked at, 38 pairs in four minutes.
     */
    @Test
    fun aFilesFilletsAreFoundBesideTheSearchForClashes() {
        val lanes = Lanes()
        val session = Session(threeParts(), "blocks", evaluations = lanes)
        session.blendsAsFeatures {}
        assertEquals(1, lanes.clashes.size, "the search for clashes behind the engine")
        assertEquals(1, lanes.opening.size, "and the first solid's fillets beside it, not behind it")
    }

    /**
     * A part's fillets found once the clashes are, as the file opens, ask again only that part's pairs: the others stand
     * as they were, the same parts as made where they stood.
     */
    @Test
    fun aPartsFilletsFoundAskOnlyItsOwnPairsOfPartsAgain() {
        val lanes = Lanes()
        val session = Session(threeParts(), "blocks", evaluations = lanes)
        session.blendsAsFeatures {}
        while (lanes.clashes.isNotEmpty()) lanes.clashes.removeFirst()()
        assertEquals(3, session.clashPairsAsked)
        assertEquals(3, session.clashes().size)
        lanes.opening.removeFirst()()
        assertEquals(1, fillets(session), "the first part's fillets found")
        while (lanes.clashes.isNotEmpty()) lanes.clashes.removeFirst()()
        assertEquals(3 + 2, session.clashPairsAsked, "its two pairs, and not the pair of the parts left as they were")
        assertEquals(3, session.clashes().size)
    }

    private fun fillets(session: Session): Int = session.document.parts.sumOf { part ->
        part.features.count { it.definition is BlendFeature }
    }

    @Test
    fun findingAFilesFilletsNeverHoldsUpWhatTheWindowAsksAside() {
        val held = Held()
        val session = Session(read(), "block", evaluations = held)
        val asked = held.aside
        session.blendsAsFeatures {}
        assertEquals(asked, held.aside, "nothing asked aside: placing and picking never wait behind the search")
        assertEquals(1, session.part.features.size, "the file opens as read, the search not yet run")
        assertEquals(1, held.behind.size, "the search waits behind the engine")
        held.behind.removeFirst()()
        assertEquals(listOf("block", "Fillet"), session.part.features.map { it.name })
    }

    @Test
    fun aFileOfManySolidsHasItsFilletsFoundOneSolidAtATime() {
        val held = Held()
        val session = Session(read(solids = 3), "block", evaluations = held)
        session.blendsAsFeatures {}
        var steps = 0
        while (held.behind.isNotEmpty()) {
            assertEquals(1, held.behind.size, "one solid asked about at a time")
            held.behind.removeFirst()()
            steps++
        }
        assertEquals(3, steps)
        assertEquals(3, fillets(session), "each solid's fillets a Fillet")
        assertFalse(session.dirty, "nothing to save")
        assertFalse(session.canUndo, "nothing to undo")
    }

    @Test
    fun theSearchStopsOnceTheUserChangesTheDocument() {
        val held = Held()
        val session = Session(read(solids = 3), "block", evaluations = held)
        session.blendsAsFeatures {}
        held.behind.removeFirst()()
        session.change(session.part.copy(name = "renamed"))
        val changed = session.document
        held.behind.removeFirst()()
        assertTrue(held.behind.isEmpty(), "nothing more asked after the change")
        assertTrue(session.document === changed, "left as the user changed it")
        assertEquals(1, fillets(session), "the later solids' fillets not looked for")
    }

    /**
     * A solid's fillets found before the opening's evaluation comes, as one of a file of many parts quickly is while
     * the rest are still made: the opening is still taken in when it comes. It was superseded by the fillets' edit,
     * so the view was never framed and the file stayed "Making volumes" (Support Wabeco, 2026-11-25: the window
     * check's drag on the model did not turn the view).
     */
    @Test
    fun filletsFoundBeforeTheOpeningIsMadeStillLetItOpen() {
        val opening = ArrayDeque<() -> Unit>()
        val slowOpen = object : Evaluations {
            override val hasBesides: Boolean get() = true

            override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
                opening.addLast { done(ended(work)) }
            }

            override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) = done(work())
        }
        val session = Session(read(), "block", evaluations = slowOpen)
        val unframed = session.view.camera
        session.blendsAsFeatures {}
        while (opening.isNotEmpty()) opening.removeFirst()()
        assertEquals(null, session.loading, "opened, not left making volumes")
        assertTrue(session.view.camera != unframed, "the view framed on what was opened")
        assertEquals(listOf("block", "Fillet"), session.part.features.map { it.name })
        assertFalse(session.dirty, "nothing to save")
        assertFalse(session.canUndo, "nothing to undo")
    }

    @Test
    fun whereNothingRunsBesideTheEngineAFileOpensWithoutTheSearch() {
        val session = Session(read(), "block")
        session.blendsAsFeatures {}
        assertEquals(1, session.part.features.size, "the opening never waits for it")
    }

    @Test
    fun aFileOpenedHasItsFilletsAsFilletsWithNothingToUndoOrSave() {
        val session = opened()
        assertEquals(1, session.part.features.size, "as read")
        session.blendsAsFeatures {}
        assertEquals(listOf("block", "Fillet"), session.part.features.map { it.name })
        assertIs<BlendFeature>(session.part.features.last().definition)
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        assertFalse(session.dirty, "nothing to save")
        assertFalse(session.canUndo, "nothing to undo")
    }

    @Test
    fun aDocumentChangedBeforeTheFilletsAreFoundIsLeftAsChanged() {
        val read = opened().document
        lateinit var late: Session
        val changing = object : Evaluations by EvaluateNow {
            override val hasBesides: Boolean get() = true

            override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) {
                val found = work()
                late.change(late.part.copy(name = "renamed"))
                done(found)
            }

            override fun <T : Any> runOpeningBehind(work: () -> T, done: (T) -> Unit) = runBehind(work, done)
        }
        late = Session(read, "block", evaluations = changing)
        late.blendsAsFeatures {}
        assertEquals(1, late.part.features.size, "left as the user changed it")
        assertEquals("renamed", late.part.name)
    }

    @Test
    fun aDocumentSavedBeforeOpensWithItsFileFilletsAsFillets() {
        val text = DocumentFormat.encode(opened().document).replace("\"version\": ${Document.VERSION}", "\"version\": 134")
        val session = Session(DocumentFormat.decode(text), "old", evaluations = behindNow)
        assertEquals(listOf("block", "Fillet"), session.part.features.map { it.name })
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        assertFalse(session.dirty, "nothing to save")
        assertFalse(session.canUndo, "nothing to undo")
    }

    @Test
    fun aDocumentSavedWithFilletsAsFilletsOpensWithItsFileChamfersAsChamfers() {
        val corner = listOf(EdgeReference(FaceReference("F1.side0"), FaceReference("F1.side1")))
        val chamfered = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
            .adding("cut", BlendFeature(corner, "2 mm", BlendShape.CHAMFER)).first
        val body = Evaluator().evaluate(chamfered).bodies.values.single()
        val step = StepExport.write("block", listOf(StepSolid("block", body)), "")
        val read = StepDocuments.read(step, "block.step", asDocument = false).document
        val text = DocumentFormat.encode(read).replace("\"version\": ${Document.VERSION}", "\"version\": 135")
        val session = Session(DocumentFormat.decode(text), "old", evaluations = behindNow)
        assertEquals(listOf("block", "Chamfer"), session.part.features.map { it.name })
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        assertFalse(session.dirty, "nothing to save")
    }

    @Test
    fun aDocumentSavedNowOpensAsSaved() {
        val session = Session(DocumentFormat.decode(DocumentFormat.encode(opened().document)), "now")
        assertEquals(listOf("block"), session.part.features.map { it.name })
    }
}
