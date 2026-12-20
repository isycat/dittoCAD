package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.SolidShape
import dittocad.model.document.sphere
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Add sphere (regression case 432): a ball at the origin, its radius open to type, then edited by its radius. */
class SphereCommandTest {
    private val session = Session(Part(), "ball")
    private val workspace = Workspace(session)

    @Test
    fun addSphereMakesABallWithItsRadiusOpenToType() {
        assertTrue(workspace.runCommand(Commands.ADD_SPHERE))
        val made = session.part.features.single()
        // A solid made as a sphere, no kind of its own, still listed and inspected as a sphere.
        assertEquals(SolidShape.Sphere("10 mm"), assertIs<ImportedFeature>(made.definition).shape)
        assertEquals("sphere", kindOf(made))
        assertEquals(Opening(made.id, SizeField.RADIUS), session.view.opening, "its radius open to type")
        // As it is made, its radius drags too (owner, 2026-11-16).
        val radius = assertNotNull(handlesShown(session)).second.single { it.name == HandleName.RADIUS }
        session.dragTo(made.id, checkNotNull(radius.drag(radius.length + 2.0)))
        assertEquals(SolidShape.Sphere("12 mm"), (session.part.feature(made.id).definition as ImportedFeature).shape, "dragged out 2 mm")
        session.update(made.id) { it.copy(definition = (it.definition as ImportedFeature).copy(shape = SolidShape.Sphere("5 mm"))) }
        val volume = MassProperties.of(session.evaluation.solids.getValue(BodyId.of(made.id))).volume
        assertTrue(kotlin.math.abs(volume - 4.0 / 3 * PI * 125) < 1e-4, "a ball of radius 5, not $volume")
    }

    @Test
    fun aClickOnTheBallsSurfaceShowsItsRadiusThereToDrag() {
        // Checked in the exe: a click on the surface gave a face move ("Extend side 1 of sphere"), not its radius; the
        // ball's surface is in pieces, each a piece of a face to move alone.
        assertTrue(workspace.runCommand(Commands.ADD_SPHERE))
        val made = session.part.features.single()
        val face = session.scene.faces.first()
        session.view.select(face)
        val (maker, handles) = assertNotNull(handlesShown(session), "its face has a handle")
        val radius = handles.single()
        assertEquals(made.id, maker, "the ball's own radius, not a face move")
        session.dragTo(made.id, checkNotNull(radius.drag(radius.length + 2.0)))
        assertEquals(SolidShape.Sphere("12 mm"), (session.part.feature(made.id).definition as ImportedFeature).shape, "dragged out 2 mm")
    }

    @Test
    fun theRadiusHandleSitsOnTheOutlineClearOfTheMoveArrows() {
        // Checked in the exe: it lay along the screen's right, under the move handle's arrow along X.
        assertTrue(workspace.runCommand(Commands.ADD_SPHERE))
        for (camera in listOf(Camera(Vec3.ZERO, 200.0, 0.0, 0.0), Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2), session.view.camera)) {
            session.view.camera = camera
            val radius = assertNotNull(handlesShown(session)).second.single { it.name == HandleName.RADIUS }
            assertTrue(abs(radius.direction.dot(camera.facing)) < 1e-9, "on the outline, square to the view")
            for (axis in listOf(Vec3.X, Vec3.Y, Vec3.Z)) {
                val drawn = Vec3(axis.dot(camera.right), axis.dot(camera.up), 0.0)
                val along = Vec3(radius.direction.dot(camera.right), radius.direction.dot(camera.up), 0.0)
                if (drawn.length > 0.2) assertTrue(abs(along.normalized().dot(drawn.normalized())) < 0.9, "clear of $axis")
            }
        }
    }
}
