package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.model.document.Anchor
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.HandleOwner
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.isWithin
import dittocad.model.evaluation.makerOf
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Every command there is, run on each sort of thing that can be picked of a composite element (docs/ux-standards.md §8):
 * what exists is changed before anything is made, and with the element's contents locked none changes them, or lands
 * among them, from outside. A command added is run here with the others; one that adds where it could change fails.
 */
class EveryOperationTest {
    private val boss = ElementId("E1")

    private fun session(locked: Boolean): Session {
        val part = Part().addingElement("boss").first
            .adding("plate", tall("10 mm"), element = boss).first
            .adding(
                "bore",
                ExtrudeFeature(
                    ProfileDefinition.Circle("5 mm"),
                    "-20 mm",
                    origin = listOf("20 mm", "20 mm", "15 mm"),
                    operation = Operation.Cut(),
                ),
                element = boss,
            ).first
            .adding("round", BlendFeature(listOf(edge("F1.side0", "F1.side1")), "3 mm"), element = boss).first
            .adding("post", tall("10 mm").copy(origin = listOf("60 mm", "0 mm", "0 mm")))
            .first
        return Session(Document.of(part), "operations").also { if (locked) it.setContentsLocked(boss, true) }
    }

    private fun tall(height: String) = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), height)

    private fun Session.height(at: Int) = (part.features[at].definition as ExtrudeFeature).distance

    private fun Session.setHeight(at: Int, height: String) =
        update(part.features[at].id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = height)) }

    private fun edge(one: String, other: String) = EdgeReference(FaceReference(one), FaceReference(other))

    private fun Session.face(name: String) = scene.faces.first { it.face.name.value.startsWith(name) }

    private fun Session.faces(vararg names: String) = Selection.Faces(names.map { face(it) })

    private fun Session.edgeOf(vararg faces: String): Selection {
        val on = { edge: EdgeKey, face: String -> edge.faces.any { it.value.startsWith(face) } }
        return Selection.Edges(listOf(Pickables(view.shown).edges.map { it.key }.first { edge -> faces.all { on(edge, it) } }))
    }

    private fun Session.corner() = Selection.Vertices(
        listOf(
            Pickables(view.shown).vertices.map { it.key }
                .first { vertex -> listOf("F1.side2", "F1.side3").all { side -> vertex.faces.any { it.value == side } } },
        ),
    )

    private val picks: Map<String, (Session) -> Selection> = mapOf(
        "the bore's wall" to { it.faces("F2") },
        "the fillet" to { s -> Selection.Faces(listOf(s.scene.faces.first { makerOf(it).value == "F3" })) },
        "the top" to { it.faces("F1.top") },
        "a side and the bore's wall" to { it.faces("F1.side2", "F2") },
        "the top and another volume's" to { it.faces("F1.top", "F4.top") },
        "the bore's rim" to { it.edgeOf("F2") },
        "an edge" to { it.edgeOf("F1.side2", "F1.side3") },
        "a corner" to { it.corner() },
        "the volume" to { s -> Selection.Body(s.evaluation.bodies.keys.first { it.value != "F4" }) },
        "the bore" to { s -> Selection.Feature(s.part.features[1].id) },
        "the element" to { Selection.Element(boss) },
    )

    /** What each command that can run on each pick does, by pick and command, in a new document each, [locked] or not. */
    private fun <T : Any> onEach(locked: Boolean, does: (command: String, pick: String, before: Part, after: Session) -> T?): List<T> =
        picks.flatMap { (pick, select) ->
            val offered = session(locked).let { session ->
                session.view.select(select(session))
                Workspace(session).let { all -> all.commands.filter { it.actsOnPicks(all) && it.available(all) } }
            }
            offered.filter { it.id !in OF_THE_APP && APP.none(it.id::startsWith) }.mapNotNull { command ->
                val session = session(locked)
                val before = session.part
                session.view.select(select(session))
                Workspace(session).runCommand(command.id)
                session.applyTool()
                does(command.id, pick, before, session)
            }
        }

    private fun Part.held(): List<Feature> = features.filter { isWithin(it.element, boss) }

    @Test
    fun noCommandChangesOrAddsToLockedContentsFromOutside() {
        val asked = mutableSetOf<String>()
        val broken = onEach(locked = true) { command, pick, before, after ->
            if (after.view.unlockOffer != null) asked += command
            // Deleted or taken apart whole, the element holds nothing any more.
            val gone = boss !in after.part.elementsById
            val kept = gone || before.held().map { it.copy(locked = false) } == after.part.held().map { it.copy(locked = false) }
            "$command on $pick".takeIf { !kept || (gone && pick != "the element") }
        }
        assertEquals(emptyList(), broken)
        assertEquals(CHANGE_WHAT_IS_PICKED, asked, "only what can do nothing but change the contents asks to unlock them")
    }

    @Test
    fun noCommandMakesAFaceMoveWhereWhatMadeTheFaceCanChange() {
        val made = onEach(locked = false) { command, pick, before, after ->
            val moved = after.part.features.drop(before.features.size).filter { it.definition is FaceMoveFeature }
            command.takeIf { moved.isNotEmpty() }?.let { "$it on $pick" }
        }
        // A side turned about an axis stands at an angle no size of the plate can give it.
        assertEquals(listOf("${Commands.TURN_FACE} on a side and the bore's wall"), made)
    }

    @Test
    fun moveOnSeveralFacesChangesEachByWhatMadeIt() {
        val session = session(locked = false)
        val before = session.part
        session.view.select(session.faces("F1.top", "F2"))
        assertTrue(Workspace(session).runCommand(MoveCommands.MOVE))
        assertNotNull(session.view.opening, "its distance open to type")
        session.cancelTool()
        assertEquals(before, session.part, "cancelled, nothing changed")
        session.view.select(session.faces("F1.top", "F2"))
        assertTrue(Workspace(session).runCommand(MoveCommands.MOVE))
        session.applyTool()
        assertEquals("15 mm", session.height(0), "the plate's own height")
        val bore = (session.part.features[1].definition as ExtrudeFeature).profile as ProfileDefinition.Circle
        assertTrue(bore.radius != "5 mm", "the bore's own radius")
        assertEquals(4, session.part.features.size, "nothing added")
        session.undo()
        assertEquals(before, session.part, "one step to undo")
    }

    @Test
    fun aTopLinkedToAnothersMovesByItsOwnSizeWhereverItStands() {
        listOf("10 mm", "25 mm").forEach { height ->
            val session = session(locked = false)
            session.setHeight(3, height)
            session.view.select(session.faces("F1.top", "F4.top"))
            assertTrue(Workspace(session).runCommand(Commands.MAKE_COINCIDENT))
            assertEquals(4, session.part.features.size, "nothing added")
            session.setHeight(0, "12 mm")
            val top = session.face("F4.top").face.edges.first().midpoint.z
            assertEquals(12.0, top, 1e-6, "from $height, it follows the plate's top")
        }
    }

    @Test
    fun deletingALockedBoresWallFillsItAfterTheElement() {
        val session = session(locked = true)
        val before = session.part.features
        assertTrue(session.scene.faces.any { it.face.surface is Cylinder && makerOf(it).value == "F2" })
        session.view.select(session.faces("F2"))
        assertTrue(Workspace(session).runCommand(Commands.DELETE))
        assertEquals(before, session.part.features.dropLast(1), "the contents as they were")
        assertEquals(null, session.part.features.last().element)
        assertTrue(session.scene.faces.none { makerOf(it).value == "F2" }, "the bore is filled")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun aLinkMadeFromOutsideNeverMovesLockedContents() {
        val to = FaceLink(BodyId("F4"), "F4.top")
        val link = { session: Session ->
            val handle = SnappedHandle(session.active, HandleOwner.Feature(session.part.features[1].id), listOf(HandleName.RADIUS))
            session.document.linkingSnap(SnapLink(handle, Anchor.OnFace(session.active, to, listOf(0.5, 0.5))))
        }
        listOf<(Session, Document) -> Unit>({ s, next -> s.amended = next }, { s, next -> s.changeDocument(next) }).forEach { making ->
            val locked = session(locked = true)
            making(locked, link(locked))
            assertEquals(emptyList(), locked.document.snapLinks)
            assertNotNull(locked.view.unlockOffer, "it asks to unlock them")
        }
    }

    private companion object {
        /** Commands of the app, its files and its view, that make or change nothing in a part. */
        val APP = listOf("document.", "view.", "app.", "report.", "git.")
        val OF_THE_APP = setOf(Commands.UNDO, Commands.REDO, Commands.ADD_PART)

        /** Commands that act on what is picked itself, a feature of the element: locked away, it is not theirs. */
        val CHANGE_WHAT_IS_PICKED = setOf(
            Commands.DELETE,
            Commands.GROUP,
            Commands.UNGROUP,
            "element.convert",
            Commands.SUPPRESS_FEATURE,
            "element.up",
            "element.down",
        )
    }
}
