@file:OptIn(dittocad.viewport.InPart::class)

package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.drawnAlong
import dittocad.viewport.drawnAt
import kotlin.math.abs
import kotlin.math.acos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A file of one part whose solid the file places turned: the solid stands where the file writes it, carried into its
 * part by its own motion. Its face pulled by its handle goes exactly as far as the handle is dragged, however far from
 * round numbers it is drawn, and its Rotate rings turn about its own axes where it is drawn.
 */
class TurnedFileFaceEditsTest {
    private val text = StepExport.writeAssembly(
        "turned",
        listOf(
            StepPart(
                "Block",
                listOf(StepSolid("block", Solids.box(Vec3(30.0, 20.0, 10.0), "block", Frame.WORLD).orThrow())),
                listOf(Frame(Vec3(30.0, 17.0, 9.0), LEANING_X, LEANING_Y)),
            ),
        ),
        "2026-12-03T00:00:00",
    )

    private val session = StepDocuments.read(text, "turned.step").let { opened ->
        Session(opened.document, "turned", read = opened.solids).also { it.view.enterPart(it.document.parts.first().id) }
    }
    private val body = session.evaluation.bodies.keys.single()

    private fun bottom() = session.view.shown.faces.first { it.body == body.value && it.face.name.value.endsWith(".bottom") }

    private fun drawnPlane() = bottom().let { key ->
        (key.face.surface as Plane).frame.let {
            key.drawnAt(it.origin) to
                key.drawnAlong(it.z).normalized()
        }
    }

    @Test
    fun theSolidStandsTurnedInItsPart() {
        val own = assertNotNull(session.scene.body(body.value)?.own, "the file's solid is carried into its part")
        assertTrue((own.direction(Vec3.Z) - Vec3.Z).length > 0.1, "it is turned")
    }

    @Test
    fun aFacePulledByItsHandleGoesExactlyAsFarAsItIsDragged() {
        val (origin, normal) = drawnPlane()
        session.view.select(Selection.Faces(listOf(bottom())))
        assertTrue(session.dragPickedFace(PULL), "the face shows a handle")
        val (now, nowNormal) = drawnPlane()
        assertEquals(1.0, abs(nowNormal dot normal), ALONG, "it keeps its way")
        assertEquals(PULL, abs((now - origin) dot normal), NEAR, "pulled $PULL mm, it moves $PULL mm along its normal")
    }

    @Test
    fun aRingTurnsTheFaceAboutItsOwnAxisWhereItIsDrawn() {
        val (_, normal) = drawnPlane()
        session.view.select(Selection.Faces(listOf(bottom())))
        assertTrue(Workspace(session).runKeys("R"))
        val rings = assertNotNull(handlesShown(session)).second.filter { it.ring }
        rings.forEach { ring -> assertEquals(0.0, ring.direction dot normal, ALONG, "a ring's axis lies in the face as it is drawn") }
        assertTrue(session.turnPickedFace(0, TURN), "the first ring turns it")
        assertEquals(emptyList(), session.evaluation.problems.map { it.said })
        val (_, now) = drawnPlane()
        val tilt = Math.toDegrees(acos((now dot normal).coerceIn(-1.0, 1.0)))
        assertEquals(TURN, tilt, NEAR, "turned $TURN°, its normal tilts $TURN°")
    }

    private companion object {
        val LEANING_X = Vec3(0.6, 0.48, 0.64).normalized()
        val LEANING_Y = Vec3(-0.8, 0.6, 0.0).let { (it - LEANING_X * (it dot LEANING_X)).normalized() }
        const val PULL = 1.0
        const val TURN = 5.0
        const val NEAR = 1e-9
        const val ALONG = 1e-9
    }
}
