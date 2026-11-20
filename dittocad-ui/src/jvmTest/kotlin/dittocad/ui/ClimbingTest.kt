package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A double click on a face opens the feature that made it (report 647), on a vertex climbs one level at a time (owner
 * report 292; on an edge it selects the edge's chain, EdgeChainTest), Edit opens what has an edit context (293), what is
 * opened is selected (327), and Delete on a picked face takes away what made it, or only the cutting of that volume
 * (309).
 */
class ClimbingTest {
    private val boss = ElementId("E1")

    private fun Session.faceOf(feature: String) =
        scene.faces.first { makerOf(it.face.name) == part.features.first { f -> f.name == feature }.id }

    @Test
    fun aDoubleClickOnAFaceSelectsItsWholeFirstThenOpensTheFeatureThatMadeIt() {
        // Every feature that made a face, of each model, the boss's disc inside an element among them (report 647). The
        // first double click selects what the face belongs to, whole; only the next opens it (owner, 2026-11-20).
        listOf(BracketModel.document() to BracketModel.TITLE, SampleModel.document() to SampleModel.TITLE).forEach { (document, title) ->
            val makers = Session(document, title).let { session -> session.scene.faces.groupBy { makerOf(it.face.name) } }
            makers.forEach { (maker, faces) ->
                val session = Session(document, title)
                val face = Pick.OnFace(faces.first())
                session.view.select(face)
                val composite = session.compositeOf(faces.first())
                val made = session.part.feature(maker)
                climb(session, face, before = Selection.Empty)
                val whole = wholeOf(session, face)
                assertEquals(whole, session.view.selection, "${made.name}: the first double click selects it whole")
                assertEquals(null, session.view.operation, "${made.name}: and opens nothing")
                climb(session, face, before = whole!!)
                if (composite != null) {
                    // A face of a composite seen as one solid opens the composite (owner, 2026-11-20).
                    assertEquals(composite, session.view.editing, "${made.name}'s composite opened")
                } else if (session.hasContext(maker)) {
                    assertEquals(maker, session.view.operation, "${made.name} opened")
                    assertEquals(made.element, session.view.editing, "${made.name} opened where it was made")
                } else {
                    assertEquals(whole, session.view.selection, "${made.name}, with no context, stays selected whole")
                }
            }
        }
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val disc = Pick.OnFace(bracket.faceOf("disc"))
        climb(bracket, disc, before = Selection.Empty)
        assertEquals(Selection.Element(boss), bracket.view.selection, "the boss, one solid outside it, is selected first")
        climb(bracket, disc, before = bracket.view.selection)
        assertEquals(boss, bracket.view.editing, "then opened")
        climb(bracket, Pick.OnFace(bracket.faceOf("disc")), before = Selection.Empty)
        climb(bracket, Pick.OnFace(bracket.faceOf("disc")), before = bracket.view.selection)
        assertEquals(FeatureId("F2"), bracket.view.operation, "inside it, the disc is selected, then opens")
    }

    @Test
    fun aDoubleClickOnACodeBlocksFaceSelectsItAndOnlyTheNextOpensIt() {
        val (part, code) = dittocad.model.document.Part().adding(
            "b",
            dittocad.model.document.CodeFeature("volume(\"b\", box(40.mm, 30.mm, 20.mm))\n"),
        )
        val session = Session(part, "code")
        val face = Pick.OnFace(session.view.shown.faces.first { makerOf(it) == code })
        session.view.select(face)
        climb(session, face, before = Selection.Empty)
        assertEquals(Selection.Feature(code), session.view.selection, "selected")
        assertEquals(null, session.view.operation, "not opened")
        climb(session, face, before = session.view.selection)
        assertEquals(code, session.view.operation, "the next double click opens it")
    }

    @Test
    fun aDoubleClickOnAVertexClimbsAsOnAFace() {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val pickables = Pickables(bracket.view.shown)
        val plate = bracket.part.features.first { it.name == "plate" }.id
        val corner = Pick.OnVertex(pickables.vertices.keys.first { vertex -> vertex.faces.all { makerOf(it) == plate } })
        bracket.view.select(corner)
        climb(bracket, corner, before = Selection.Empty)
        assertEquals(Selection.Feature(plate), bracket.view.selection, "a vertex of the plate selects the plate")
        bracket.view.select(corner)
        climb(bracket, corner, before = Selection.Feature(plate))
        assertEquals(Selection.Feature(plate), bracket.view.selection, "the plate, with no context of its own, stays selected")
    }

    @Test
    fun aDoubleClickOnNothingGoesBackUpOneEditContext() {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        bracket.view.enter(boss)
        climb(bracket, null, before = Selection.Empty)
        assertNull(bracket.view.editing)
        assertTrue(bracket.view.inPart)
    }

    @Test
    fun editIsOfferedForWhatHasAnEditContextAndOpensItAsADoubleClickDoes() {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val bracket = checkNotNull(workspace.front)
        bracket.view.select(Selection.Element(boss))
        assertTrue(Commands.EDIT_ELEMENT in menuGroups(workspace).flatten().map { it.id }, "an element's menu has Edit")
        assertTrue(workspace.runCommand(Commands.EDIT_ELEMENT))
        assertEquals(boss, bracket.view.editing)
        assertFalse(workspace.available(Commands.EDIT_ELEMENT), "what is open already has no Edit")
        val bore = bracket.part.features.first { it.name == "bore" }.id
        bracket.view.select(Selection.Feature(bore))
        assertTrue(workspace.available(Commands.EDIT_ELEMENT), "a cut has a context of its own")
        assertTrue(workspace.runCommand(Commands.EDIT_ELEMENT))
        assertEquals(bore, bracket.view.operation)
        assertEquals(Selection.Feature(bore), bracket.view.selection, "the cut opened is selected")
    }

    @Test
    fun deleteOnACutsFaceStopsItCuttingThatVolumeAndOnItsLastVolumeTakesItAway() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val sample = checkNotNull(workspace.front)
        val hole = FeatureId("F3")
        selectHoleWall(sample)
        assertTrue(workspace.runCommand(Commands.DELETE))
        assertEquals(listOf(BodyId("F2/block")), sample.evaluation.targetsOf(hole)?.targets, "it cuts the block alone")
        sample.view.select(sample.scene.faces.first { it.body == "F2/block" && makerOf(it.face.name) == hole })
        assertTrue(workspace.runCommand(Commands.DELETE))
        assertTrue(sample.part.features.none { it.id == hole }, "its last volume, the cut goes")
    }

    @Test
    fun deleteOnAFaceOfAFeatureActingOnNoOtherTakesTheFeatureAway() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val sample = checkNotNull(workspace.front)
        sample.view.select(sample.scene.faces.first { it.body == "F1" && makerOf(it.face.name) == FeatureId("F1") })
        assertTrue(workspace.runCommand(Commands.DELETE))
        assertTrue(sample.part.features.none { it.id == FeatureId("F1") })
        sample.undo()
        assertTrue(sample.part.features.any { it.id == FeatureId("F1") }, "one undo step brings it back")
    }
}
