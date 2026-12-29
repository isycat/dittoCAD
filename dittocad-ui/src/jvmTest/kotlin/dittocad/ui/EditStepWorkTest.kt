package dittocad.ui

import com.isycat.compose.ditto.DarkColors
import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartLink
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a step of an edit makes again on the window's thread, counted: the edges kept picked are found again in what
 * the viewport looks picks up in, made once for the scene (never a second, fresh one for the whole scene), and each
 * part's bodies are sorted out once, however many rows ask and while only the part edited changes (the RC buggy, editing a chamfer while turning,
 * ran at 50 frames a second).
 */
class EditStepWorkTest {
    private fun box(x: Int, width: Int = 10) =
        ExtrudeFeature(ProfileDefinition.Rectangle("$width mm", "10 mm"), "10 mm", origin = listOf("$x mm", "0 mm", "0 mm"))

    @Test
    fun aStepChecksOnlyTheMarksOfTheInstanceThatFollows() {
        fun checked(count: Int): Long {
            val (part, element) = Part().addingElement("blocks", joined = false)
            val source = part.adding("block", box(20), element = element).first
            val others = (2..count).map { i -> Part(id = PartId("P$i"), name = "Part $i").adding("block", box(20 * i)).first }
            val copy = Part(id = PartId("C1"), name = "Copy", link = PartLink(source.id))
            val session = Session(Document(parts = listOf(source) + others + copy, nextPart = count + 1), "blocks")
            session.view.enterPart(source.id)
            session.view.enter(element)
            val kept = MarksKept()
            val lit = Highlights(emptyList(), emptyList(), emptySet(), whole = false)
            fun marks(cache: MarksKept?) = with(session.view) { marksOf(shown, lit, reacher(), DarkColors, seesThrough(), cache) }
            fun width() = session.resultOf(copy.id).evaluation.bodies.values.single().bounds.max.x
            marks(kept)
            val before = kept.afterChecked
            assertTrue(before >= count)
            val was = width()
            session.update(FeatureId("F1")) { it.copy(definition = box(20, 12)) }
            assertTrue(width() > was)
            assertEquals(marks(null).toList(), marks(kept).toList())
            return kept.afterChecked - before
        }
        val few = checked(10)
        assertTrue(few <= 1, "$few other bodies checked for one instance")
        assertEquals(few, checked(1_000))
    }

    @Test
    fun anEditStepFindsTheEdgesPickedInTheViewportsOwnPicks() {
        val session = Session(Part().adding("a", box(0)).first.adding("b", box(40)).first, "two boxes")
        val edge = session.view.picks.pickablesOf(session.view.shown).edges.map { it.key }.first { it.body == "F1" }
        session.view.select(Selection.Edges(listOf(edge)))
        val made = session.view.picks.made
        session.update(FeatureId("F2")) { it.copy(definition = box(40, 12)) }
        assertEquals(made + 1, session.view.picks.made, "made once for the new scene, and kept for the viewport")
        assertTrue(session.view.selection is Selection.Edges, "the edge still picked")
    }

    @Test
    fun eachPartsBodiesAreSortedOutOnceAndNotAgainForAnEditOfAnother() {
        val session = Session(Part().adding("a", box(0)).first, "doc").apply {
            repeat(3) { n ->
                addPart()
                add("p$n", box(20 * (n + 1)))
            }
            view.enterPart(null)
        }
        val drawing = session.view.drawing
        val sorted = session.view.sortedOthers
        repeat(5) { session.document.parts.forEach { part -> drawing.bodiesOf(part.id) } }
        assertEquals(sorted, session.view.sortedOthers, "asking for each part's bodies sorts nothing again")
        session.document.parts.forEach { part ->
            assertEquals(
                session.view.drawing.every.filter {
                    drawing.partOf(it.id) == part.id
                }.map { BodyId(it.id) }.toSet(),
                drawing.bodiesOf(part.id),
            )
        }
        // An edit of the part being edited makes it anew alone: the other parts' bodies are not sorted out again.
        val feature = session.part.features.last().id
        session.update(feature) { it.copy(definition = box(80, 12)) }
        assertTrue(session.view.drawing !== drawing, "the edit drew anew")
        assertEquals(sorted, session.view.sortedOthers, "the other parts' bodies sorted out once, not again for the edit")
    }

    /**
     * A part with instances edited among many: the instances are made anew with it, and their bodies alone are sorted
     * by part again, not every part's (the RC buggy, a chamfer edited while turning, 1.7 MB over sixty frames).
     */
    @Test
    fun anEditOfAPartWithInstancesSortsTheirBodiesAlone() {
        val parts = (1..PARTS).map { i -> Part().adding("block", box(20 * i)).first.copy(id = PartId("P$i"), name = "Part $i") }
        val instances = (1..INSTANCES).map { i -> Part(name = "Copy $i").copy(id = PartId("C$i"), link = PartLink(parts.first().id)) }
        val session = Session(Document(parts = parts + instances, nextPart = PARTS + INSTANCES + 1), "doc")
        session.view.enterPart(parts.first().id)
        session.view.drawing
        val feature = session.part.features.last().id
        val before = OthersSorted.bodiesSorted
        repeat(STEPS) { step ->
            session.update(feature) { it.copy(definition = box(20, 12 + step)) }
            session.view.drawing
        }
        val sorted = OthersSorted.bodiesSorted - before
        assertTrue(sorted <= STEPS * INSTANCES, "$sorted bodies sorted for $STEPS edits of a part with $INSTANCES instances among $PARTS")
        val drawing = session.view.drawing
        session.document.parts.drop(1).forEach { part ->
            assertEquals(drawing.every.filter { drawing.partOf(it.id) == part.id }.map { BodyId(it.id) }.toSet(), drawing.bodiesOf(part.id))
        }
    }

