package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A face carried whole across its body, the faces round it meeting it anew: a hole moved across its plate, or made wider. */
class ShiftFaceTest {
    /** A 60 by 40 by 20 plate with a hole of radius 5 down through it at (20, 20). */
    private fun holed(): Body {
        val hole = cylinder(5.0, 40.0, Frame.WORLD.copy(origin = Vec3(20.0, 20.0, -10.0)))
        return Booleans.subtract(box(60.0, 40.0, 20.0), hole).orThrow()
    }

    private fun Body.hole() = faces.single { it.surface is Cylinder }

    @Test
    fun aHoleMovedAcrossItsPlateKeepsItsSizeAndGoesWhereItWasSent() {
        val plate = holed()
        val moved = Shells.shiftFace(plate, plate.hole().name, Vec3(10.0, -5.0, 0.0)).orThrow()
        assertNear(checkedProperties(plate).volume, checkedProperties(moved).volume, 1e-6, "as much plate as before")
        val axis = (moved.hole().surface as Cylinder).frame.origin
        assertEquals(30.0, axis.x, 1e-9)
        assertEquals(15.0, axis.y, 1e-9)
    }

    @Test
    fun aHoleMadeWiderByMovingItsFaceTakesMoreFromThePlate() {
        val plate = holed()
        // The plate's outward normal on the hole's wall points to its axis: moved against it, the hole widens.
        val wider = Shells.moveFace(plate, plate.hole().name, -2.0).orThrow()
        assertNear(60.0 * 40.0 * 20.0 - PI * 7.0 * 7.0 * 20.0, checkedProperties(wider).volume, 1e-6, "a hole of radius 7")
    }

    @Test
    fun aHoleSentOutOfItsPlateIsRefused() {
        val plate = holed()
        assertIs<Outcome.Failed>(Shells.shiftFace(plate, plate.hole().name, Vec3(50.0, 0.0, 0.0)), "it would cut the plate's end")
    }
}
