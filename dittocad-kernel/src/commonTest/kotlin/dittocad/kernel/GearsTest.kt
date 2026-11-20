package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.GearForm
import dittocad.kernel.construct.GearSpan
import dittocad.kernel.construct.GearTeeth
import dittocad.kernel.construct.Gears
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Involute gears, internal gears and racks: their profiles as the standard rack generates them, and the solids they make. */
class GearsTest {
    private val twenty = 20.0 * PI / 180

    @Test
    fun aSpurGearReachesItsTipAndRootCirclesAndItsTeethAreAsThickAsAskedAtThePitchCircle() {
        val teeth = GearTeeth(module = 2.0, teeth = 20, pressureAngle = twenty)
        val loop = Gears.profile(teeth, GearForm.External()).orThrow().outer
        val outline = outline(loop)
        assertNear(teeth.tipRadius, outline.maxOf { it.length }, 1e-9, "tip radius")
        assertNear(teeth.rootRadius, outline.minOf { it.length }, 1e-9, "root radius")
        assertNear(22.0, teeth.tipRadius)
        assertNear(17.5, teeth.rootRadius)
        assertNear(
            PI * 2.0 / 2,
            thicknessAt(loop, teeth.pitchRadius, teeth.teeth),
            2 * Gears.FLANK_ACCURACY,
            "tooth thickness on the pitch circle",
        )
    }

    @Test
    fun aFlankIsTheInvoluteOfTheBaseCircleWithinTheTolerance() {
        val teeth = GearTeeth(module = 3.0, teeth = 31, pressureAngle = twenty)
        val outline = outline(Gears.profile(teeth, GearForm.External()).orThrow().outer)
        val rb = teeth.baseRadius
        // The tooth on the x axis's lower flank, as an involute leaving the base circle where the thickness says.
        val half = (PI * 3.0 / 2) / (2 * teeth.pitchRadius) + involute(twenty)
        val flank = outline.filter { abs(atan2(it.y, it.x) - PI / 31) < PI / 31 && it.y < it.x * tan(PI / 31) }
            .filter { it.length > teeth.pitchRadius - teeth.module / 2 && it.length < teeth.tipRadius - 1e-6 }
        assertTrue(flank.size > 20, "points on the flank")
        flank.forEach { p ->
            val expected = PI / 31 - half + involute(acos(rb / p.length))
            assertTrue(
                abs(atan2(p.y, p.x) - expected) * p.length < Gears.FLANK_ACCURACY,
                "a flank point $p off the involute by ${(atan2(p.y, p.x) - expected) * p.length}",
            )
        }
    }

    @Test
    fun theRackThatCutsAGearNeverCutsIntoItsTeethAtAnyTurnUndercutOrNot() {
        listOf(
            GearTeeth(module = 1.0, teeth = 8, pressureAngle = twenty),
            GearTeeth(module = 1.0, teeth = 12, pressureAngle = twenty, shift = 0.3, backlash = 0.05),
            GearTeeth(module = 1.0, teeth = 40, pressureAngle = twenty),
            GearTeeth(module = 1.0, teeth = 15, pressureAngle = 25.0 * PI / 180),
        ).forEach { teeth ->
            val outline = firstTooth(Gears.profile(teeth, GearForm.External()).orThrow().outer, teeth.teeth)
            val deepest = (0..TURNS).maxOf { i ->
                val phi = -PI / 4 + PI / 2 * i / TURNS
                outline.maxOf { p -> cutterDepth(teeth, p, phi) }
            }
            assertTrue(deepest < Gears.FLANK_ACCURACY, "$teeth: the rack cuts $deepest into the teeth")
        }
    }

