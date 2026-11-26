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
 * A step of a part's drag in the window costs what it would if the other parts were not there (PERF-60): the drag's
 * joints solved for the part's piece, its place written alone, no part made again, the joints' placing carried on but
 * for the part's piece, none of the other parts' joints looked at, and of the parts drawn only it drawn again. The same drag among 40 parts and among 1,000,
 * counted on one thread: parts made, and the bytes each step allocates. Counted, never timed.
 */
@Alone
class DragStepWorkTest {
    /** What the steps of one drag cost, all of it on the test's thread. */
    private data class Work(val parts: Int, val bytes: Long)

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
        // The rest held in pairs, one on the other, by joints the dragged block has no part in.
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

    /** [work] done wholly on the one thread of a pool of its own. */
    private fun <T> alone(work: () -> T): T {
        val pool = ForkJoinPool(1)
        try {
            return pool.submit(Callable(work)).get()
        } finally {
            pool.shutdown()
        }
    }

    /** What each step of a drag of the first block among [count] costs on average, the drag's first steps not counted. */
    private fun perStep(count: Int): Work = alone {
        val session = Session(document(count), "dragged")
        session.view.enterPart(null)
        val part = PartId("P1")
        val face = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == part }
        session.view.select(Selection.Part(part))
        val from = faceMiddle(face) + Vec3(0.0, 0.0, ABOVE)
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(face), Ray(from, -Vec3.Z), Vec3.Z))
        val step = { k: Int -> session.dragPart(drag, Ray(from + Vec3(0.0, -1.0 - k, 0.0), -Vec3.Z)) }
        repeat(WARM_UP) { step(it) }
        val made = session.partsEvaluated
        val before = allocated()
        repeat(STEPS) { step(WARM_UP + it) }
        val bytes = (allocated() - before) / STEPS
        assertTrue(!drag.blocked, "the drag went")
        Work(session.partsEvaluated - made, bytes)
    }

    @Test
    fun aDragStepAmongAThousandPartsCostsWhatItDoesAmongForty() {
        // Among many first, so what the steps run is compiled alike for both; few counted before and after.
        perStep(MANY)
        val few = perStep(FEW)
        val many = perStep(MANY)
        val fewAgain = perStep(FEW)
        val perExtra = (many.bytes - (few.bytes + fewAgain.bytes) / 2.0) / (MANY - FEW)
        println("a drag step among $FEW parts $few, again $fewAgain, among $MANY $many: $perExtra bytes for each one more")
        assertEquals(0, few.parts, "no part made again by a step")
        assertEquals(few.parts, many.parts, "as many parts made among many as among few")
        assertTrue(perExtra <= NONE, "each part more costs a step $perExtra bytes")
    }

    private companion object {
        const val FEW = 40
        const val MANY = 1_000
        const val ROW = 20
        const val FAR = 100.0
        const val APART = 30.0
        const val ABOVE = 100.0
        const val WARM_UP = 6
        const val STEPS = 12

        // Less than a byte for each part more: none of a step's work is any part's but the dragged one's, what is left the
        // measure's own noise (it was 1 KB a part, then 16 B with the view's drawing listing every part).
        const val NONE = 1.0
    }
}
