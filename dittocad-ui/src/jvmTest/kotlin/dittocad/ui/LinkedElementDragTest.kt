package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.ElementLink
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An instance of an element follows a face of its source dragged by its handle, at every step and as the drag ends
 * (owner, 2026-11-26: a dragged face once left what is linked to it behind): its volume stands as tall as the source's.
 */
class LinkedElementDragTest {
    private val part: Part = run {
        val (withBoss, boss) = Part().addingElement("boss")
        val (withBlock, _) = withBoss.adding(
            "block",
            ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm"),
            element = boss,
        )
        val (withInstance, instance) = withBlock.addingElement("instance")
        withInstance.copy(
            elements = withInstance.elements.map {
                if (it.id == instance) it.copy(link = ElementLink(boss), location = listOf("40 mm", "0 mm", "0 mm")) else it
            },
        )
    }
    private val session = Session(part, "instanced")

    private fun tops(): List<Double> = session.evaluation.solids.values.map { body -> body.vertices.maxOf { it.position.z } }.sorted()

    @Test
    fun anInstanceFollowsItsSourcesTopDraggedAtEachStep() {
        assertEquals(listOf(HIGH, HIGH), tops(), "the source and its instance, as made")
        val top = session.scene.faces.filter { face ->
            face.face.surface is Plane && face.face.normalAt(face.face.edges.first().startVertex.position).z > NORMAL_UP &&
                face.face.edges.first().startVertex.position.x < APART
        }.maxBy { face -> face.face.edges.first().startVertex.position.z }
        session.view.select(Selection.Faces(listOf(top)))
        val handle = checkNotNull(handlesShown(session)).second.single()
        session.beginGesture()
        DRAGS.forEach { to ->
            session.dragTo(handlesShown(session)?.first, checkNotNull(handle.drag(to)))
            assertEquals(listOf(HIGH + to, HIGH + to), tops(), "dragged $to mm: the instance as tall as its source")
        }
        session.endGesture()
        val last = DRAGS.last()
        assertEquals(listOf(HIGH + last, HIGH + last), tops(), "let go: the instance as tall as its source")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    private companion object {
        const val HIGH = 10.0

        // How far up a face's normal points for it to count as a top.
        const val NORMAL_UP = 0.99

        // Left of here stands the source; the instance stands 40 mm along.
        const val APART = 20.0
        val DRAGS = listOf(2.0, 5.0, 3.0)
    }
}
