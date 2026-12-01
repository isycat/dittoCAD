package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepProduct
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.exchange.step.StepUse
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.transformed
import dittocad.model.exchange.assemblyOf
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * An assembly looked at whole is drawn standing as its file stands it, whatever the place of the part first in it: Support
 * Wabeco opened upside down, and an RC buggy's front suspension tilted, once each part took its product's placement: the
 * whole is drawn from where the first part stands, and the view opened knowing nothing of how that part is turned.
 */
class AssemblyStandsAsFiledTest {
    private val tall = StepProduct("tall", listOf(StepSolid("tall", Solids.box(Vec3(10.0, 20.0, 40.0), "tall").orThrow())))
    private val flat = StepProduct("flat", listOf(StepSolid("flat", Solids.box(Vec3(30.0, 5.0, 5.0), "flat").orThrow())))

    /** A kit whose first use stands upside down, of an arm whose parts are turned and tilted, used twice, and a loose bar. */
    private val text = run {
        val turned = Frame(Vec3(0.0, 50.0, 0.0), Vec3.Y, -Vec3.X)
        val tilted = Frame(Vec3(5.0, 7.0, 3.0), Vec3.X, Vec3(0.0, 0.6, 0.8))
        val arm = StepProduct("arm", uses = listOf(StepUse(tall, "tall", turned), StepUse(flat, "flat", tilted)))
        val upsideDown = Frame(Vec3(0.0, 0.0, 300.0), Vec3.X, -Vec3.Y)
        val root = StepProduct(
            "kit",
            uses = listOf(
                StepUse(tall, "stand", upsideDown),
                StepUse(arm, "arm 1", Frame(Vec3(100.0, 0.0, 0.0), Vec3.X, Vec3.Z)),
                StepUse(arm, "arm 2", Frame(Vec3(-200.0, 30.0, 10.0), Vec3.Z, Vec3.Y)),
                StepUse(flat, "loose", tilted),
            ),
        )
        StepExport.writeTree(root, "2026-11-19T00:00:00")
    }

    private val filed = StepImport.read(text).map { it.body.bounds }

    @Test
    fun anAssemblyLookedAtWholeStandsAsItsFileStandsIt() {
        val session = Session(checkNotNull(assemblyOf(StepSplit.of(text, "kit"), "kit.step")), "kit")
        assertTrue(!session.view.inPart, "an assembly opens looked at whole")
        assertTrue(session.view.camera.turn.isNear(upright(session)), "the view stands upright as the world does")
        standsAsFiled(session)
    }

    /** The part upside down opened and left again, the view going with it, the whole stands as before, upright. */
    @Test
    fun anAssemblyLeftAgainStandsAsItsFileStandsIt() {
        val session = Session(checkNotNull(assemblyOf(StepSplit.of(text, "kit"), "kit.step")), "kit")
        val eye = session.viewFrame().point(session.view.camera.eye)
        val stand = session.document.parts.first { it.name == "stand" }.id
        session.view.enterPart(stand)
        assertTrue(session.view.inPart, "the stand is opened")
        session.view.enterPart(null)
        assertTrue(session.view.camera.turn.isNear(upright(session)), "upright again: ${session.view.camera.turn}")
        val seen = session.viewFrame().point(session.view.camera.eye)
        assertTrue(seen.distanceTo(eye) <= NEAR, "the eye stands where it stood: $seen")
        standsAsFiled(session)
    }

    private fun standsAsFiled(session: Session) {
        // Drawn from where the view stands: in the world, as the file stands it, once carried by where that is.
        val frame = session.viewFrame()
        // Each body's volume as it stands, carried where it is placed: moved here to measure it, never by the app.
        val drawn = session.view.drawing.scene.bodies.filterNot { colliding(it.id) }.map { body ->
            body.body.transformed(body.placement?.let(frame::after) ?: frame).bounds
        }
        assertTrue(drawn.size == filed.size, "${drawn.size} bodies drawn of the file's ${filed.size}")
        filed.forEach { box ->
            assertTrue(drawn.any { it.near(box) }, "the file's solid at $box is drawn there; drawn are $drawn")
        }
        val whole = drawn.reduce(Aabb::union)
        assertTrue(whole.near(filed.reduce(Aabb::union)), "the whole is drawn at $whole")
    }

    /** The camera's turn that keeps the world's vertical up, the model drawn from where [session]'s view stands. */
    private fun upright(session: Session) = session.viewFrame().inverse().copy(translation = Vec3.ZERO)

    private fun Transform.isNear(other: Transform) = listOf(Vec3.X, Vec3.Y, Vec3.Z).all { point(it).distanceTo(other.point(it)) <= NEAR }

    private fun Aabb.near(other: Aabb) = min.distanceTo(other.min) <= NEAR && max.distanceTo(other.max) <= NEAR
}

private const val NEAR = 1e-6
