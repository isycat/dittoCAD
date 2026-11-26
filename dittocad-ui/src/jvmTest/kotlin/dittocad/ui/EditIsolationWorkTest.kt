package dittocad.ui

import dittocad.kernel.boolean.Booleans
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import java.lang.management.ManagementFactory
import java.util.concurrent.Callable
import java.util.concurrent.ForkJoinPool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Change isolation (README principles): an edit of one thing costs what it would if the rest of the document did not
 * exist. The same edit is made in a small document and a large one, evaluated, meshed and searched for clashes on one
 * thread, and the work it does is counted in both: parts evaluated, bodies meshed, Booleans run,
 * pairs of parts asked whether they clash, and the bytes all of it allocates. Counted, never timed.
 *
 * The session shares its work out side by side (a body's faces are meshed so), on the pool the asking thread works in.
 * Asked from the common pool's caller, the asking thread works out only what the pool's threads leave it, more or fewer
 * faces from one edit to the next, and its bytes rose and fell by a face's at a time. Each count is made on the one
 * thread of a pool of its own, which works out every piece itself.
 */
@Alone
class EditIsolationWorkTest {
    /** What one edit cost, all of it on the test's thread. */
    private data class Work(val parts: Int, val meshed: Int, val booleans: Long, val asked: Int, val bytes: Long)

    private fun block(height: String) = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), height)

    /**
     * [count] parts, each a block: the first with four others placed half into it, one to each side, the rest in rows
     * far from them, apart from each other.
     */
    private fun partsDocument(count: Int): Document {
        val parts = (1..count).map { i -> Part().adding("block", block("10 mm")).first.copy(id = PartId("P$i"), name = "Part $i") }
        val near = listOf(listOf(0.0, 0.0), listOf(10.0, 0.0), listOf(-10.0, 0.0), listOf(0.0, 10.0), listOf(0.0, -10.0))
        val places = parts.mapIndexed { i, part ->
            val (x, y) = near.getOrNull(i) ?: listOf(100.0 + (i % ROW) * 30.0, (i / ROW) * 30.0)
            PartPlace(part.id, listOf(x, y, 0.0))
        }
        return Document(parts = parts, nextPart = count + 1, places = places)
    }

    /** One part of [count] blocks side by side, apart from each other, each a volume of its own. */
    private fun elementsDocument(count: Int): Document = Document.of(
        (0 until count).fold(Part()) { part, i ->
            val at = listOf("${(i % ROW) * 30} mm", "${(i / ROW) * 30} mm", "0 mm")
            part.adding("block ${i + 1}", block("10 mm").copy(origin = at)).first
        },
    )

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    private fun Session.counted() = Work(partsEvaluated, bodiesMeshed, Booleans.runs, clashPairsAsked, allocated())

    private operator fun Work.minus(by: Work) =
        Work(parts - by.parts, meshed - by.meshed, booleans - by.booleans, asked - by.asked, bytes - by.bytes)

    /** [work] done wholly on the one thread of a pool of its own, every piece shared out by the way on that thread too. */
    private fun <T> alone(work: () -> T): T {
        val pool = ForkJoinPool(1)
        try {
            return pool.submit(Callable(work)).get()
        } finally {
            pool.shutdown()
        }
    }

    /** What each of [EDITS] edits costs on average, [edit] making the k-th edit's document from the one before. */
    private fun perEdit(document: Document, edit: (Document, Int) -> Document): Work = alone {
        val session = Session(document, "isolated")
        session.view.enterPart(null)
        session.searchClashes()
        val step = { k: Int ->
            session.changeDocument(edit(session.document, k))
            session.searchClashes()
        }
        repeat(WARM_UP) { step(it) }
        val before = session.counted()
        repeat(EDITS) { step(WARM_UP + it) }
        val spent = session.counted() - before
        Work(
            spent.parts / EDITS,
            spent.meshed / EDITS,
            spent.booleans / EDITS,
            spent.asked / EDITS,
            spent.bytes / EDITS,
        )
    }

    private fun height(k: Int) = "${10 + k % HEIGHTS} mm"

    private fun assertIsolated(what: String, few: Work, many: Work, extra: Int, ceiling: Long) {
        val perExtra = (many.bytes - few.bytes) / extra
        println("$what: an edit among few $few, among many $many, $perExtra bytes for each one more")
        assertEquals(few.copy(bytes = 0), many.copy(bytes = 0), "$what: the same work counted among few and many")
        assertTrue(perExtra < ceiling, "$what: each one more costs an edit $perExtra bytes, over $ceiling")
    }

    @Test
    fun anEditOfOnePartAmongManyCostsWhatItDoesAmongFew() {
        val edit = { document: Document, k: Int ->
            document.updatingPart(PartId("P1")) { part -> part.updating(FeatureId("F1")) { it.copy(definition = block(height(k))) } }
        }
        // Few counted after many as well as before: the code is compiled alike for both. The four pairs' intersections
        // allocate less each time they are asked, a twelfth less a session at first, as more of them is compiled: asked
        // in sessions enough before, they cost the same among many parts as among few to the byte.
        repeat(WARM_SESSIONS) { perEdit(partsDocument(FEW), edit) }
        val many = perEdit(partsDocument(MANY_PARTS), edit)
        val few = perEdit(partsDocument(FEW), edit)
        assertEquals(1, few.parts, "the edited part alone evaluated")
        // Each clashes: told so from the meshes, then measured.
        assertEquals(4 * 2, few.asked, "the edited part's four neighbours asked again, no other pair")
        assertIsolated("parts", few, many, MANY_PARTS - FEW, BYTES_PER_PART)
    }

    @Test
    fun anEditOfOneVolumeAmongManyInOnePartCostsWhatItDoesAmongFew() {
        val edit = { document: Document, k: Int ->
            document.updatingPart(document.parts.single().id) { part ->
                part.updating(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = height(k))) }
            }
        }
        perEdit(elementsDocument(FEW), edit)
        val many = perEdit(elementsDocument(MANY), edit)
        val few = perEdit(elementsDocument(FEW), edit)
        assertEquals(1, few.meshed, "the edited block alone meshed")
        assertIsolated("volumes", few, many, MANY - FEW, BYTES_PER_VOLUME)
    }

    @Test
    fun anEditOfTheLastVolumeAmongManyInOnePartCostsWhatItDoesAmongFew() {
        val edit = { document: Document, k: Int ->
            document.updatingPart(document.parts.single().id) { part ->
                part.updating(part.features.last().id) {
                    it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = height(k)))
                }
            }
        }
        perEdit(elementsDocument(FEW), edit)
        val many = perEdit(elementsDocument(MANY), edit)
        val few = perEdit(elementsDocument(FEW), edit)
        assertEquals(1, few.meshed, "the edited block alone meshed")
        assertIsolated("the last volume", few, many, MANY - FEW, BYTES_PER_LAST_VOLUME)
    }

    private companion object {
        const val FEW = 40
        const val MANY = 400

        // Parts enough that what each costs stands out of what the four pairs' intersections allocate, which varies.
        const val MANY_PARTS = 1_000
        const val ROW = 20
        const val WARM_UP = 6
        const val EDITS = 12
        const val HEIGHTS = 3

        // What one part more may cost an edit of another part (PERF-28). Every part's box was found again and held against
        // every other's, every part's id gathered for each part evaluated, and every part's volumes listed to be bounded:
        // about 10,000 bytes a part. About 1,400 while each edit made maps of every part's result, place and evaluation,
        // and about 4 once those were carried on from the edit before with only the parts it reached changed.
        const val BYTES_PER_PART = 64L

        // Sessions of edits among few parts made before the parts are counted, so the clashing pairs' intersections are
        // compiled as far as they will be.
        const val WARM_SESSIONS = 10

        // What one volume more in the part may cost an edit of another (PERF-29). About 8,300 bytes a volume before each
        // feature's reads were found once a feature and a chain's steps were found among its own, about 3,200 once the
        // steps before the edited one were carried on, about 520 once the steps after it that read nothing it wrote were
        // taken as they stood, about 180 once the window drew the volume made anew in its place among those as found, about
        // 60 once the part's box was found again without a box made for each volume, about 40 once the order was checked
        // for the edited feature alone and the part's own volumes were drawn without being listed again.
        const val BYTES_PER_VOLUME = 64L

        // What one volume more before the edited one may cost: the part's evaluation carries the steps before it on,
        // never going through them again (PERF-29), and the window carries on what it found of the volumes they made, their
        // scene, meshes and box (window intake), about 50 bytes a volume. About 5,000 bytes a volume before both.
        const val BYTES_PER_LAST_VOLUME = 64L
    }
}
