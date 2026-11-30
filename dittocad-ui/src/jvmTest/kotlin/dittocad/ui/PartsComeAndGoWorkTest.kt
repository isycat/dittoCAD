package dittocad.ui

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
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
import dittocad.model.evaluation.instancingPart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A part added or taken away costs what that part does, whatever else the document holds (change isolation): the
 * evaluation, the joints' placing, the parts' boxes a drag goes down and those the collision search goes down are carried
 * on with that part put in or taken out, never found again from every part. The same add and the same removal among 40
 * parts and among 400, counted: parts evaluated, parts looked at and boxed for a drag, parts held against the others for
 * collisions. What each finds is what a session opened on the document as it then is finds, and an instance whose source
 * is taken away still holds what it held.
 */
class PartsComeAndGoWorkTest {
    /** What a change of the parts cost. */
    private data class Work(val evaluated: Int, val lookedAt: Int, val boxed: Int, val held: Int, val goneOver: Int)

    private fun block(id: Int) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
        .copy(id = PartId("P$id"), name = "Part $id")

    /**
     * [count] blocks: the first two half in each other, the third and fourth joined one on the other, an instance of the
     * fifth beside it, the rest in rows far from them and from each other.
     */
    private fun document(count: Int): Document {
        val parts = (1..count).map(::block)
        val places = parts.mapIndexed { i, part ->
            val (x, y) = if (i < 2) listOf(i * 10.0, 0.0) else listOf(FAR + (i % ROW) * APART, (i / ROW) * APART)
            PartPlace(part.id, listOf(x, y, 0.0))
        }
        val joint = Joint(
            "Joint",
            PartFace(PartId("P3"), FaceReference("F1.top")),
            PartFace(PartId("P4"), FaceReference("F1.bottom")),
            JointKind.MATE,
        )
        return Document(parts = parts, nextPart = count + 1, places = places, joints = listOf(joint))
            .instancingPart(PartId("P5"), "Instance", Transform.translation(Vec3(0.0, APART / 2, 0.0))).first
    }

    /** A session on [document] at rest: evaluated, its collisions found and a drag's boxes asked for once. */
    private fun opened(document: Document): Session = Session(document, "parts").also {
        it.view.enterPart(null)
        it.searchCollisions()
        it.placedBoxes()
    }

    /** What [change] costs a session opened on [document], and the session after it. */
    private fun changed(document: Document, change: Session.() -> Unit): Pair<Work, Session> {
        val session = opened(document)
        val (evaluated, held, goneOver) = Triple(session.partsEvaluated, session.collisionPartsHeld, session.partsGoneOver)
        session.change()
        session.searchCollisions()
        val boxes = session.placedBoxes()
        val work = Work(
            session.partsEvaluated - evaluated,
            boxes.partsLookedAt,
            boxes.partsBoxed,
            session.collisionPartsHeld - held,
            session.partsGoneOver - goneOver,
        )
        return work to session
    }

    /** [session] finds what a session opened on its document finds: the parts' results, places, collisions and boxes. */
    private fun assertAsOpened(session: Session, what: String) {
        val fresh = opened(session.document)
        assertEquals(fresh.document.parts.map { it.id }, session.document.parts.map { it.id }, "$what: the parts")
        for (part in fresh.document.parts) {
            val (was, now) = fresh.resultOf(part.id) to session.resultOf(part.id)
            assertEquals(was.evaluation.bodies.keys, now.evaluation.bodies.keys, "$what: ${part.id}'s volumes")
            assertEquals(was.colours, now.colours, "$what: ${part.id}'s colours")
            val bounds = { result: Session.PartResult -> result.evaluation.bodies.values.map { it.bounds } }
            assertEquals(bounds(was), bounds(now), "$what: ${part.id}'s volumes' bounds")
        }
        val placements = { opened: Session -> opened.evaluated.placing?.joined?.placements }
        assertEquals(placements(fresh), placements(session), "$what: where the parts stand")
        assertEquals(fresh.collisions().map { it.a to it.b }, session.collisions().map { it.a to it.b }, "$what: the collisions")
        val everywhere = Aabb(Vec3(-FAR, -FAR, -FAR), Vec3(FAR * 3, FAR * 3, FAR))
        assertEquals(near(fresh, everywhere), near(session, everywhere), "$what: the parts' boxes a drag goes down")
    }

    private fun near(session: Session, box: Aabb): Map<PartId, Aabb> = HashMap<PartId, Aabb>().also { found ->
        session.placedBoxes().overlapping(box, 0.0) { part, entry -> found[part] = entry.box }
    }

    @Test
    fun aPartAddedCostsWhatItDoesAmongFewPartsAndMany() {
        val (few, fewAfter) = changed(document(FEW)) { addPart() }
        val (many, manyAfter) = changed(document(MANY)) { addPart() }
        assertEquals(few, many, "a part added among $FEW parts and among $MANY")
        assertTrue(many.lookedAt <= 2 && many.held <= 2, "only the part added is looked at: $many")
        assertAsOpened(fewAfter, "added among few")
        assertAsOpened(manyAfter, "added among many")
    }

    /** Holds [change] to cost the same among [FEW] parts and [MANY], only what it put in looked at, and to find what opening finds. */
    private fun assertCostsWhatItAdds(what: String, change: Session.() -> Unit) {
        val (few, fewAfter) = changed(document(FEW), change)
        val (many, manyAfter) = changed(document(MANY), change)
        assertEquals(few, many, "$what among $FEW parts and among $MANY")
        assertAsOpened(fewAfter, "$what among few")
        assertAsOpened(manyAfter, "$what among many")
    }

