package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals

/** A touchpad's pinch zooms the view as far as the fingers move, told apart from the wheel turned with Ctrl held. */
class PinchTest {
    @Test
    fun fingersTwiceAsFarApartBringTheViewTwiceAsNear() {
        val delta = PinchEvents.deltaOf(2.0)
        assertEquals(-ln(2f), PinchEvents.pinched(delta, ctrl = true, ctrlHeld = false), 1e-6f)
    }

    @Test
    fun aPinchBringsTheEyeAsMuchNearerWhatIsUnderIt() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val scene = session.scene
        val camera = Camera(scene.bodies.first().body.bounds.center, 200.0, yaw = 0.6, pitch = 0.5, projection = Projection.PERSPECTIVE)
        val aim = Aim(scene, Picking(scene), camera, 1024 to 768, snap = 10f)
        val at = Offset(512f, 384f)
        val under = checkNotNull(session.viewPointAt(aim, at))
        val pinched = WheelZoom(session).step(aim, 0f, -ln(2f), at)
        assertEquals(camera.eye.distanceTo(under) / 2, pinched.eye.distanceTo(under), 1e-4)
    }

    @Test
    fun theWheelIsNoPinch() {
        assertEquals(0f, PinchEvents.pinched(100.0, ctrl = false, ctrlHeld = false), "two fingers scrolling, or the wheel")
        assertEquals(0f, PinchEvents.pinched(100.0, ctrl = true, ctrlHeld = true), "the wheel with Ctrl held")
    }
}
