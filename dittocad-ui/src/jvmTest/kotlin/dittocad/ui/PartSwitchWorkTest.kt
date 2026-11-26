package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import kotlinx.coroutines.runBlocking
import java.lang.management.ManagementFactory
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Opening a part of many and going back to the whole costs about the same however many other parts stand about it: the
 * others stand where the assembly places them wherever the view stands, so none of them is placed again, and what the
 * pointer looks things up in is kept for them. Each switch on the RC buggy placed the 641 others again and found their
 * edges and corners again, about 320 MB (PERF-67). Counted in the bytes every thread allocates for a switch, the
 * drawing made and what the pointer looks things up in made ready as the viewport makes it; never timed.
 */
@Alone
class PartSwitchWorkTest {
    /** [parts] blocks in rows of [ROW], each standing elsewhere. */
    private fun documentOf(parts: Int): Document {
        val blocks = (1..parts).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i")
        }
        val places = blocks.mapIndexed { i, part -> PartPlace(part.id, listOf(i % ROW * 30.0, i / ROW * 30.0, i * 1.0)) }
        return Document(parts = blocks, nextPart = parts + 1, places = places)
    }

    /** The drawing made, and what the pointer looks things up in made ready, as the viewport makes them for a new scene. */
    private fun shown(session: Session) {
        val scene = session.view.shown
        val picks = session.view.picks
        picks.pickingOf(scene).warm { true }
        runBlocking { picks.pickablesOf(scene).warm() }
        picks.snapsOf(scene).warm { true }
    }

    /** The bytes a switch allocates, one of the first [opened] parts opened in turn and the whole gone back to, among [parts]. */
    private fun switches(parts: Int, opened: Int): Long {
        val document = documentOf(parts)
        val engineRuns = Executors.newSingleThreadExecutor()
        val handed = ConcurrentLinkedQueue<() -> Unit>()
        val session = Session(document, "blocks", null, EngineThread(deliver = { handed.add(it) }, engine = engineRuns))
        val settle = { while (session.evaluating || handed.isNotEmpty()) handed.poll()?.invoke() ?: Thread.sleep(1) }
        settle()
        session.view.enterPart(null)
        settle()
        shown(session)
        // The same few parts opened in turn among few parts and many, each left for the whole.
        val opening = document.parts.take(opened).map { it.id }
        var at = 0
        val switch = {
            session.view.enterPart(opening[at++ % opening.size])
            settle()
            shown(session)
            session.view.enterPart(null)
            settle()
            shown(session)
        }
        repeat(WARM_UP) { switch() }
        val before = allocated()
        repeat(SWITCHES) { switch() }
        val bytes = (allocated() - before) / SWITCHES
        engineRuns.shutdown()
        return bytes
    }

    // The bytes every live thread has allocated.
    private fun allocated(): Long = (ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean).totalThreadAllocatedBytes

    /** The part the whole is seen from, opened and left: the others drawn by the very same list, nothing of them made. */
    @Test
    fun thePartSeenFromOpenedAndLeftCostsTheSameAmongManyPartsAsAmongFew() {
        val few = switches(FEW, 1)
        val many = switches(MANY, 1)
        val perPart = (many - few) / (MANY - FEW)
        println("the part seen from opened and left: $few bytes among $FEW parts, $many among $MANY; $perPart bytes a part more")
        assertTrue(perPart < SAME_PER_PART, "each part more costs the part seen from opened and left $perPart bytes, over $SAME_PER_PART")
    }

    /** Parts opened in turn, each left: the part left joins the others, the part opened leaves them, no other is placed. */
    @Test
    fun partsOpenedInTurnCostAboutTheSameAmongManyPartsAsAmongFew() {
        val few = switches(FEW, OPENED)
        val many = switches(MANY, OPENED)
        val perPart = (many - few) / (MANY - FEW)
        println("parts opened in turn and left: $few bytes among $FEW parts, $many among $MANY; $perPart bytes a part more")
        assertTrue(perPart < TURN_PER_PART, "each part more costs a part opened in turn and left $perPart bytes, over $TURN_PER_PART")
    }

    private companion object {
        const val FEW = 20
        const val MANY = 200
        const val ROW = 20
        const val OPENED = 4
        const val WARM_UP = 8
        const val SWITCHES = 16

        // Nothing of the other parts is made: they are the same list of the same bodies. Every other part was placed again
        // at each switch, its volumes and meshes moved, and its edges and corners found again: 25,315 bytes a part.
        const val SAME_PER_PART = 50L

        // The others stand as they were, none placed again or picked again; the lists and indexes of them, which the part
        // left joins and the part opened leaves, are made again: 1,492 bytes a part, which PERF-67 goes on to take away.
        // Every other part was placed again at each switch and its edges and corners found again: 25,315 bytes a part.
        const val TURN_PER_PART = 2_000L
    }
}