    @Test
    fun aPartPastedAsACopyCostsWhatItDoesAmongFewPartsAndMany() = assertCostsWhatItAdds("a part pasted as a copy") {
        CopiedPart(document.part(PartId("P7"))).pasteIn(Workspace(this))
    }

    @Test
    fun anInstanceOfAPartCostsWhatItDoesAmongFewPartsAndMany() = assertCostsWhatItAdds("an instance of a part") {
        instancePart(PartId("P7"))
    }

    @Test
    fun aDocumentOfOnePartImportedCostsWhatItDoesAmongFewPartsAndMany() = assertCostsWhatItAdds("one part imported") {
        importDocument("one.dittocad", "One", Document(parts = listOf(block(1)), nextPart = 2))
    }

    @Test
    fun aDocumentOfSeveralPartsImportedCostsWhatItDoesAmongFewPartsAndMany() = assertCostsWhatItAdds("an assembly imported") {
        val source = document(SEVERAL)
        importDocument("several.dittocad", "Several", source.copy(parts = source.parts.filter { it.link == null }))
    }

    @Test
    fun aPartEditedCostsWhatItDoesAmongFewPartsAndMany() = assertCostsWhatItAdds("a part edited") {
        changeDocument(
            document.updatingPart(PartId("P7")) {
                it.adding("more", ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "30 mm")).first
            },
        )
    }

    @Test
    fun aSourceEditedCostsWhatItDoesAmongFewPartsAndMany() = assertCostsWhatItAdds("an instance's source edited") {
        changeDocument(
            document.updatingPart(PartId("P5")) {
                it.adding("more", ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "30 mm")).first
            },
        )
    }

    @Test
    fun aPartTakenAwayCostsWhatItDoesAmongFewPartsAndMany() {
        // The last part block taken away: no part after it stands elsewhere among them.
        val last = { session: Session -> session.document.parts.last { it.link == null }.id }
        val (few, fewAfter) = changed(document(FEW)) { removePart(last(this)) }
        val (many, manyAfter) = changed(document(MANY)) { removePart(last(this)) }
        assertEquals(few, many, "a part taken away among $FEW parts and among $MANY")
        assertTrue(many.evaluated == 0 && many.boxed == 0, "nothing made or boxed for a part taken away: $many")
        assertAsOpened(fewAfter, "taken away among few")
        assertAsOpened(manyAfter, "taken away among many")
    }

    @Test
    fun aJoinedPartTakenAwayPlacesOnlyItsJointsPiecesAgainAmongFewPartsAndMany() {
        // The fourth part, joined on the third: its joint goes with it, the third left joined to none. The parts after it
        // keep their colours, none shown anew.
        val placedAfter = { count: Int ->
            val (work, after) = changed(document(count)) { removePart(PartId("P4")) }
            assertAsOpened(after, "a joined part taken away among $count")
            work to after.evaluated.placing?.joined?.partsPlaced
        }
        val (few, many) = placedAfter(FEW) to placedAfter(MANY)
        assertEquals(few, many, "a joined part taken away among $FEW parts and among $MANY")
        assertEquals(2, many.second, "only the parts of its joint's piece placed again")
        assertTrue(many.first.evaluated == 0 && many.first.lookedAt <= 1, "nothing made, only the part taken away looked at: ${many.first}")
    }

    /** Work behind the engine, run as the window would between frames: a collision search tells how it goes. */
    private class Behind : Evaluations {
        val waiting = ArrayDeque<() -> Unit>()

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = done(Result.success(work()))

        override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) {
            waiting.addLast { done(work()) }
        }

        override val hasBesides: Boolean get() = true

        fun drain() {
            while (waiting.isNotEmpty()) waiting.removeFirst()()
        }
    }

    @Test
    fun aCollisionSearchBehindTheEngineTellsWhatItAsksOfFewPartsAndMany() {
        // What the search an added part begins goes over to tell its bodies not meshed yet: the parts its pairs read.
        val tallied = { count: Int ->
            val behind = Behind()
            val session = Session(document(count), "told", evaluations = behind).also { it.view.enterPart(null) }
            behind.drain()
            val before = session.collisionPartsTallied
            session.addPart()
            behind.drain()
            session.collisionPartsTallied - before
        }
        assertEquals(tallied(FEW), tallied(MANY), "parts gone over to tell of a search among $FEW parts and among $MANY")
    }

    @Test
    fun aSourceTakenAwayLeavesItsInstanceHoldingWhatItHeld() {
        val (_, after) = changed(document(FEW)) { removePart(PartId("P5")) }
        val instance = after.document.parts.single { it.name == "Instance" }
        assertEquals(null, instance.link, "the instance holds its own elements once its source is gone")
        assertTrue(after.resultOf(instance.id).evaluation.bodies.isNotEmpty(), "and is made as its source was")
        assertAsOpened(after, "a source taken away")
    }

    @Test
    fun aPartTakenAwayFromAmongThemLeavesThoseAfterItColouredAsOpeningColoursThem() {
        val (_, after) = changed(document(FEW)) { removePart(PartId("P2")) }
        assertAsOpened(after, "the second part taken away")
    }

    private companion object {
        const val FEW = 40
        const val MANY = 400
        const val FAR = 1_000.0
        const val APART = 60.0
        const val ROW = 20
        const val SEVERAL = 6
    }
}
