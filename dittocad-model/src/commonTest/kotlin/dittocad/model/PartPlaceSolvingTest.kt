package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.PartPlaceSolving
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.laidOut
import dittocad.model.evaluation.partPlaceReads
import dittocad.numbers.Notation
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A link holding a part's place to a place on another part is solved where the parts are placed: the part moves along its
 * own axes to bring its origin to the place, after the parts its links read; parts whose links read each other are left
 * to the window.
 */
class PartPlaceSolvingTest {
    private val block = FeatureId("F1")

    /** A part [id], a block [height] tall, 40 mm square. */
    private fun part(id: String, height: String = "20 mm"): Part =
        Part(id = PartId(id), name = id).adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), height)).first

    private val evaluator = Evaluator()

    private fun bodiesOf(document: Document) = { id: PartId -> evaluator.evaluate(document, id).bodies }

    private fun solidsOf(document: Document) = { id: PartId -> evaluator.evaluate(document, id).solids }

    /** The top of [part]'s block, at its middle, in its own coordinates. */
    private fun topOf(document: Document, part: PartId): Anchor.OnFace {
        val bodies = bodiesOf(document)(part).laidOut()
        val solid = bodies.getValue(BodyId(block.value))
        val top = solid.faces.first { it.surface is Plane && it.normalAt(it.edges.first().startVertex.position).z > 0.99 }
        val middle = (solid.bounds.min + solid.bounds.max) * 0.5
        return assertIs(facePointAt(part, BodyId(block.value), top, middle.copy(z = solid.bounds.maxZ), bodies))
    }

    /** [document] with [held]'s place along its own [axes] linked to the top of [to]'s block, standing [offset] off it. */
    private fun linking(document: Document, held: String, to: String, axes: List<Int> = listOf(2), offset: String = ""): Document {
        val handle = SnappedHandle(PartId(held), HandleOwner.Part, axes.map(HandleNames.LOCATION::get))
        return document.linkingSnap(SnapLink(handle, topOf(document, PartId(to)), offset))
    }

    private fun solved(document: Document) = PartPlaceSolving.solved(document, solidsOf(document), { emptyMap() }, Notation.DEFAULT)

    private fun document(vararg parts: Part, places: Map<String, Transform> = emptyMap()): Document =
        Joining.placing(Document(parts = parts.toList()), places.mapKeys { PartId(it.key) })

    @Test
    fun aPartsHeightLinkedToAnotherPartsTopBringsItsOriginThere() {
        val places = mapOf("A" to Transform.translation(Vec3(0.0, 0.0, 5.0)), "B" to Transform.translation(Vec3(100.0, 3.0, -7.0)))
        val start = document(part("A", "25 mm"), part("B"), places = places)
        val linked = linking(start, "B", "A")
        val placed = solved(linked)
        assertEquals(Vec3(100.0, 3.0, 30.0), placed.places.getValue(PartId("B")).translation, "only its height, to A's top where A stands")
        assertEquals(linked.snapLinks.toSet(), placed.held, "the link held")
    }

    @Test
    fun aPartTurnedMovesAlongItsOwnAxis() {
        // Turned a quarter about X: its own Z runs along the document's -Y.
        val turned = Transform.rotation(Vec3.X, PI / 2)
        val start = document(part("A"), part("B"), places = mapOf("B" to (Transform.translation(Vec3(100.0, 0.0, 0.0)) after turned)))
        val placed = solved(linking(start, "B", "A", offset = "5 mm"))
        val at = placed.places.getValue(PartId("B"))
        val way = at.direction(Vec3.Z)
        assertEquals(-15.0, at.translation dot way, 1e-9, "its origin along its own Z at the top's, 5 mm beyond")
        assertEquals(0.0, (at.translation - way * (at.translation dot way) - Vec3(100.0, 0.0, 0.0)).length, 1e-9, "nothing else moved")
    }

    @Test
    fun aChainOfPartsIsPlacedInTheOrderTheirLinksRead() {
        // C reads B, which reads A: listed first, C is still placed after B.
        val start = document(part("A", "30 mm"), part("B"), part("C"))
        val linked = linking(linking(start, "B", "A"), "C", "B").let { it.copy(snapLinks = it.snapLinks.reversed()) }
        val placed = solved(linked)
        assertEquals(30.0, placed.places.getValue(PartId("B")).translation.z, 1e-9)
        assertEquals(50.0, placed.places.getValue(PartId("C")).translation.z, 1e-9, "on B's top where B is placed")
    }

    @Test
    fun partsWhoseLinksReadEachOtherAreLeftToTheWindow() {
        val start = document(part("A"), part("B"))
        val placed = solved(linking(linking(start, "B", "A"), "A", "B"))
        assertTrue(placed.places.isEmpty() && placed.held.isEmpty(), "neither solved")
    }

    @Test
    fun aPartsPlaceReadsEveryPartItsLinksReachInTurn() {
        val start = document(part("A"), part("B"), part("C"))
        val linked = linking(linking(start, "C", "B"), "B", "A")
        assertEquals(setOf(PartId("B"), PartId("A")), linked.partPlaceReads(PartId("C")), "B's, and A's through B's")
        assertTrue(linked.partPlaceReads(PartId("A")).isEmpty(), "A's place is held by nothing")
    }

    @Test
    fun linksSolvedAgainOnlyFromThePartsMovedPlaceThePartsAsSolvingEveryLinkDoes() {
        // C on B on A, and F on E on D: a part moved reaches the links of its own chain alone; C, itself held, moved too.
        val start = document(part("A", "30 mm"), part("B"), part("C"), part("D", "15 mm"), part("E"), part("F"))
        var linked = listOf("B" to "A", "C" to "B", "E" to "D", "F" to "E").fold(start) { at, (held, to) -> linking(at, held, to) }
        var placed = solved(linked)
        var solvedIn = placed.placedIn(linked)
        val moves = listOf("A" to Vec3(0.0, 0.0, 7.0), "D" to Vec3(3.0, 0.0, -4.0), "C" to Vec3(0.0, 9.0, 2.0), "A" to Vec3(1.0, 0.0, 0.0))
        for ((part, by) in moves) {
            val id = PartId(part)
            val moved = Joining.placing(solvedIn, mapOf(id to (Transform.translation(by) after Joining.placementOf(solvedIn, id))))
            val links = assertNotNull(placed.links)
            val counted = PartPlaceSolving.linksSolved
            val again = PartPlaceSolving.solved(moved, solidsOf(moved), { emptyMap() }, Notation.DEFAULT, links, placed to setOf(id))
            val reached = mapOf("A" to 2L, "D" to 2L, "C" to 1L).getValue(part)
            assertEquals(reached, PartPlaceSolving.linksSolved - counted, "only the links $part's move reaches solved again")
            val whole = solved(moved)
            val (partsAgain, partsWhole) = listOf(again, whole).map { it.placedIn(moved) }
            for (each in moved.parts) {
                assertEquals(
                    Joining.placementOf(partsWhole, each.id),
                    Joining.placementOf(partsAgain, each.id),
                    "${each.id} after $part moved",
                )
            }
            assertEquals(whole.held, again.held, "the same links held after $part moved")
            placed = again
            solvedIn = partsAgain
            linked = moved
        }
    }

    @Test
    fun aPlaceWrittenAsTheDragWritesIt() {
        val start = document(part("A", "20.0000004 mm"), part("B"))
        val placed = solved(linking(start, "B", "A"))
        assertEquals(20.0, placed.places.getValue(PartId("B")).translation.z, "to the notation's places, as the arrow's drag writes it")
    }
}
