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

    /**
     * Report 396a: a fillet picked on one straight edge between a top and a drafted side, which runs on smoothly into the
     * cone of a drafted rounded corner. It follows the whole rim round the top, as picking every edge of it would, and
     * the result is valid. Picked alone it is refused by name; it was built as a fillet ending on the cone it touches,
     * after seconds of tracing, invalid.
     */
    @Test
    fun aFilletOnADraftedRimFollowsItRoundTheCorners() {
        val (r, body) = 5.0 to box(40.0, 30.0, 20.0)
        val upright = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val rounded = Blends.fillet(body, upright, r, "f").orThrow()
        val walls = rounded.faces.map { it.name }.filter { it in sides || it.value.startsWith("f") }.toSet()
        val drafted = Shells.draft(rounded, walls, 3 * PI / 180, Frame.WORLD).orThrow()
        val rim = checkNotNull(drafted.faceNamed(FaceName("box.top"))).edges
        assertEquals(8, rim.size, "four lines and four arcs round the top")
        val side = Blends.edgesBetween(drafted, FaceName("box.top"), FaceName("box.side0"))
        val alone = assertIs<Outcome.Failed>(Blends.fillet(drafted, side, 0.5, "t")).failure
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, alone.kind, alone.message)
        assertEquals("blend the edges it runs on into as well: the whole tangent chain", alone.remedy, alone.message)
        val picked = Blends.fillet(drafted, side, 0.5, "t", chain = true).orThrow()
        val all = Blends.fillet(drafted, rim, 0.5, "t").orThrow()
        assertNear(checkedProperties(all).volume, checkedProperties(picked).volume, what = "one edge picked or the whole rim")
        assertEquals(8, picked.faces.count { it.name.value.startsWith("t") }, "a fillet face along each edge of the rim")
    }

    @Test
    fun aFaceNotAlongThePullCannotBeDrafted() {
        val failed = assertIs<Outcome.Failed>(Shells.draft(box(40.0, 30.0, 20.0), setOf(FaceName("box.top")), angle, Frame.WORLD))
        assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind, failed.failure.message)
    }
}