    @Test
    fun anEditOfOnePartPlacesNoOtherPartAgain() {
        val session = Session(Part().adding("a", box(0)).first, "doc").apply {
            repeat(3) { n ->
                addPart()
                add("p$n", box(20 * (n + 1)))
            }
        }
        session.view.drawing
        val placed = session.view.placesWorked
        val feature = session.part.features.last().id
        repeat(3) { step ->
            session.update(feature) { it.copy(definition = box(80, 12 + step)) }
            session.view.drawing
        }
        assertEquals(placed, session.view.placesWorked, "other parts placed again for edits of the part edited")
    }

    @Test
    fun anEditOfASizeListsNoLevelOfThePartAgain() {
        val session = Session(Part().adding("a", box(0)).first.adding("b", box(40)).first, "two boxes")
        val feature = session.part.features.last().id
        session.listRows(emptyMap(), emptyMap(), emptyMap())
        val listed = session.listings.work.count
        repeat(3) { step ->
            session.update(feature) { it.copy(definition = box(40, 12 + step)) }
            session.listRows(emptyMap(), emptyMap(), emptyMap())
        }
        assertEquals(listed, session.listings.work.count, "levels listed again for edits of a size")
        // A volume taken away is listed so at once.
        session.delete(feature)
        val rows = session.listRows(emptyMap(), emptyMap(), emptyMap())
        assertTrue(rows.none { (it as? ListRow.OfVolume)?.id == feature }, "the volume gone")
    }

    /**
     * A part or an assembly picked among many: the bodies it stands for are looked up as its own, and the action bar's
     * questions of the pick ask no body of the drawing whose part it is (the RC buggy, a part clicked on the model).
     */
    @Test
    fun aPartPickedAmongManyAsksNoOtherBodyWhoseItIs() {
        val parts = (1..PARTS * 10).map { i ->
            val assembly = AssemblyId(if (i <= 3) "A1" else "A2")
            Part().adding("block", box(20 * i)).first.copy(id = PartId("P$i"), name = "Part $i", assembly = assembly)
        }
        val assemblies = listOf(Assembly(AssemblyId("A1"), "One", null, place = 1), Assembly(AssemblyId("A2"), "Two", null, place = 2))
        val session = Session(Document(parts = parts, nextPart = parts.size + 1, assemblies = assemblies, nextAssembly = 3), "doc")
        session.view.enterPart(null)
        val drawing = session.view.drawing
        fun whose(part: PartId) = drawing.every.filter { drawing.partOf(it.id) == part }.map { BodyId(it.id) }.toSet()
        val second = whose(PartId("P2"))
        val first = (1..3).flatMap { whose(PartId("P$it")) }.toSet()
        val asked = Drawing.bodiesAsked
        session.view.select(Selection.Part(PartId("P2")))
        val ofPart = session.view.bodiesOf(session.view.selection)
        session.movableBodies()
        session.canCut()
        val ofAssembly = session.view.bodiesOf(Selection.Assembly(AssemblyId("A1")))
        assertEquals(asked, Drawing.bodiesAsked, "bodies asked whose part they are for a part picked")
        assertEquals(second, ofPart, "the part's own bodies")
        assertEquals(first, ofAssembly, "the assembly's parts' bodies")
    }

    /**
     * The part opened among many edited a step at a time, as a chamfer's handle is dragged: each step's drawing carries
     * the other parts on as they were drawn, none of them looked at again (the RC buggy: every part drawn again a step).
     */
    @Test
    fun anEditStepOfThePartOpenedDrawsNoOtherPartAgain() {
        val parts = (1..PARTS * 10).map { i -> Part().adding("block", box(20 * i)).first.copy(id = PartId("P$i"), name = "Part $i") }
        val session = Session(Document(parts = parts, nextPart = parts.size + 1), "doc")
        session.view.enterPart(parts.first().id)
        session.view.drawing
        val feature = session.part.features.last().id
        val carried = session.view.othersCarried
        repeat(STEPS) { step ->
            session.update(feature) { it.copy(definition = box(20, 12 + step)) }
            session.view.drawing
        }
        assertEquals(carried + STEPS, session.view.othersCarried, "drawings that carried the other parts on, of $STEPS steps")
    }

    /**
     * The results of an edit step of one part among many come in: what of them held, what failed and what each cut was
     * made on are looked at again for the parts made anew alone, never for every part (the RC buggy's 642 at each step).
     */
    @Test
    fun anEditStepsResultLooksAtThePartsMadeAnewAlone() {
        val parts = (1..PARTS * 10).map { i -> Part().adding("block", box(20 * i)).first.copy(id = PartId("P$i"), name = "Part $i") }
        val session = Session(Document(parts = parts, nextPart = parts.size + 1), "doc")
        session.view.enterPart(parts.first().id)
        val feature = session.part.features.last().id
        session.update(feature) { it.copy(definition = box(20, 11)) }
        val looked = PartsLooked.count
        repeat(STEPS) { step -> session.update(feature) { it.copy(definition = box(20, 12 + step)) } }
        val each = (PartsLooked.count - looked) / STEPS
        assertTrue(each <= LOOKED_A_STEP, "$each parts' results looked at a step, of ${parts.size}")
    }

    private companion object {
        const val PARTS = 8
        const val INSTANCES = 2
        const val STEPS = 3

        // The part edited, in each of the three, and the part being edited then and now.
        const val LOOKED_A_STEP = 6
    }
}
