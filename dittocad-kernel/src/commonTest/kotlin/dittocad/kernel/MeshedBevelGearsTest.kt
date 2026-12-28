package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A pair of bevel gears in mesh, 3 teeth to 5, their shafts square: their pitch cones touch along a line through their
 * one apex, and their back cones, square to the pitch cones there, touch along a line through the pitch point and
 * both back cones' apexes, each apex on the other cone. Two cones about different axes that touch along a line meet
 * there and in one conic besides, which is where a plane meets either: found in closed form, not traced cell by cell
 * along the line they touch on until refused as too intricate (an RC buggy's differential gears).
 */
class MeshedBevelGearsTest {
    @Test
    fun backConesTouchingAlongALineMeetThereAndInAConic() = assertMeet(Vec3.ZERO)

    /** As a file writes them: the wheel's back cone a little off the pinion's, within the resolution. */
    @Test
    fun backConesTouchingWithinTheResolutionMeetAlike() = assertMeet(Vec3(sin(PINION), 0.0, cos(PINION)) * (Tolerance.DEFAULT.linear / 2))

    private fun assertMeet(off: Vec3) {
        val first = backCone(PINION, Vec3.Z)
        val second = backCone(PI / 2 - PINION, Vec3.X).let { it.copy(frame = it.frame.copy(origin = it.frame.origin + off)) }
        val region = Aabb(Vec3(-2 * LENGTH, -2 * LENGTH, -2 * LENGTH), Vec3(2 * LENGTH, 2 * LENGTH, 2 * LENGTH))
        val met = intersect(first, second, Tolerance.DEFAULT, region)
        if (met !is SurfaceIntersection.Curves) fail("the back cones meet in curves: $met")
        val line = met.touching.singleOrNull() as? Line ?: fail("the back cones touch along one line: ${met.touching}")
        assertTrue((line.direction cross BACK).length <= 1e-9, "along the back cones' shared line: ${line.direction}")
        val others = met.curves.filter { it !in met.touching }
        assertTrue(others.isNotEmpty(), "they meet in a conic besides")
        others.forEach { curve ->
            val range =
                0.0..(
                    curve.period ?: (curve as? IntersectionCurve)?.knots?.last() ?: (curve as? Parabola)?.let { 1.0 }
                        ?: fail("a conic: $curve")
                    )
            (0..SAMPLES).map { range.start + (range.endInclusive - range.start) * it / SAMPLES }.map(curve::point)
                .filter { region.contains(it) }
                .forEach { p ->
                    val gap = maxOf(abs(first.signedDistance(p)), abs(second.signedDistance(p)))
                    assertTrue(gap <= Tolerance.DEFAULT.linear, "the conic lies on both cones: $p is $gap off")
                }
        }
    }

    @Test
    fun meshedBlanksMeetAlike() {
        val pinion = blank(PINION, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), RIM, "pinion")
        val wheel = blank(PI / 2 - PINION, Frame(Vec3.ZERO, Vec3.Z, Vec3.X), 0.0, "wheel")
        val volumes = listOf(pinion to wheel, wheel to pinion).map { (one, other) ->
            when (val met = Booleans.intersect(one, other)) {
                is Outcome.Done -> if (met.value.isEmpty) 0.0 else MassProperties.of(met.value).volume
                is Outcome.Failed -> fail("the gears in mesh refused: ${met.failure}")
            }
        }
        assertTrue(abs(volumes[0] - volumes[1]) <= 1e-6, "either way round the gears share as much: $volumes")
    }

    /** Tooth flanks of each, planes through the gears' one apex a little off the pitch line, crossing each other to the heel. */
    @Test
    fun meshedToothFlanksMeetAlike() = listOf(Tolerance.DEFAULT, FILE).forEach { tolerance -> flanksMeetAlike(tolerance) }

    /**
     * The back cones' other conic is a parabola, written in closed form: the pinion's cut edge crosses the wheel's back
     * cone where that parabola crosses the cut's plane. Looked for along a span of the parabola about the edge, and none
     * given for a parabola, it was not looked for at all, and the gears met in 0.15 mm³ more than they do: an RC buggy's
     * differential gears were refused pair after pair. They meet
     * touching as they do midway between the wheel moved a hair one way and the other.
     */
    @Test
    fun aCutPinionMeetsTheWheelAsItDoesMidwayBetweenAHairEitherSide() {
        val pinion = cutPinion(1e-3)
        val (before, touching, after) = listOf(-HAIR, 0.0, HAIR).map { off ->
            meshed(pinion, Vec3(sin(PINION), 0.0, cos(PINION)) * off, Tolerance.DEFAULT).first()
        }
        assertTrue(abs(touching - (before + after) / 2) <= PRECISION, "touching, midway: $before, $touching, $after")
    }

    /**
     * A cut across the pinion whose edge on its back cone runs within a small angle of the line the back cones touch on,
     * through the point where the cones' conic crosses that line: the edge lies within the resolution of the wheel's
     * back cone for a long way either side, and its crossing found anywhere along there left the cut the wheel's cone
     * takes from the conic ending at another corner (an RC buggy's differential gears, refused as faces either side of
     * a cut lying on one side of the other solid). It crosses where the conic does.
     */
    @Test
    fun aCutAlongTheTouchingLineCrossesItWhereTheConicDoes() = listOf(Tolerance.DEFAULT, FILE).forEach { tolerance ->
        listOf(1e-3, 1e-2).forEach { turn -> cutAlongTheTouchingLine(tolerance, turn) }
    }

    private fun cutAlongTheTouchingLine(tolerance: Tolerance, turn: Double) {
        val volumes =
            meshed(cutPinion(turn), Vec3.ZERO, tolerance) { "turned $turn at ${tolerance.linear}, the gears in mesh refused: $it" }
        assertTrue(abs(volumes[0] - volumes[1]) <= PRECISION, "turned $turn at ${tolerance.linear}, either way round alike: $volumes")
    }

    /** The pinion cut by a plane through the point where the back cones' conic crosses their line, [turn] off that line. */
    private fun cutPinion(turn: Double): Body {
        val (first, second) = backCone(PINION, Vec3.Z) to backCone(PI / 2 - PINION, Vec3.X)
        val region = Aabb(Vec3(-2 * LENGTH, -2 * LENGTH, -2 * LENGTH), Vec3(2 * LENGTH, 2 * LENGTH, 2 * LENGTH))
        val met = intersect(first, second, Tolerance.DEFAULT, region) as? SurfaceIntersection.Curves ?: fail("the back cones meet")
        val crossing = met.crossings.minByOrNull { it.distanceTo(PITCH_POINT) } ?: fail("the conic crosses the line")
        val normal = first.normal(first.parameters(crossing)).normalized()
        val along = (BACK * cos(turn) + (normal cross BACK) * sin(turn)).normalized()
        val size = 4 * LENGTH
        val side = Solids.box(
            Vec3(size, size, size),
            "side",
            Frame(crossing - normal * (size / 2) - along * (size / 2), normal, along),
        ).orThrow()
        return Booleans.subtract(blank(PINION, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), RIM, "pinion"), side).orThrow()
    }

    @Test
    fun offsetBackConesLeaveOneContinuousBranch() {
        val pinion = cutPinion(1e-3)
        val pitch = PITCH_POINT.normalized()
        val volumes = listOf(-1e-5, 0.0, 1e-5).map { shift ->
            val both = meshed(pinion, pitch * shift, Tolerance.DEFAULT)
            assertTrue(abs(both.first() - both.last()) <= PRECISION, "shift $shift, either order: $both")
            both.first()
        }
        val (before, touching, after) = volumes
        assertTrue(before > touching && touching > after, "overlap decreases: $volumes")
        assertTrue(abs(touching - (before + after) / 2) <= PRECISION, "touching midway: $volumes")
    }

    @Test
    fun tangentFlanksPartInTheSameOrderEitherSideOfContact() {
        for ((turn, fit) in listOf(1e-2 to Tolerance.DEFAULT, 1.0 to FILE)) {
            val pinion = cutPinion(turn)
            val offset = PITCH_POINT.normalized() * (fit.linear / 2)
            val volumes = listOf(-offset, Vec3.ZERO, offset).map { shift ->
                val both = meshed(pinion, shift, fit)
                assertTrue(abs(both.first() - both.last()) <= PRECISION, "turn $turn at $shift: $both")
                both.first()
            }
            assertTrue(volumes.first() > volumes.last(), "moving apart reduces the overlap: $volumes")
            assertTrue(abs(volumes[1] - (volumes.first() + volumes.last()) / 2) <= PRECISION, "touching midway: $volumes")
        }
    }

    @Test
    fun onlyPairsAtTheGearsAreSplit() {
        fun pairs(count: Int): Long {
            val pinion = cutPinion(1e-3)
            val other = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (2 * LENGTH + 2 * i), "other$i") }
            val stock = Body(pinion.faces + other.flatMap { it.faces })
            val before = BooleanWork.pairs
            val both = meshed(stock, PITCH_POINT.normalized() * 1e-5, Tolerance.DEFAULT)
            assertTrue(both.first() > 0.0 && abs(both.first() - both.last()) <= PRECISION)
            return BooleanWork.pairs - before
        }
        val small = pairs(10)
        assertTrue(small > 0 && small == pairs(1000))
    }

    /** What [pinion] and the wheel, moved by [off], share, worked out either way round. */
    private fun meshed(
        pinion: Body,
        off: Vec3,
        tolerance: Tolerance,
        refused: (Any) -> String = { "the gears in mesh refused: $it" },
    ): List<Double> {
        val wheel = blank(PI / 2 - PINION, Frame(off, Vec3.Z, Vec3.X), RIM, "wheel")
        return listOf(pinion to wheel, wheel to pinion).map { (one, other) ->
            when (val meeting = Booleans.intersect(one, other, tolerance) { true }) {
                is Outcome.Done -> {
                    val findings = BodyCheck.findingsSince(meeting.value, listOf(one, other), tolerance)
                    assertTrue(findings.isEmpty(), "offset $off: $findings")
                    if (meeting.value.isEmpty) 0.0 else MassProperties.of(meeting.value).volume
                }
                is Outcome.Failed -> fail(refused(meeting.failure))
                null -> fail("stopped")
            }
        }
    }

    private fun flanksMeetAlike(tolerance: Tolerance) = listOf(0.0, 1e-4, 1e-2).forEach { lean ->
        val slot = { turn: Vec3, side: Double, name: String ->
            box(4 * LENGTH, 2 * LENGTH, 4 * LENGTH, Vec3(-2 * LENGTH, if (side > 0) 0.0 else -2 * LENGTH, -2 * LENGTH), name)
                .transformed(Transform.rotation(turn, lean * side, Vec3.ZERO))
        }
        val pinion = Booleans.subtract(blank(PINION, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), RIM, "pinion"), slot(Vec3.Z, 1.0, "gap")).orThrow()
        val wheel = Booleans.subtract(
            blank(PI / 2 - PINION, Frame(Vec3.ZERO, Vec3.Z, Vec3.X), RIM, "wheel"),
            slot(Vec3.X, -1.0, "space"),
        ).orThrow()
        val volumes = listOf(pinion to wheel, wheel to pinion).map { (one, other) ->
            when (val met = Booleans.intersect(one, other, tolerance) { true }) {
                is Outcome.Done -> if (met.value.isEmpty) 0.0 else MassProperties.of(met.value).volume
                is Outcome.Failed -> fail("leaning $lean at ${tolerance.linear}, the gears in mesh refused: ${met.failure}")
                null -> fail("stopped")
            }
        }
        assertTrue(abs(volumes[0] - volumes[1]) <= 1e-6, "leaning $lean, either way round the gears share as much: $volumes")
    }

    /**
     * Curved flanks, cones from the gears' apex touching each other along the pitch line, as mating teeth touch at the
     * pitch point. Each flank meets the two back cones in curves that leave the pitch point tangent to each other and
     * lie within the resolution of each other for a long way: the split face's boundary is walked told apart where they
     * part (an RC buggy's differential gears, refused as a split face's boundary that does not close).
     */
    @Test
    fun curvedFlanksTouchingAtThePitchLineMeetAlike() = listOf(Tolerance.DEFAULT, FILE).forEach { tolerance ->
        val pitch = PITCH_POINT.normalized()
        val flank = { side: Double, name: String ->
            val axis = (pitch * cos(FLANK) + Vec3.Y * (side * sin(FLANK))).normalized()
            val wide = 2 * LENGTH * tan(FLANK)
            Solids.revolve(
                Profile(
                    ProfileLoop.Path(
                        Vec2(0.0, 0.0),
                        listOf(
                            Segment.LineTo(Vec2(wide, 2 * LENGTH)),
                            Segment.LineTo(Vec2(0.0, 2 * LENGTH)),
                            Segment.LineTo(Vec2(0.0, 0.0)),
                        ),
                    ),
                ),
                Frame(Vec3.ZERO, axis.anyPerpendicular(), axis),
                Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
                2 * PI,
                name,
            ).orThrow()
        }
        val pinion = Booleans.subtract(blank(PINION, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), RIM, "pinion"), flank(1.0, "gap")).orThrow()
        val wheel = Booleans.subtract(
            blank(PI / 2 - PINION, Frame(Vec3.ZERO, Vec3.Z, Vec3.X), RIM, "wheel"),
            flank(-1.0, "space"),
        ).orThrow()
        val volumes = listOf(pinion to wheel, wheel to pinion).map { (one, other) ->
            when (val met = Booleans.intersect(one, other, tolerance) { true }) {
                is Outcome.Done -> if (met.value.isEmpty) 0.0 else MassProperties.of(met.value).volume
                is Outcome.Failed -> fail("curved at ${tolerance.linear}, the gears in mesh refused: ${met.failure}")
                null -> fail("stopped")
            }
        }
        // Worked at a file's accuracy the thin slivers where the flanks part from the back cones are cut within it: the
        // volumes agree to the project's precision.
        assertTrue(
            abs(volumes[0] - volumes[1]) <= PRECISION,
            "curved at ${tolerance.linear}, either way round the gears share as much: $volumes",
        )
    }

    /**
     * The curve where a curved flank meets the wheel's back cone runs through the pitch point tangent to the line the
     * back cones touch on, and lies within the resolution of the pinion's back cone for some way either side: it meets
     * it there, found in a few spans, not halved span by span all along until refused.
     */
    @Test
    fun aFlankEdgeOnOneBackConeMeetsTheOtherAtThePitchPoint() {
        val axis = (PITCH_POINT.normalized() * cos(FLANK) - Vec3.Y * sin(FLANK)).normalized()
        val flank = Cone(Frame.fromZ(Vec3.ZERO, axis), 0.0, tan(FLANK))
        val (pinion, wheel) = backCone(PINION, Vec3.Z) to backCone(PI / 2 - PINION, Vec3.X)
        val region = Aabb(PITCH_POINT - Vec3(5.0, 5.0, 5.0), PITCH_POINT + Vec3(5.0, 5.0, 5.0))
        val met = intersect(flank, wheel, Tolerance.DEFAULT, region) as? SurfaceIntersection.Curves ?: fail("the flank meets the back cone")
        val edge = met.curves.minBy { curve -> curve.point(curve.parameter(PITCH_POINT)).distanceTo(PITCH_POINT) } as? IntersectionCurve
            ?: fail("a traced curve")
        val contact = curveSurfaceContact(edge, 0.0, edge.knots.last(), pinion, Tolerance.DEFAULT)
        val meets = contact.parameters.map(edge::point).filter { it.distanceTo(PITCH_POINT) <= 1.0 }
        assertTrue(meets.isNotEmpty() && meets.all { it.distanceTo(PITCH_POINT) <= 0.1 }, "met at the pitch point: $meets")
    }

    /**
     * The back cone of a gear about [axis] whose pitch cone opens at [half] from it: square to the pitch cone's line in
     * the plane of x and z at the pitch point, its apex on the axis.
     */
    private fun backCone(half: Double, axis: Vec3): Cone {
        val radial = if (axis == Vec3.Z) Vec3.X else Vec3.Z
        val pitch = PITCH_POINT
        val height = pitch dot axis
        // The back cone opens away from the gear's apex at the complement of the pitch angle, as wide as the pitch circle
        // at the pitch point's height.
        return Cone(Frame.fromZ(axis * height, -axis, radial), pitch dot radial, tan(PI / 2 - half)).also {
            check(abs(it.signedDistance(pitch)) < 1e-12)
        }
    }

    /**
     * A gear's blank turned about the y of [frame]: its pitch cone from [FACE] in from the pitch point out to it, or to
     * a [rim] that far of the way to its back cone's apex past it, as a tooth stands, its back cone from there halfway
     * to the axis, and flat ends to the axis.
     */
    private fun blank(half: Double, frame: Frame, rim: Double, name: String): Body {
        val outer = Vec2(LENGTH * sin(half), LENGTH * cos(half))
        val inner = outer * ((LENGTH - FACE) / LENGTH)
        val apex = Vec2(0.0, LENGTH / cos(half))
        val back = outer + (apex - outer) * 0.5
        val path = listOf(outer - (apex - outer) * rim, inner, Vec2(0.0, inner.y), Vec2(0.0, back.y), back)
        return Solids.revolve(
            Profile(ProfileLoop.Path(path.last(), path.map(Segment::LineTo))),
            frame,
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            name,
        ).orThrow()
    }

    private companion object {
        /** The pinion's pitch angle, 3 teeth to the wheel's 5. */
        val PINION = atan(3.0 / 5.0)
        const val LENGTH = 30.0
        const val FACE = 10.0
        const val RIM = 0.1

        /** The half-angle of a curved flank: a cone from the gears' apex touching the plane of the shafts along the pitch line. */
        const val FLANK = 0.3

        /** The accuracy a file's gears are worked at, their edges a few tenths of a micron off their faces. */
        val FILE = Tolerance.DEFAULT.copy(linear = 5e-4, angular = 5e-7)
        const val SAMPLES = 64

        /** How far the wheel is moved along the pitch line either way from touching. */
        const val HAIR = 1e-4

        /** A project's precision, four decimal places of a millimetre. */
        const val PRECISION = 1e-4
        val PITCH_POINT = Vec3(sin(PINION), 0.0, cos(PINION)) * LENGTH

        /** The back cones' shared line: square to the pitch line in the plane of the shafts. */
        val BACK = Vec3(cos(PINION), 0.0, -sin(PINION))
    }
}
