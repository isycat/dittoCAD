package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test

/**
 * A slot through a plate, two half round ends joined by flat sides that meet them smoothly: an end carried along the
 * slot makes it longer or shorter, its sides running on to meet it, and still meets them smoothly.
 */
class SlotEndShiftTest {
    @Test
    fun aSlotsEndCarriedAlongItMakesItLongerOrShorter() {
        val plate = slotted()
        val end = plate.faces.filter { it.surface is Cylinder }.maxBy { (it.surface as Cylinder).frame.origin.x }
        listOf(BY, -BY).forEach { by ->
            val moved = Shells.shiftFace(plate, end.name, Vec3(by, 0.0, 0.0)).orThrow()
            val slot = PI * RADIUS * RADIUS + 2 * RADIUS * (LENGTH + by)
            assertNear(WIDE * DEEP * THICK - slot * THICK, checkedProperties(moved).volume, 1e-6, "a slot $by longer")
        }
    }

    /** A plate [WIDE] by [DEEP] by [THICK], a slot through it [LENGTH] between its ends' centres, along x. */
    private fun slotted(): Body {
        val (left, right) = Vec2(START, DEEP / 2) to Vec2(START + LENGTH, DEEP / 2)
        val slot = ProfileLoop.Path(
            left + Vec2(0.0, -RADIUS),
            listOf(
                Segment.LineTo(right + Vec2(0.0, -RADIUS)),
                Segment.ArcTo(right + Vec2(0.0, RADIUS), right, counterclockwise = true),
                Segment.LineTo(left + Vec2(0.0, RADIUS)),
                Segment.ArcTo(left + Vec2(0.0, -RADIUS), left, counterclockwise = true),
            ),
        )
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(Vec2(WIDE, 0.0), Vec2(WIDE, DEEP), Vec2(0.0, DEEP), Vec2(0.0, 0.0)).map(Segment::LineTo),
        )
        return Solids.extrude(Profile(outline, listOf(slot)), Frame.WORLD, THICK, "plate").orThrow()
    }

    private companion object {
        const val WIDE = 80.0
        const val DEEP = 40.0
        const val THICK = 10.0
        const val START = 20.0
        const val LENGTH = 30.0
        const val RADIUS = 5.0
        const val BY = 4.0
    }
}
