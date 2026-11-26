package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Part
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Ray
import java.lang.management.ManagementFactory
import java.util.concurrent.Callable
import java.util.concurrent.ForkJoinPool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A part's drag begins for what changed since the last drag began, whatever else the document holds (PERF-60): the
 * other parts' boxes the snapping and the clash lookups go down are kept from drag to drag, the part moved by the last
 * drag alone boxed again, and nothing of any other part is read. The same second drag among 40 parts and among 1,000,
 * counted on one thread: parts boxed, and the bytes its press and first step allocate. Counted, never timed.
 */
@Alone
class DragStartWorkTest {
    /** What a drag's press and first step cost, all of it on the test's thread. */
    private data class Work(val boxed: Int, val lookedAt: Int, val bytes: Long)

    /** [count] blocks: the first at the origin, the rest in rows far from it and from each other, in pairs joined. */
    private fun document(count: Int): Document {
        val parts = (1..count).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i")
        }
        val places = parts.mapIndexed { i, part ->
            val (x, y) = if (i == 0) listOf(0.0, 0.0) else listOf(FAR + (i % ROW) * APART, (i / ROW) * APART)
            PartPlace(part.id, listOf(x, y, 0.0))
        }
        val joints = (1 until count - 1 step 2).map { i ->
            Joint(
                "Joint $i",
                PartFace(parts[i].id, FaceReference("F1.top")),
                PartFace(parts[i + 1].id, FaceReference("F1.bottom")),
                JointKind.MATE,
            )
        }
        return Document(parts = parts, nextPart = count + 1, places = places, joints = joints)
    }

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    private fun <T> alone(work: () -> T): T {
        val pool = ForkJoinPool(1)
        try {
            return pool.submit(Callable(work)).get()
        } finally {
            pool.shutdown()
        }
    }

    /** One drag of the first block among [count], let go: then what the press and first step of the next one cost. */
    private fun secondStart(count: Int): Work = alone {
        val session = Session(document(count), "dragged")
        session.view.enterPart(null)
        val part = PartId("P1")
        session.view.select(Selection.Part(part))
        val drag = { k: Int ->
            val face = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == part }
            val from = faceMiddle(face) + Vec3(0.0, 0.0, ABOVE)
            val drag = assertNotNull(session.partDragAt(Pick.OnFace(face), Ray(from, -Vec3.Z), Vec3.Z))
            session.dragPart(drag, Ray(from + Vec3(0.0, -1.0 - k, 0.0), -Vec3.Z))
            drag
        }
        repeat(LET_GO) {
            val first = drag(it)
            assertTrue(!first.blocked, "the first drag went")
            session.endGesture()
            session.searchClashes()
        }
        val face = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == part }
        val from = faceMiddle(face) + Vec3(0.0, 0.0, ABOVE)
        val before = allocated()
        val next = assertNotNull(session.partDragAt(Pick.OnFace(face), Ray(from, -Vec3.Z), Vec3.Z))
        session.dragPart(next, Ray(from + Vec3(0.0, -1.0, 0.0), -Vec3.Z))
        val bytes = allocated() - before
        assertTrue(!next.blocked, "the second drag went")
        val boxes = assertNotNull(session.keptBoxes)
        Work(boxes.partsBoxed, boxes.partsLookedAt, bytes)
    }

    @Test
    fun aDragAmongAThousandPartsBeginsForWhatItDoesAmongForty() {
        secondStart(MANY)
        val few = secondStart(FEW)
        val many = secondStart(MANY)
        val fewAgain = secondStart(FEW)
        val perExtra = (many.bytes - (few.bytes + fewAgain.bytes) / 2.0) / (MANY - FEW)
        println("a drag's start among $FEW parts $few, again $fewAgain, among $MANY $many: $perExtra bytes for each one more")
        assertEquals(1, few.boxed, "the part the last drag moved alone boxed again")
        assertEquals(few.boxed, many.boxed, "as many parts boxed among many as among few")
        assertEquals(few.lookedAt, many.lookedAt, "as many parts looked at among many as among few")
        assertTrue(perExtra <= NONE, "each part more costs a drag's start $perExtra bytes")
    }

    private companion object {
        const val FEW = 40
        const val MANY = 1_000
        const val ROW = 20
        const val FAR = 100.0
        const val APART = 30.0
        const val ABOVE = 100.0

        // Drags let go before the one counted: the kept boxes found by the first, carried on by the rest.
        const val LET_GO = 3

        // Less than a byte for each part more: what is left the measure's own noise.
        const val NONE = 1.0
    }
}
