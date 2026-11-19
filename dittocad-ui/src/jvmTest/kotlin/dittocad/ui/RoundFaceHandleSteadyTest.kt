package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.model.document.Document
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A whole round face's handle, and the radius drawn from it, keep one way out from the axis as the face is dragged
 * bigger: its centre of area is on its axis, and the way round from there was the rounding of the mesh's sum, a new
 * one each step, the radius and the handle swinging round with it.
 */
class RoundFaceHandleSteadyTest {
    @Test
    fun anImportedCylindersHandleKeepsItsWayAsItsRadiusGrows() {
        val solid = Solids.cylinder(10.0, 20.0, "post", Frame.WORLD).orThrow()
        val text = StepExport.write("post", listOf(StepSolid("post", solid, null)), "2026-11-19T00:00:00")
        val session = Session(Document.of(StepDocuments.read(text, "post.step").document.parts.single()), "post")
        session.view.select(Selection.Faces(listOf(session.view.shown.faces.first { it.face.surface is Cylinder })))
        val ways = (0 until STEPS).map {
            val (feature, handles) = checkNotNull(handlesShown(session))
            val handle = handles.single()
            handle.drag(handle.length + STEP)?.let { changes -> session.dragTo(feature, changes) }
            handle.direction
        }
        ways.forEach { way -> assertTrue(way.distanceTo(ways.first()) < SAME, "the handle keeps its way out: $ways") }
        val wall = session.view.shown.faces.first { it.face.surface is Cylinder }
        assertEquals(10.0 + STEP * STEPS, (wall.face.surface as Cylinder).radius, 1e-6, "every step grew it")
    }

    private companion object {
        const val STEPS = 8
        const val STEP = 1.3
        const val SAME = 1e-6
    }
}