    @Test
    fun everyToothCountAndCommonPressureAngleAndShiftMakesTeethTheRackLeavesWhole() {
        val made = listOf(14.5, 20.0, 25.0).flatMap { degrees ->
            listOf(0.0, 0.4).flatMap { shift ->
                (3..30).map { z ->
                    val teeth = GearTeeth(module = 1.0, teeth = z, pressureAngle = degrees * PI / 180, shift = shift)
                    teeth to Gears.profile(teeth, GearForm.External())
                }
            }
        }
        val refused = made.filter { it.second is Outcome.Failed }
        refused.forEach { (teeth, outcome) ->
            val failure = (outcome as Outcome.Failed).failure
            assertEquals(FailureKind.INVALID_INPUT, failure.kind, "$teeth: ${failure.message}")
        }
        assertTrue(
            refused.all {
                it.first.teeth < 8
            },
            "refused: ${refused.map { it.first to (it.second as Outcome.Failed).failure.message }}",
        )
        made.mapNotNull { (teeth, outcome) -> outcome.orNull()?.let { teeth to it } }.forEach { (teeth, profile) ->
            val outline = firstTooth(profile.outer, teeth.teeth)
            val deepest = (0..TURNS / 2).maxOf { i -> outline.maxOf { p -> cutterDepth(teeth, p, -PI / 4 + PI / 2 * i / (TURNS / 2)) } }
            assertTrue(deepest < Gears.FLANK_ACCURACY, "$teeth: the rack cuts $deepest into the teeth")
        }
    }

    @Test
    fun aGearOfFewTeethIsUndercutBelowWhereItsInvoluteWouldRun() {
        val teeth = GearTeeth(module = 1.0, teeth = 8, pressureAngle = twenty)
        val loop = Gears.profile(teeth, GearForm.External()).orThrow().outer
        val rb = teeth.baseRadius
        val half = (PI / 2) / (2 * teeth.pitchRadius) + involute(twenty)
        // Just above the base circle the tooth is thinner than its involutes would leave it.
        val at = rb + 0.01
        val involuteThickness = 2 * (half - involute(acos(rb / at))) * at
        assertTrue(thicknessAt(loop, at, teeth.teeth) < involuteThickness - 0.01, "undercut at ${teeth.teeth} teeth")
    }

    @Test
    fun gearsExtrudeIntoSoundSolidsOfTheirProfilesArea() {
        val forms = listOf(
            GearTeeth(module = 2.0, teeth = 20, pressureAngle = twenty) to GearForm.External(bore = 5.0),
            GearTeeth(module = 1.0, teeth = 7, pressureAngle = twenty) to GearForm.External(),
            GearTeeth(module = 1.5, teeth = 48, pressureAngle = twenty, backlash = 0.1) to GearForm.Internal(rim = 45.0),
            GearTeeth(module = 2.0, teeth = 6, pressureAngle = twenty) to GearForm.Rack(back = 4.0),
        )
        forms.forEach { (teeth, form) ->
            val profile = Gears.profile(teeth, form).orThrow()
            val body = Solids.extrude(profile, Frame.WORLD, 8.0, "gear").orThrow()
            val properties = checkedProperties(body)
            assertNear(area(profile) * 8.0, properties.volume, 1e-9, "$form volume")
        }
    }

    @Test
    fun anInternalGearsTipsAndRootsAndSpacesAreAsAsked() {
        val teeth = GearTeeth(module = 2.0, teeth = 40, pressureAngle = twenty)
        val profile = Gears.profile(teeth, GearForm.Internal(rim = 50.0)).orThrow()
        val hole = profile.holes.single()
        assertNear(38.0, outline(hole).minOf { it.length }, 1e-9, "tips")
        assertNear(42.5, outline(hole).maxOf { it.length }, 1e-9, "roots")
        // A space as wide as an external tooth.
        assertNear(PI, thicknessAt(hole, 40.0, 40, centre = 0.0), 2 * Gears.FLANK_ACCURACY, "space on the pitch circle")
    }

    @Test
    fun anInternalGearsShiftMovesItsTeethTowardTheAxisAndThickensThem() {
        val teeth = GearTeeth(module = 2.0, teeth = 40, pressureAngle = twenty, shift = 0.3)
        val hole = Gears.profile(teeth, GearForm.Internal(rim = 50.0)).orThrow().holes.single()
        assertNear(40.0 - 2.0 * 1.3, outline(hole).minOf { it.length }, 1e-9, "tips")
        assertNear(40.0 + 2.0 * 0.95, outline(hole).maxOf { it.length }, 1e-9, "roots")
        assertNear(PI - 2 * 0.3 * 2.0 * tan(twenty), thicknessAt(hole, 40.0, 40, centre = 0.0), 2 * Gears.FLANK_ACCURACY, "space")
    }

