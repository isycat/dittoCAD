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
 * other parts' boxes the snapping and the collision lookups go down are kept from drag to drag, the part moved by the last
 * drag alone boxed again, and nothing of any other part is read. The same second drag among 40 parts and among 1,000,
 * counted on one thread: parts boxed, and the bytes its press and first step allocate. Counted, never timed.
 */
@Alone
class DragStartWorkTest {
    /** What a drag's press and first step cost, all of it on the test's thread. */
    private data class Work(val boxed: Int, val lookedAt: Int, val related: Long, val bytes: Long)

    /** [count] blocks: the first at the origin, the rest in rows far from it and from each other, in pairs joined one on the other. */
    private fun document(count: Int): Document {
        val parts = (1..count).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i")
        }
        // Each pair stacked, the second block's bottom on the first's top, as their joint holds them.
        val places = parts.mapIndexed { i, part ->
            val under = if (i > 1 && i % 2 == 0) i - 1 else i
            val (x, y) = if (i == 0) listOf(0.0, 0.0) else listOf(FAR + (under % ROW) * APART, (under / ROW) * APART)
            PartPlace(part.id, listOf(x, y, if (under == i) 0.0 else HIGH))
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

    /** Drags of [part] among [count] blocks, let go: then what the press and first step of each next one cost, on average. */
    private fun secondStart(count: Int, part: PartId): Work = alone {
        val session = Session(document(count), "dragged")
        session.view.enterPart(null)
        session.view.select(Selection.Part(part))
        val drag = { k: Int ->
            val face = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == part }
            val from = session.drawnMiddle(face) + Vec3(0.0, 0.0, ABOVE)
            val drag = assertNotNull(session.partDragAt(Pick.OnFace(face), Ray(from, -Vec3.Z), Vec3.Z))
            session.dragPart(drag, Ray(from + Vec3(0.0, -1.0 - k, 0.0), -Vec3.Z))
            drag
        }
        repeat(LET_GO) {
            val first = drag(it)
            assertTrue(!first.blocked, "the first drag went")
            session.endGesture()
            session.searchCollisions()
        }
        // Each drag counted is its press and first step alone, its letting go not; their average.
        var bytes = 0L
        var next: PartDrag? = null
        repeat(COUNTED) {
            val face = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == part }
            val from = session.drawnMiddle(face) + Vec3(0.0, 0.0, ABOVE)
            val before = allocated()
            val counted = assertNotNull(session.partDragAt(Pick.OnFace(face), Ray(from, -Vec3.Z), Vec3.Z))
            session.dragPart(counted, Ray(from + Vec3(0.0, -1.0, 0.0), -Vec3.Z))
            bytes += allocated() - before
            assertTrue(!counted.blocked, "the drag counted went")
            next = counted
            session.endGesture()
            session.searchCollisions()
        }
        val boxes = assertNotNull(session.keptBoxes)
        Work(boxes.partsBoxed, boxes.partsLookedAt, assertNotNull(next?.dragging).jointsRelated, bytes / COUNTED)
    }

    /** The same second drag of [part] among [FEW] and [MANY] blocks, among many first so what runs is compiled alike. */
    private fun among(part: PartId): Triple<Work, Work, Double> {
        secondStart(MANY, part)
        val few = secondStart(FEW, part)
        val many = secondStart(MANY, part)
        val fewAgain = secondStart(FEW, part)
        val perExtra = (many.bytes - (few.bytes + fewAgain.bytes) / 2.0) / (MANY - FEW)
        println("$part's drag starts among $FEW parts $few, again $fewAgain, among $MANY $many: $perExtra bytes for each one more")
        return Triple(few, many, perExtra)
    }

    @Test
    fun aDragAmongAThousandPartsBeginsForWhatItDoesAmongForty() {
        val (few, many, perExtra) = among(PartId("P1"))
        assertEquals(1, few.boxed, "the part the last drag moved alone boxed again")
        assertEquals(few.boxed, many.boxed, "as many parts boxed among many as among few")
        assertEquals(few.lookedAt, many.lookedAt, "as many parts looked at among many as among few")
        assertTrue(perExtra <= NONE, "each part more costs a drag's start $perExtra bytes")
    }

    @Test
    fun aJointedPartsDragAsksOnlyThePiecesThatChangedWhetherTheyHold() {
        // The second block is joined to the third: its drag asks whether the other pieces' joints hold.
        val (few, many, perExtra) = among(PartId("P2"))
        assertEquals(few.related, many.related, "as many joints related among many as among few")
        assertTrue(perExtra <= NONE, "each part more costs a jointed drag's start $perExtra bytes")
    }

    private companion object {
        const val FEW = 40
        const val MANY = 1_000
        const val ROW = 20
        const val FAR = 100.0
        const val APART = 30.0
        const val ABOVE = 100.0
        const val HIGH = 10.0

        // Drags let go before the one counted: the kept boxes found by the first, carried on by the rest.
        const val LET_GO = 3

        // Drags counted, each after the last was let go.
        const val COUNTED = 6

        // Less than a byte for each part more: what is left the measure's own noise.
        const val NONE = 1.0
    }
}
