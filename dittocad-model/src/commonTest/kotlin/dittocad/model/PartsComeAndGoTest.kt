package dittocad.model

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
import dittocad.model.document.joining
import dittocad.model.document.placing
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Parts taken away, added, placed and joined, one edit after another, each list edited where it stands and what is
 * found by part carried on, places renumbered as they are asked for: each document finds what one made afresh from its
 * lists finds.
 */
class PartsComeAndGoTest {
    private fun joint(a: PartId, b: PartId) =
        Joint("Joint", PartFace(a, FaceReference("F1.top")), PartFace(b, FaceReference("F1.bottom")), JointKind.MATE)

    private fun document(count: Int): Document {
        val parts = (1..count).map { Part(PartId("P$it"), "Part $it") }
        val places = parts.map { PartPlace(it.id, listOf(it.id.value.drop(1).toDouble(), 0.0, 0.0)) }
        val joints = (1 until count step 3).map { joint(PartId("P$it"), PartId("P${it + 1}")) }
        // Two patterns: of the first part, copies a third of the parts; of the second and third, a few after them.
        val row = PatternWay.Row(listOf(1.0, 0.0, 0.0), "10 mm", 2)
        val third = count / 3
        val patterns = listOf(
            PartPattern("first", listOf(PartId("P1")), row, (4..third).map { PatternCopy(it, PartId("P1"), PartId("P$it")) }),
            PartPattern(
                "second",
                listOf(PartId("P2"), PartId("P3")),
                row,
                (third + 1..third + 3).map {
                    PatternCopy(1, PartId("P2"), PartId("P$it"))
                },
            ),
        )
        return Document(parts = parts, nextPart = count + 1, places = places, joints = joints, patterns = patterns)
    }

    /** [document] without [part], as going through every list takes it away. */
    private fun wholly(document: Document, part: PartId): Document = document.copy(
        parts = document.parts.filterNot { it.id == part },
        joints = document.joints.filterNot { it.a.part == part || it.b.part == part },
        places = document.places.filterNot { it.part == part },
        patterns = document.patterns.filterNot {
            part in it.sources
        }.map { it.copy(copies = it.copies.filterNot { copy -> copy.part == part }) },
    )

    /** What [document] finds by part, each found now so the next edit carries it on. */
    private fun found(document: Document) = listOf(
        document.partsById,
        document.partPlaces,
        document.placesByPart,
        document.placeIndex,
        document.jointsByPart,
        document.linkedTo,
        document.patternOfCopy,
    )

    @Test
    fun partsTakenAwayAddedPlacedAndJoinedFindWhatADocumentMadeAfreshFinds() {
        val random = Random(5)
        for (count in listOf(10, 40, 100)) {
            var document = document(count)
            found(document)
            repeat(80) { step ->
                val ids = document.parts.map { it.id }
                document = when (random.nextInt(4)) {
                    0 -> ids[random.nextInt(ids.size)].let { part ->
                        document.removingPart(part).also { removed ->
                            val whole = wholly(document, part)
                            assertEquals(whole.patterns, removed.patterns, "$count parts, step $step: the patterns without $part")
                            assertEquals(whole.joints, removed.joints, "$count parts, step $step: the joints without $part")
                            assertEquals(whole.places, removed.places, "$count parts, step $step: the places without $part")
                        }
                    }
                    1 -> document.addingPart("added $step").first
                    2 -> {
                        val part = ids[random.nextInt(ids.size)]
                        document.placing(listOf(PartPlace(part, listOf(step.toDouble(), 1.0, 0.0))))
                    }
                    else -> document.joining(listOf(joint(ids[random.nextInt(ids.size)], ids[random.nextInt(ids.size)])))
                }
                // Made afresh from the same lists: nothing carried.
                val fresh = document.copy()
                found(fresh).zip(found(document)).forEachIndexed { which, (was, now) ->
                    assertEquals(was, now, "$count parts, step $step: ${NAMES[which]}")
                }
                assertEquals(document.parts.size, document.partPlaces.size, "$count parts, step $step: a place for each part")
            }
        }
    }

    @Test
    fun copiesAndSourcesOfPatternsTakenAwayLeaveThePatternsGoingThroughEveryListLeaves() {
        var document = document(60)
        found(document)
        // A copy of each pattern, the second pattern's source, a copy of the first, then the first's source.
        for (part in listOf("P10", "P22", "P2", "P5", "P1", "P3").map(::PartId)) {
            val removed = document.removingPart(part)
            assertEquals(wholly(document, part).patterns, removed.patterns, "the patterns without $part")
            found(removed.copy()).zip(found(removed)).forEachIndexed { which, (was, now) ->
                assertEquals(was, now, "without $part: ${NAMES[which]}")
            }
            document = removed
        }
        assertEquals(emptyList(), document.patterns, "both patterns gone with their sources")
    }

    private companion object {
        val NAMES =
            listOf(
                "parts by id",
                "parts' places",
                "places by part",
                "where each place stands",
                "joints by part",
                "parts linked to each",
                "copies' patterns",
            )
    }
}