    @Test
    fun anInternalGearsFlanksRoundIntoItsRootsTouchingBoth() {
        // The last spaces are too narrow at their roots for the usual round: the widest that fits meets its twin there.
        listOf(
            GearTeeth(module = 2.0, teeth = 40, pressureAngle = twenty) to true,
            GearTeeth(module = 1.0, teeth = 24, pressureAngle = twenty, shift = 0.2) to true,
            GearTeeth(module = 1.0, teeth = 60, pressureAngle = 14.5 * PI / 180, shift = 0.5, backlash = 0.05) to true,
            GearTeeth(module = 1.0, teeth = 24, pressureAngle = 25.0 * PI / 180, shift = -0.2) to false,
        ).forEach { (teeth, usual) ->
            val hole = Gears.profile(teeth, GearForm.Internal(rim = teeth.pitchRadius + 5.0)).orThrow().holes.single() as ProfileLoop.Path
            val root = teeth.pitchRadius + teeth.module * (Gears.DEDENDUM - teeth.shift)
            val ends = listOf(hole.start) + hole.segments.map { it.end }
            val rounds = hole.segments.withIndex().filter { (_, it) -> it is Segment.ArcTo && it.centre.length > 1e-9 }
            assertEquals(2 * teeth.teeth, rounds.size, "$teeth: a round each side of each space")
            rounds.forEach { (i, segment) ->
                val arc = segment as Segment.ArcTo
                val from = ends[i]
                val radius = from.distanceTo(arc.centre)
                if (usual) {
                    assertNear(Gears.ROOT_ROUND * teeth.module, radius, 1e-9, "$teeth round")
                } else {
                    assertTrue(radius < Gears.ROOT_ROUND * teeth.module, "$teeth round")
                    val twin = rounds.any { (j, _) -> j == i + 1 } || rounds.any { (j, _) -> j == i - 1 }
                    assertTrue(twin, "$teeth: the round meets its twin")
                }
                assertNear(root - radius, arc.centre.length, 1e-9, "$teeth: the round touches the root circle")
                // The round leaves or meets its flank along it.
                val flank = hole.segments[if (i > 0 && hole.segments[i - 1] is Segment.CurveTo) i - 1 else i + 1] as Segment.CurveTo
                val at = if (flank === hole.segments.getOrNull(i - 1)) flank.curve.to else flank.curve.from
                val along = flank.curve.derivative(at).let { Vec2(it.x, it.y) }
                val there = flank.curve.point(at).let { Vec2(it.x, it.y) }
                val out = there - arc.centre
                assertNear(radius, out.length, 1e-9, "$teeth: the flank ends on the round")
                assertNear(0.0, (out.x * along.x + out.y * along.y) / (out.length * along.length), 1e-7, "$teeth: tangent")
            }
        }
    }

    @Test
    fun aHelicalOrHerringboneRackIsItsTeethLeaningCutSquareToItsLength() {
        val teeth = GearTeeth(module = 2.0, teeth = 4, pressureAngle = twenty)
        val form = GearForm.Rack(back = 3.0)
        val flat = area(Gears.profile(teeth, form).orThrow())
        listOf(GearSpan(6.0, 20.0 * PI / 180), GearSpan(8.0, -30.0 * PI / 180, herringbone = true)).forEach { span ->
            val body = Gears.solid(teeth, form, span, "rack").orThrow()
            val findings = BodyCheck.findings(body)
            assertTrue(findings.isEmpty(), "$span: ${findings.joinToString("; ")}")
            assertNear(flat * span.width, MassProperties.of(body).volume, 1e-8, "$span volume")
            val xs = body.vertices.map { it.position.x }
            assertNear(0.0, xs.min(), 1e-9, "$span start")
            assertNear(4 * PI * 2.0, xs.max(), 1e-9, "$span end")
            // Each tip's corner stands, up the rack, slid along as the helix leans the teeth, where it is not cut off.
            val slide = span.width * tan(span.helix)
            val (height, along) = if (span.herringbone) span.width / 2 to slide / 2 else span.width to slide
            val tips = body.vertices.map { it.position }.filter { abs(it.y - 2.0) < 1e-9 && abs(it.z) < 1e-9 }
                .map { Vec3(it.x + along, 2.0, height) }.filter { it.x in 0.1..4 * PI * 2.0 - 0.1 }
            assertTrue(tips.isNotEmpty(), "$span tips")
            tips.forEach { tip -> assertTrue(body.vertices.any { it.position.distanceTo(tip) < 1e-9 }, "$span tip at $tip") }
        }
    }

