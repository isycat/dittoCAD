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
 * exist. The same edit is made in a small document and a large one, evaluated, meshed and searched for collisions on one
 * thread, and the work it does is counted in both: parts evaluated, bodies meshed, Booleans run,
 * pairs of parts asked whether they collide, and the bytes all of it allocates around the intersections those pairs ask
 * ([Booleans.intersecting]), the same few pairs however large the document. Counted, never timed.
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

    // What the intersections the collision search asks allocated, on this thread: the same pairs whatever the document's
    // size, their bytes vary by thousands from run to run as the JIT compiles them, more than a byte for each part.
    private var inIntersections = 0L
    private var intersectionBegan = 0L

    private val intersecting = { begins: Boolean ->
        if (begins) intersectionBegan = allocated() else inIntersections += allocated() - intersectionBegan
    }

    // The bytes an edit allocates around the intersections it asks, what the rest of the document could cost it.
    private fun Session.counted() = Work(partsEvaluated, bodiesMeshed, Booleans.runs, collisionPairsAsked, allocated() - inIntersections)

    private operator fun Work.minus(by: Work) =
        Work(parts - by.parts, meshed - by.meshed, booleans - by.booleans, asked - by.asked, bytes - by.bytes)

    /** [work] done wholly on the one thread of a pool of its own, every piece shared out by the way on that thread too. */
    private fun <T> alone(work: () -> T): T {
        val pool = ForkJoinPool(1)
        Booleans.intersecting = intersecting
        try {
            return pool.submit(Callable(work)).get()
        } finally {
            Booleans.intersecting = null
            pool.shutdown()
        }
    }

    /** What each of [EDITS] edits costs on average, [edit] making the k-th edit's document from the one before. */
    private fun perEdit(document: Document, edit: (Document, Int) -> Document): Work = alone {
        val session = Session(document, "isolated")
        session.view.enterPart(null)
        session.searchCollisions()
        val step = { k: Int ->
            session.changeDocument(edit(session.document, k))
            session.searchCollisions()
        }
        repeat(WARM_UP) { step(it) }
        // What nothing holds any more collected before the edits are counted: what is listed weakly ([dittocad.kernel.geometry.AtRest])
        // is swept the same each run, never as a collection happened to come.
        ManagementFactory.getMemoryMXBean().gc()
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

    /**
     * The same work counted among [few], [many] and [more], and not a byte more for each of the [extra] more there are
     * among [more] than among [many]: what the rest of the document costs an edit stays the same however much of it there
     * is, and so is nothing. The code is compiled further from one session to the next, and an edit allocates less
     * each time as it is, by thousands of bytes in all: each is counted in turns with the other, and the least of each
     * held against the other's, what each costs once compiled as far as it will be.
     */
    private fun assertIsolated(what: String, few: Work, many: List<Work>, more: List<Work>, extra: Int) {
        val perExtra = (more.minOf { it.bytes } - many.minOf { it.bytes }).toDouble() / extra
        println("$what: an edit among few $few, among many $many, among more $more, $perExtra bytes for each one more")
        for (counted in many + more) {
            assertEquals(few.copy(bytes = 0), counted.copy(bytes = 0), "$what: the same work counted among few and many")
        }
        assertTrue(perExtra < 1.0, "$what: each one more costs an edit $perExtra bytes")
    }

    // An edit's work among [many] and among [more] counted in turns, [TURNS] times each, then among [few]; each edited
    // once before any is counted, so the code they run is compiled as far as it will be.
    private fun counted(
        few: Document,
        many: Document,
        more: Document,
        edit: (Document, Int) -> Document,
    ): Triple<Work, List<Work>, List<Work>> {
        perEdit(many, edit)
        perEdit(more, edit)
        val turns = List(TURNS) { perEdit(many, edit) to perEdit(more, edit) }
        return Triple(perEdit(few, edit), turns.map { it.first }, turns.map { it.second })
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
        val (few, many, more) = counted(partsDocument(FEW), partsDocument(MANY_PARTS), partsDocument(MORE_PARTS), edit)
        assertEquals(1, few.parts, "the edited part alone evaluated")
        // Each collisions: told so from the meshes, then measured.
        assertEquals(4 * 2, few.asked, "the edited part's four neighbours asked again, no other pair")
        assertIsolated("parts", few, many, more, MORE_PARTS - MANY_PARTS)
    }

    @Test
    fun anEditOfOneVolumeAmongManyInOnePartCostsWhatItDoesAmongFew() {
        val edit = { document: Document, k: Int ->
            document.updatingPart(document.parts.single().id) { part ->
                part.updating(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = height(k))) }
            }
        }
        perEdit(elementsDocument(FEW), edit)
        val (few, many, more) = counted(elementsDocument(FEW), elementsDocument(MANY), elementsDocument(MORE), edit)
        assertEquals(1, few.meshed, "the edited block alone meshed")
        assertIsolated("volumes", few, many, more, MORE - MANY)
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
        val (few, many, more) = counted(elementsDocument(FEW), elementsDocument(MANY), elementsDocument(MORE), edit)
        assertEquals(1, few.meshed, "the edited block alone meshed")
        assertIsolated("the last volume", few, many, more, MORE - MANY)
    }

    private companion object {
        const val FEW = 40
        const val MANY = 400

        // So many more that what an edit allocates, which varies by a few thousand bytes as more of what it runs is
        // compiled, is under a byte for each.
        const val MORE = 1_600
        const val MORE_PARTS = 3_000

        // Parts enough that what each costs stands out of what the four pairs' intersections allocate, which varies.
        const val MANY_PARTS = 1_000
        const val ROW = 20
        const val WARM_UP = 6

        // Turns of an edit among many and among more, the least of each counted: as many as the code takes to be compiled
        // as far as it will be, its bytes no longer falling.
        const val TURNS = 3
        const val EDITS = 12
        const val HEIGHTS = 3

        // Sessions of edits among few parts made before the parts are counted, so the colliding pairs' intersections are
        // compiled as far as they will be.
        const val WARM_SESSIONS = 10
    }
}
