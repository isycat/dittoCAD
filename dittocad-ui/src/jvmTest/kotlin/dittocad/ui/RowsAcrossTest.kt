package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.ElementLink
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression case 650: an element or a volume carried in the elements panel onto another part's row goes into that part,
 * standing in the world where it stood, its links kept, in one step; where a link would break it stays and says why.
 */
class RowsAcrossTest {
    private val first = PartId("P1")
    private val second = PartId("P2")
    private val row = Rect(0f, 100f, 200f, 132f)

    // A part with a cube sized by its own width, and an element holding a post; a second part, empty, 20 mm along X.
    private fun session(at: Vec3 = Vec3(20.0, 0.0, 0.0)): Session {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("width", "10 mm"), "10 mm")
        val post = ExtrudeFeature(ProfileDefinition.Circle("2 mm"), "30 mm")
        val document = Document().updatingPart(first) { part ->
            val (withCube, _) = part.withParameter("width", "10 mm").adding("cube", cube)
            withCube.copy(elements = listOf(Element(ElementId("E1"), "posts")), nextElement = 2)
                .adding("post", post, element = ElementId("E1")).first
        }.addingPart("Lid").first.let { Joining.placing(it, mapOf(second to Transform.translation(at))) }
        return Session(document, "across").also { it.view.enterPart(first) }
    }

    private fun carried(session: Session, item: Selection): RowCarry = RowCarry(session).apply {
        stands(Into(null, part = second), row)
        take(item)
        pull(Offset(0f, 40f), row.center)
    }

    @Test
    fun aVolumeCarriedOntoAnotherPartGoesThereWhereItStoodWithItsParameter() {
        val session = session()
        val carry = carried(session, Selection.Feature(FeatureId("F1")))
        assertEquals(Drop.Inside(Into(null, part = second)), carry.over, "the other part's row takes it")
        assertNull(carry.held)
        carry.letGo()
        val left = session.document.part(first)
        val lid = session.document.part(second)
        assertTrue(left.features.none { it.name == "cube" }, "gone from the part it was in")
        val cube = lid.features.single { it.name == "cube" }
        // The lid stands 20 mm along X: the element it went into stands it back where it stood.
        val holder = lid.element(assertNotNull(cube.element))
        assertEquals("cube", holder.name)
        assertEquals(listOf("-20 mm", "0 mm", "0 mm"), holder.location)
        assertEquals("10 mm", lid.parameters.single { it.name == "width" }.expression, "its parameter went with it")
        assertEquals(Selection.Part(second), session.view.selection)
        session.undo()
        assertTrue(session.document.part(first).features.any { it.name == "cube" }, "one undo takes it back")
        assertTrue(session.document.part(second).features.isEmpty())
    }

    @Test
    fun betweenPartsStandingAlikeAVolumeGoesLooseAndAnElementWhole() {
        val session = session(at = Vec3.ZERO)
        carried(session, Selection.Feature(FeatureId("F1"))).letGo()
        assertNull(session.document.part(second).features.single { it.name == "cube" }.element, "at the part's own level")
        session.view.enterPart(first)
        carried(session, Selection.Element(ElementId("E1"))).letGo()
        val lid = session.document.part(second)
        val posts = lid.elements.single { it.name == "posts" }
        assertNull(posts.parent)
        assertEquals(posts.id, lid.features.single { it.name == "post" }.element, "with all it holds")
        assertTrue(session.document.part(first).elements.isEmpty())
    }

    @Test
    fun anInstanceLeftBehindKeepsItsSourceFromGoingAndSaysWhy() {
        val session = session()
        session.changeDocument(
            session.document.updatingPart(first) {
                it.copy(elements = it.elements + Element(ElementId("E2"), "posts 2", link = ElementLink(ElementId("E1"))), nextElement = 3)
            },
        )
        val carry = carried(session, Selection.Element(ElementId("E1")))
        assertNull(carry.over, "nowhere takes it")
        assertEquals("posts 2 is an instance of what would leave", carry.held)
        carry.letGo()
        assertTrue(session.document.part(first).elements.any { it.name == "posts" }, "it stays")
    }
}