    @Test
    fun aGearOfNoWidthOrTooSteepAHelixIsRefused() {
        val teeth = GearTeeth(module = 1.0, teeth = 20, pressureAngle = twenty)
        listOf(GearSpan(0.0), GearSpan(5.0, 80.0 * PI / 180), GearSpan(Double.NaN)).forEach { span ->
            val failed = assertIs<Outcome.Failed>(Gears.solid(teeth, GearForm.External(), span, "gear"), "$span")
            assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind)
        }
    }

    @Test
    fun aRackIsItsTeethTimesThePitchLongWithStraightFlanksAtThePressureAngle() {
        val teeth = GearTeeth(module = 2.0, teeth = 5, pressureAngle = twenty)
        val outline = outline(Gears.profile(teeth, GearForm.Rack(back = 3.0)).orThrow().outer)
        assertNear(5 * PI * 2.0, outline.maxOf { it.x } - outline.minOf { it.x }, 1e-12, "length")
        assertNear(2.0, outline.maxOf { it.y }, 1e-12, "tips")
        assertNear(-2.5 - 3.0, outline.minOf { it.y }, 1e-12, "back")
        // The back is square under the teeth: its corners at both ends.
        listOf(Vec2(0.0, -5.5), Vec2(10 * PI, -5.5)).forEach { corner ->
            assertTrue(outline.any { it.distanceTo(corner) < 1e-12 }, "a corner at $corner")
        }
        assertTrue(
            outline.filter {
                it.y < -2.5 - 1e-9
            }.all { abs(it.y + 5.5) < 1e-12 || abs(it.x) < 1e-12 || abs(it.x - 10 * PI) < 1e-12 },
            "square",
        )
        // On the pitch line a tooth is half a pitch wide.
        val crossings = outline.zipWithNext().filter { (a, b) -> a.y < 0.0 != b.y < 0.0 }.map { (a, b) ->
            a.x +
                (b.x - a.x) * (-a.y) / (b.y - a.y)
        }
        assertNear(PI, crossings[1] - crossings[0], 1e-9, "a tooth on the pitch line")
    }

    @Test
    fun whatCannotBeMadeIsRefusedSayingWhy() {
        listOf(
            GearTeeth(module = 0.0, teeth = 20, pressureAngle = twenty) to GearForm.External(),
            GearTeeth(module = 1.0, teeth = 2, pressureAngle = twenty) to GearForm.External(),
            GearTeeth(module = 1.0, teeth = 20, pressureAngle = 0.0) to GearForm.External(),
            GearTeeth(module = 1.0, teeth = 20, pressureAngle = PI / 3) to GearForm.External(),
            GearTeeth(module = 1.0, teeth = 20, pressureAngle = twenty, backlash = -0.1) to GearForm.External(),
            GearTeeth(module = 1.0, teeth = 20, pressureAngle = twenty) to GearForm.External(bore = 9.0),
            GearTeeth(module = 1.0, teeth = 20, pressureAngle = twenty, shift = 1.5) to GearForm.External(),
            GearTeeth(module = 1.0, teeth = 20, pressureAngle = twenty, shift = 0.2) to GearForm.Rack(back = 2.0),
            GearTeeth(module = 1.0, teeth = 4, pressureAngle = twenty, shift = 1.5) to GearForm.Internal(rim = 20.0),
            GearTeeth(module = 1.0, teeth = 20, pressureAngle = twenty) to GearForm.Internal(rim = 11.0),
            GearTeeth(module = 1.0, teeth = 20, pressureAngle = twenty) to GearForm.Rack(back = 0.0),
            GearTeeth(module = 1.0, teeth = 20, pressureAngle = Double.NaN) to GearForm.External(),
        ).forEach { (teeth, form) ->
            val failed = assertIs<Outcome.Failed>(Gears.profile(teeth, form), "$teeth $form")
            assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind, failed.failure.message)
            assertTrue(failed.failure.remedy != null, "a remedy for: ${failed.failure.message}")
        }
    }

    /** How far [p] of a gear, turned [phi], lies inside the rack that cuts it: 0 or less where it lies outside. */
    private fun cutterDepth(teeth: GearTeeth, p: Vec2, phi: Double): Double {
        val m = teeth.module
        val r = teeth.pitchRadius
        val shift = teeth.shift * m
        val fixed = Vec2(p.x * cos(phi) - p.y * sin(phi), p.x * sin(phi) + p.y * cos(phi))
        val along = fixed.y - r * phi
        val u = along - teeth.pitch * floor(along / teeth.pitch + 0.5)
        val v = r + shift - fixed.x
        val a = teeth.pressureAngle
        val dedendum = Gears.DEDENDUM * m
        val half = teeth.pitch / 4 + teeth.backlash / 2
        val round = minOf(Gears.ROOT_ROUND * m, (half - dedendum * tan(a)) / (1 / cos(a) - tan(a)))
        val across = maxOf(0.0, half - (dedendum - round) * tan(a) - round / cos(a))
        val depth = dedendum - round
        val side = (half - v * tan(a) - abs(u)) * cos(a)
        val tip = dedendum - v
        return if (abs(u) > across && v > depth) round - Vec2(abs(u) - across, v - depth).length else minOf(side, tip)
    }

    /**
     * The tooth thickness along the circle of [radius] of the tooth centred at [centre], by where the loop's pieces cross
     * the circle, each crossing found by halving.
     */
    private fun thicknessAt(loop: ProfileLoop, radius: Double, teeth: Int, centre: Double = PI / teeth): Double {
        val crossings = pieces(loop).flatMap { piece ->
            (0 until STEPS).map { it.toDouble() / STEPS to (it + 1.0) / STEPS }
                .filter { (a, b) -> (piece(a).length - radius) * (piece(b).length - radius) < 0.0 }
                .map { (a, b) ->
                    val s = (0 until 60).fold(a to b) { (lo, hi), _ ->
                        val mid = (lo + hi) / 2
                        if ((piece(lo).length - radius) * (piece(mid).length - radius) <= 0.0) lo to mid else mid to hi
                    }.first
                    piece(s).let { atan2(it.y, it.x) }
                }
        }.filter { abs(it - centre) < PI / teeth }
        return (crossings.max() - crossings.min()) * radius
    }

    private fun area(profile: Profile) = profile.loops.sumOf {
        (it as? ProfileLoop.Path)?.signedArea()
            ?: (PI * (it as ProfileLoop.Round).radius.let { r -> r * r } * if (it.counterclockwise) 1.0 else -1.0)
    }

    /** The points of the first tooth and the spaces either side of it: every tooth is the same, turned. */
    private fun firstTooth(loop: ProfileLoop, teeth: Int) = outline(loop).filter { atan2(it.y, it.x) in 0.0..2 * PI / teeth }

    /** The loop's points, each piece drawn finely. */
    private fun outline(loop: ProfileLoop): List<Vec2> = listOf((loop as ProfileLoop.Path).start) +
        pieces(loop).flatMap { piece -> (1..STEPS).map { piece(it.toDouble() / STEPS) } }

    /** The loop's pieces, each a point for each share of the way along it from 0 to 1. */
    private fun pieces(loop: ProfileLoop): List<(Double) -> Vec2> {
        val path = loop as ProfileLoop.Path
        return (listOf(path.start) + path.segments.map { it.end }).zip(path.segments) { from, segment ->
            when (segment) {
                is Segment.LineTo -> { s: Double -> from + (segment.end - from) * s }
                is Segment.ArcTo -> {
                    val start = atan2(from.y - segment.centre.y, from.x - segment.centre.x)
                    val turn = atan2(segment.end.y - segment.centre.y, segment.end.x - segment.centre.x) - start
                    val sweep = if (turn < 0.0) turn + 2 * PI else turn
                    val radius = from.distanceTo(segment.centre);
                    { s: Double -> segment.centre + Vec2(cos(start + sweep * s), sin(start + sweep * s)) * radius }
                }
                is Segment.CurveTo -> {
                    val curve = segment.curve;
                    { s: Double -> curve.point(curve.from + (curve.to - curve.from) * s).let { Vec2(it.x, it.y) } }
                }
            }
        }
    }

    private fun involute(a: Double) = tan(a) - a

    private val Vec2.length get() = sqrt(x * x + y * y)

    private companion object {
        const val STEPS = 50
        const val TURNS = 400
    }
}
