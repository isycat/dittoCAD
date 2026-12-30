package dittocad.kernel

import dittocad.kernel.blend.CarriedChamfer
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The rim of a rounded inside corner, cut in two by a bar that leans across it: the chamfer of one piece stops flat at one
 * end, and at the other the wedge would be left standing in the bar. That is seen before the cut, as where it stops nowhere.
 */
class ChamferStandingAtItsOtherEndTest {
    /** A plate with an inside corner rounded [ROUND], its top aslant. */
    private fun plate(): Body {
        val outline = ProfileLoop.Path(
            Vec2(-WIDE, -WIDE),
            listOf(
                Segment.LineTo(Vec2(WIDE, -WIDE)),
                Segment.LineTo(Vec2(WIDE, WIDE)),
                Segment.LineTo(Vec2(ROUND, WIDE)),
                Segment.LineTo(Vec2(ROUND, ROUND)),
                Segment.ArcTo(Vec2(0.0, 0.0), Vec2(0.0, ROUND), false),
                Segment.LineTo(Vec2(-WIDE, 0.0)),
                Segment.LineTo(Vec2(-WIDE, -WIDE)),
            ),
        )
        val side = listOf(-FAR to -FAR, FAR to -FAR, FAR to HIGH + FAR * SLOPE, -FAR to HIGH - FAR * SLOPE).map { (x, z) -> Vec2(x, z) }
        val under = Solids.extrude(Profile.polygon(side), Frame(Vec3(0.0, FAR, 0.0), Vec3.X, Vec3.Z), 2 * FAR, "aslant").orThrow()
        return Booleans.intersect(Solids.extrude(Profile(outline), Frame.WORLD, 2 * HIGH, "plate").orThrow(), under).orThrow()
    }

    private fun Body.rims() = edges.filter { edge ->
        val faces = facesOn(edge)
        faces.any { it.name.value.startsWith("aslant") } && faces.any { it.surface is Cylinder && it.name.value.startsWith("plate") }
    }

    @Test
    fun anEndLeftStandingIsNotCut() {
        val plate = plate()
        val way = Vec3(0.0, 1.0, 0.4).normalized()
        val bar = Solids.box(Vec3(BAR, BAR, 2 * BAR), "bar", Frame.fromZ(plate.rims().single().midpoint - way * BAR, way)).orThrow()
        val body = Booleans.union(plate, bar).orThrow()
        val rim = body.rims().maxBy { it.midpoint.x }
        for (count in listOf(0, 10, 1000)) {
            val far = (1..count).flatMap {
                val frame = Frame(Vec3.X * (FAR * it), Vec3.X, Vec3.Y)
                Solids.box(Vec3(BAR, BAR, BAR), "far$it", frame).orThrow().faces
            }
            val model = if (far.isEmpty()) body else Body(body.faces + far)
            val before = Booleans.runs
            assertNull(CarriedChamfer.of(model, listOf(rim), Section.Flat(SIZE), "bevel", Tolerance.DEFAULT))
            assertEquals(CUTS, Booleans.runs - before)
        }
    }

    private companion object {
        const val WIDE = 9.0
        const val ROUND = 6.0
        const val HIGH = 4.0
        const val FAR = 20.0
        const val SLOPE = 0.1
        const val BAR = 3.0
        const val SIZE = 0.5
        const val CUTS = 2L
    }
}
