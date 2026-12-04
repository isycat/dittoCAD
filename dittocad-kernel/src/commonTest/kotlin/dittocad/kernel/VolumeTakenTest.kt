package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a cut took from a solid is measured on the faces it changed alone ([MassProperties.taken]): a first cut on a part
 * just opened measured every face of the part to tell whether the part was a target (the cup's first cut, 460 ms of its
 * 855 on a fresh open, 2026-12-03). Counted in faces measured, never timed.
 */
class VolumeTakenTest {
    @Test
    fun aCutMeasuresTheFacesItChangedAloneAndFindsWhatItTook() {
        // A plate with a row of holes, each hole a face more that no cut at its corner touches.
        val plate = (0 until HOLES).fold(Solids.box(Vec3(WIDTH, DEPTH, THICK), "plate").orThrow()) { body, at ->
            val frame = Frame(Vec3(PITCH * (at + 1), DEPTH / 2, -1.0), Vec3.X, Vec3.Y)
            Booleans.subtract(body, Solids.cylinder(RADIUS, THICK + 2, "hole$at", frame).orThrow()).orThrow()
        }
        val corner = Solids.box(Vec3(CORNER, CORNER, THICK + 2), "corner", Frame(Vec3(-1.0, -1.0, -1.0), Vec3.X, Vec3.Y)).orThrow()
        val left = Booleans.subtract(plate, corner).orThrow()
        val after = left.faces.toSet()
        val kept = plate.faces.filter { it in after }
        assertTrue(kept.size >= HOLES + 2, "the faces no cut touches are the plate's own, kept: ${kept.size}")
        assertTrue(plate.faces.none { it.measured }, "nothing measured before")

        val taken = MassProperties.taken(plate, left, corner.bounds)

        assertEquals(0, kept.count { it.measured }, "no face the cut left as it was is measured")
        val cut = (CORNER - 1) * (CORNER - 1) * THICK
        assertEquals(cut, taken, cut * 1e-9)
        // The same as the two solids' volumes apart, which measure every face.
        val whole = WIDTH * DEPTH * THICK - HOLES * PI * RADIUS * RADIUS * THICK
        assertEquals(whole, plate.properties.volume, whole * 1e-9)
        assertEquals(plate.properties.volume - left.properties.volume, taken, cut * 1e-6)
    }

    private companion object {
        const val HOLES = 4
        const val WIDTH = 100.0
        const val DEPTH = 30.0
        const val THICK = 10.0
        const val PITCH = 20.0
        const val RADIUS = 4.0
        const val CORNER = 6.0
    }
}
