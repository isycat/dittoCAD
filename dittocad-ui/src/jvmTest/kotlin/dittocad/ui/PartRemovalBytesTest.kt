package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.FaceReference
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Part
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.PartPattern
import dittocad.model.document.PartPlace
import dittocad.model.document.PatternCopy
import dittocad.model.document.PatternWay
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A part taken away costs what that part does, whatever else the document holds (change isolation): its entries are
 * taken out of the lists of parts, places and joints where they stand, every other shared, and what is found by part is
 * carried on, places after it renumbered as they are asked for, a pattern's copy taken out of it so too. Counted in
 * bytes among 40 parts and among 400.
 */
@Alone
class PartRemovalBytesTest {
    private fun document(count: Int): Document {
        val parts = (1..count).map { Part(PartId("P$it"), "Part $it") }
        val places = parts.mapIndexed { i, part -> PartPlace(part.id, listOf(i * 30.0, 0.0, 0.0)) }
        val joint =
            Joint(
                "Joint",
                PartFace(PartId("P3"), FaceReference("F1.top")),
                PartFace(PartId("P4"), FaceReference("F1.bottom")),
                JointKind.MATE,
            )
        // A pattern of the first part whose copies are every part from the fifth on.
        val copies = (5..count).map { PatternCopy(it - 4, PartId("P1"), PartId("P$it")) }
        val pattern = PartPattern("pattern", listOf(PartId("P1")), PatternWay.Row(listOf(1.0, 0.0, 0.0), "30 mm", copies.size + 1), copies)
        return Document(parts = parts, nextPart = count + 1, places = places, joints = listOf(joint), patterns = listOf(pattern))
    }

    // What is found by part in [document], found now so the next edit carries it on.
    private fun found(document: Document, part: PartId) = listOf(
        document.partPlaces[part],
        document.placesByPart[part],
        document.jointsByPart[part],
        document.partsById[part],
        document.patternOfCopy[part],
    )

    /**
     * The bytes taking part [part] away from a document of [count] parts allocates, and reading what is found by part
     * after it: a part and a pattern's copy taken away first, as an edit before it makes the lists trees once.
     */
    private fun removalBytes(count: Int, part: PartId): Long {
        val document = document(count).also {
            found(it, part)
        }.removingPart(PartId("P2")).removingPart(PartId("P6")).also { found(it, part) }
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val before = threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
        val removed = document.removingPart(part)
        val read = listOf(PartId("P3"), PartId("P9")).map { found(removed, it) }
        val bytes = threads.getThreadAllocatedBytes(Thread.currentThread().threadId()) - before
        assertTrue(read.all { it[0] != null && it[3] != null }, "the parts left are found")
        assertEquals(document.parts.filter { it.id != part }, removed.parts, "the parts left, in their order")
        assertEquals(removed.parts.indices.toList(), removed.parts.map { removed.partPlaces.getValue(it.id) }, "each part's place")
        return bytes
    }

    @Test
    fun takingAPartAwayCopiesNoListAmongFewPartsAndMany() {
        // Warmed, so the classes the first removal loads are not counted.
        removalBytes(FEW, PartId("P4"))
        // A joined part, and a pattern's copy.
        for (part in listOf(PartId("P4"), PartId("P8"))) {
            val (few, many) = removalBytes(FEW, part) to removalBytes(MANY, part)
            assertTrue(
                many - few < MANY - FEW,
                "$part taken away: $few bytes among $FEW parts, $many among $MANY, under a byte for each part more",
            )
        }
    }

    private companion object {
        const val FEW = 40
        const val MANY = 400
    }
}
