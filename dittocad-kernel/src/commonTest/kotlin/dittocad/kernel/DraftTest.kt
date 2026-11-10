package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Faces drafted for pulling from a mould, against volumes integrated over the height, slice by slice. */
class DraftTest {
    private val angle = 5 * PI / 180
    private val t = tan(angle)
    private val sides = (0..3).map { FaceName("box.side$it") }.toSet()

    /** ∫ [area] from [from] to [to], by Simpson's rule, exact for the quadratics here. */
    private fun integral(from: Double, to: Double, area: (Double) -> Double): Double =
        (to - from) / 6 * (area(from) + 4 * area((from + to) / 2) + area(to))

    @Test
    fun aBlocksSidesDraftedNarrowItAlongThePullFromTheNeutralPlane() {
        val drafted = Shells.draft(box(40.0, 30.0, 20.0), sides, angle, Frame.WORLD).orThrow()
        val expected = integral(0.0, 20.0) { z -> (40 - 2 * z * t) * (30 - 2 * z * t) }
        assertNear(expected, checkedProperties(drafted).volume, what = "narrowing from the bottom")
        val middle = Frame(Vec3(0.0, 0.0, 10.0), Vec3.X, Vec3.Y)
        val fromMiddle = Shells.draft(box(40.0, 30.0, 20.0), sides, angle, middle).orThrow()
        assertNear(
            integral(0.0, 20.0) { z -> (40 - 2 * (z - 10) * t) * (30 - 2 * (z - 10) * t) },
            checkedProperties(fromMiddle).volume,
            what = "wider below the neutral plane, narrower above",
        )
    }

    @Test
    fun aCylinderDraftedIsAConeAndAHoleDraftedWidens() {
        val post = Shells.draft(cylinder(10.0, 30.0), setOf(FaceName("cylinder.side0")), angle, Frame.WORLD).orThrow()
        assertNear(integral(0.0, 30.0) { z -> PI * (10 - z * t) * (10 - z * t) }, checkedProperties(post).volume, what = "a cone")
        val plate = Booleans.subtract(
            box(40.0, 40.0, 10.0),
            cylinder(5.0, 10.0, Frame(Vec3(20.0, 20.0, 0.0), Vec3.X, Vec3.Y), "hole"),
        ).orThrow()
        val hole = plate.faces.single { it.name.value.startsWith("hole.side") }.name
        val widened = Shells.draft(plate, setOf(hole), angle, Frame.WORLD).orThrow()
        assertNear(
            40.0 * 40.0 * 10.0 - integral(0.0, 10.0) { z -> PI * (5 + z * t) * (5 + z * t) },
            checkedProperties(widened).volume,
            what = "the hole widening upwards",
        )
    }

    @Test
    fun roundedCornersDraftWithTheSidesTheyJoin() {
        val (r, body) = 5.0 to box(40.0, 30.0, 20.0)
        val upright = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val rounded = Blends.fillet(body, upright, r, "f").orThrow()
        val walls = rounded.faces.map { it.name }.filter { it in sides || it.value.startsWith("f") }.toSet()
        val drafted = Shells.draft(rounded, walls, angle, Frame.WORLD).orThrow()
        // Each slice is the rounded rectangle moved in by z tan α all round: its corners' radius shrinks by as much.
        val slice = { z: Double -> (z * t).let { d -> (40 - 2 * d) * (30 - 2 * d) - (4 - PI) * (r - d) * (r - d) } }
        assertNear(integral(0.0, 20.0, slice), checkedProperties(drafted).volume, relative = 1e-8, what = "rounded corners drafted")
    }

    @Test
    fun aFaceNotAlongThePullCannotBeDrafted() {
        val failed = assertIs<Outcome.Failed>(Shells.draft(box(40.0, 30.0, 20.0), setOf(FaceName("box.top")), angle, Frame.WORLD))
        assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind, failed.failure.message)
    }
}
