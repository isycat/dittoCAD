package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Several faces picked, on blocks drawn or written as code, parallel or not: dragging or typing on any one's arrow moves
 * every picked face that far along its own normal, each by its own block's number, as one step to undo.
 */
class MultiFacePullTest {
    // A 40 mm block 20 tall, and a second 2 mm past it along X: drawn, or written as code.
    private fun blocks(code: Boolean): Session {
        val first = Part().adding("first", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
        val second = if (code) {
            first.adding("second", CodeFeature("val block by volume(box(40.mm, 40.mm, 20.mm).move(42.mm, 0.mm, 0.mm))\n")).first
        } else {
            val placed = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm", origin = listOf("42 mm", "0 mm", "0 mm"))
            first.adding("second", placed).first
        }
        return Session(second, "blocks")
    }

    private fun Session.face(body: String, normal: Vec3): FaceKey = view.shown.faces.first { key ->
        key.body.startsWith(body) && key.face.surface is Plane &&
            key.face.normalAt(key.face.edges.first().startVertex.position).distanceTo(normal) < 1e-9
    }

    private fun Session.bounds(body: String) = view.shown.bodies.first { it.id.startsWith(body) }.body.bounds

    private fun Session.pull(handle: (List<Handle>) -> Handle, by: Double) {
        val (maker, handles) = assertNotNull(handlesShown(this), "the picked faces show arrows")
        val held = handle(handles)
        beginGesture()
        dragTo(maker, checkNotNull(held.drag(held.length + by), { "${held.name} drags" }))
        endGesture()
    }

    @Test
    fun aSideDraggedTwoMillimetresMeetsTheOtherBlockAndTheOtherPickedTopRisesAsFar() {
        val session = blocks(code = false)
        session.view.select(Selection.Faces(listOf(session.face("F1", Vec3.X), session.face("F2", Vec3.Z))))
        session.pull({ handles -> handles.first { it.direction.distanceTo(Vec3.X) < 1e-9 } }, 2.0)
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(42.0, session.bounds("F1").max.x, 1e-9, "the side meets the second block")
        assertEquals(session.bounds("F2").min.x, session.bounds("F1").max.x, 1e-9)
        assertEquals(22.0, session.bounds("F2").max.z, 1e-9, "the other picked face, not parallel, moved as far")
        assertEquals(20.0, session.bounds("F1").max.z, 1e-9, "nothing unpicked moved")
        session.undo()
        assertEquals(40.0 to 20.0, session.bounds("F1").max.x to session.bounds("F2").max.z, "one step undoes both")
    }

    @Test
    fun aCodeBlocksFaceShowsItsArrowAndPullsWithADrawnBlocksFace() {
        val session = blocks(code = true)
        session.view.select(Selection.Faces(listOf(session.face("F1", Vec3.Z), session.face("F2", Vec3.Z))))
        val (_, handles) = assertNotNull(handlesShown(session))
        assertEquals(2, handles.size, "an arrow on each, the code block's too")
        session.pull({ it.maxBy { handle -> handle.at.x } }, 5.0)
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(25.0 to 25.0, session.bounds("F1").max.z to session.bounds("F2").max.z)
        val source = (session.part.feature(FeatureId("F2")).definition as CodeFeature).source
        assertTrue("box(40.mm, 40.mm, 25.mm)" in source, source)
    }

    @Test
    fun aCodeBlocksFacePickedAloneShowsItsArrow() {
        val session = blocks(code = true)
        session.view.select(session.face("F2", Vec3.Z))
        assertEquals(1, assertNotNull(handlesShown(session)).second.size)
    }

    @Test
    fun aTappedArrowTakesATypedSizeAndEveryPickedFaceMovesAsFar() {
        val session = blocks(code = false)
        session.view.select(Selection.Faces(listOf(session.face("F1", Vec3.Z), session.face("F2", Vec3.Z), session.face("F2", Vec3.X))))
        val shown = assertNotNull(handlesShown(session))
        val tapped = shown.second.first { it.direction.distanceTo(Vec3.Z) < 1e-9 }
        session.view.editingSize = tapKeyOf(tapped)
        val (size, set) = assertNotNull(tappedSize(session, shown, emptyList()), "the tapped arrow opens its size")
        assertEquals("20 mm", size.expression)
        session.typed.begin()
        set("30 mm")
        session.typed.end(kept = true)
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(30.0 to 30.0, session.bounds("F1").max.z to session.bounds("F2").max.z)
        assertEquals(92.0, session.bounds("F2").max.x, 1e-9, "the side picked moved out as far")
        session.undo()
        assertEquals(20.0 to 82.0, session.bounds("F2").max.z to session.bounds("F2").max.x)
    }
}
