package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.numbers.Message
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The teeth of an involute gear or rack, in millimetres and radians, cut by the standard basic rack (ISO 53, profile A):
 * [module] the pitch circle's diameter per tooth, [teeth] how many, [pressureAngle] the angle the flanks make with the
 * pitch circle's radius where they cross it, [shift] how far the generating rack stands from the pitch circle toward
 * the teeth's tips, in modules, and [backlash] the thickness taken off each tooth at the pitch circle.
 */
data class GearTeeth(val module: Double, val teeth: Int, val pressureAngle: Double, val shift: Double = 0.0, val backlash: Double = 0.0) {
    val pitchRadius: Double get() = module * teeth / 2

    val baseRadius: Double get() = pitchRadius * cos(pressureAngle)

    /** The circle an external gear's tips reach. */
    val tipRadius: Double get() = pitchRadius + module * (Gears.ADDENDUM + shift)

    /** The circle an external gear's roots reach. */
    val rootRadius: Double get() = pitchRadius - module * (Gears.DEDENDUM - shift)

    /** The distance from one tooth to the next along the pitch circle, or along a rack's pitch line. */
    val pitch: Double get() = PI * module
}

/**
 * How a gear's teeth run across its [width]: along its axis, or leaning [helix] radians from it at the pitch circle, a
 * positive helix right-handed, and where it is a [herringbone] leaning that way up to the middle and back above it.
 */
data class GearSpan(val width: Double, val helix: Double = 0.0, val herringbone: Boolean = false) {
    /** The stretches across the width that move the teeth [by] in all: one, or two moving half of it each way. */
    internal fun <S : Stretch> halves(by: Double, stretch: (Double, Double) -> S): List<S> =
        if (herringbone) listOf(stretch(width / 2, by / 2), stretch(width / 2, -by / 2)) else listOf(stretch(width, by))
}

/** What a gear's teeth are cut into. */
sealed interface GearForm {
    /** A gear with its teeth outward, round a bore of [bore] radius, or solid to its axis at 0. */
    data class External(val bore: Double = 0.0) : GearForm

    /** A ring gear with its teeth inward, its outside a circle of [rim] radius. */
    data class Internal(val rim: Double) : GearForm

    /** A straight rack with its teeth along x, pointing along y, [back] deep below its roots. */
    data class Rack(val back: Double) : GearForm
}

/** [teeth] that mesh with a gear of [mateTeeth] teeth on a shaft at [shaftAngle] to theirs. */
data class BevelPair(val teeth: GearTeeth, val mateTeeth: Int, val shaftAngle: Double)

/**
 * Involute gear profiles, drawn in a plane about its origin: an external gear's flanks are involutes of its base
 * circle above the root round the rack's rounded tips generate, which is also where a gear of few teeth is undercut; an
 * internal gear's spaces are involutes from its tips to its roots; a rack's flanks are straight, rounded into its roots.
 */
object Gears {
    /** The basic rack's addendum, dedendum and root round, in modules (ISO 53, profile A). */
    const val ADDENDUM = 1.0
    const val DEDENDUM = 1.25
    const val ROOT_ROUND = 0.38

    /** The least number of teeth an external or internal gear is made with; a rack has one at least. */
    const val LEAST_TEETH = 3

    /**
     * How near, in millimetres, a flank's cubic keeps to its involute or its generated root: ten nanometres, a hundredth
     * of the finest gear grade's profile tolerance, with as few pieces as keep a gear quick to build and draw.
     */
    const val FLANK_ACCURACY = 1e-5

    /** The steepest a gear's teeth lean along its axis, its helix angle at the pitch circle: 75°. */
    const val WIDEST_HELIX = 5 * PI / 12

    /** The widest pressure angle a flank is cut at. */
    const val WIDEST_PRESSURE_ANGLE = PI / 4

    /** The profile of [teeth] cut into [form], or why there is none. */
    fun profile(teeth: GearTeeth, form: GearForm, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Profile> = outcomeOf {
        check(teeth, form, tolerance)
        when (form) {
            is GearForm.External -> external(teeth, form, tolerance)
            is GearForm.Internal -> internal(teeth, form, tolerance)
            is GearForm.Rack -> rack(teeth, form, tolerance)
        }
    }

    /**
     * The solid gear or rack of [teeth] cut into [form], its profile on [Frame.WORLD]'s xy plane, run up z across [span]:
     * straight, or with its teeth leaning at the span's helix, a gear's turning about z and a rack's sliding along x, the
     * way back halfway up where it is a herringbone. A leaning rack is cut square at its ends, as a rack cut to length is.
     */
    fun solid(teeth: GearTeeth, form: GearForm, span: GearSpan, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf {
            checkSpan(span, tolerance)
            val helix = span.helix
            when {
                abs(
                    helix,
                ) <= tolerance.angular -> Solids.extrude(profile(teeth, form, tolerance).orFail(), Frame.WORLD, span.width, name, tolerance)
                form is GearForm.Rack -> leaningRack(teeth, form, span, name, tolerance)
                else -> {
                    // The teeth lean at the helix where they cross the pitch circle, so they turn its tangent there per its radius.
                    val turn = span.width * tan(helix) / teeth.pitchRadius
                    Solids.twisted(
                        profile(teeth, form, tolerance).orFail(),
                        Frame.WORLD,
                        span.halves(turn) { w, t ->
                            Twist(w, t)
                        },
                        name,
                        tolerance,
                    )
                }
            }.orFail()
        }

    /** A rack whose teeth lean along x as [span]'s helix says: one long enough to fill its length at every height, cut to it. */
    private fun leaningRack(teeth: GearTeeth, form: GearForm.Rack, span: GearSpan, name: String, tolerance: Tolerance): Outcome<Body> {
        check(teeth, form, tolerance)
        val slide = span.width * tan(span.helix)
        val beyond = ceil(abs(slide) / teeth.pitch).toInt() + 1
        val stretches = span.halves(slide) { w, x -> Lean(w, Vec2(x, 0.0)) }
        val long = Solids.leaning(rack(teeth, form, tolerance, beyond), Frame.WORLD, stretches, name, tolerance).orFail()
        val m = teeth.module
        val below = (DEDENDUM + 1) * m + form.back
        val length = Vec3(teeth.teeth * teeth.pitch, below + (ADDENDUM + 1) * m, span.width + 2 * m)
        val cut = Solids.box(length, "$name.length", Frame.WORLD.copy(origin = Vec3(0.0, -below, -m)), tolerance).orFail()
        return Booleans.intersect(long, cut, tolerance)
    }

    /** Straight teeth about +Z from the pitch apex. The module is at the large end, the width along the pitch cone. */
    fun bevel(pair: BevelPair, width: Double, bore: Double, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf {
            val (teeth, mateTeeth, shaftAngle) = pair
            check(teeth, GearForm.External(), tolerance)
            if (mateTeeth < LEAST_TEETH) invalid("the mating gear has too few teeth", "use $LEAST_TEETH teeth at least")
            if (!shaftAngle.isFinite() || shaftAngle <= tolerance.angular || shaftAngle >= PI - tolerance.angular) {
                invalid("the shafts do not form a gear angle", "use an angle between 0 and 180 degrees")
            }
            if (teeth.shift != 0.0) invalid("a shifted bevel tooth needs its mate's shift", "use an unshifted pair")
            BevelGear(teeth, mateTeeth, shaftAngle, width, bore, tolerance).solid(name)
        }

    private fun checkSpan(span: GearSpan, tolerance: Tolerance) {
        if (!span.width.isFinite() || !span.helix.isFinite()) invalid("a gear's width or helix is not a finite number", "check its sizes")
        if (span.width <= tolerance.linear) {
            invalid(Message.say("a gear's width of {} is not more than nothing", length(span.width)), "use a wider gear")
        }
        if (abs(span.helix) >= WIDEST_HELIX) {
            invalid(
                Message.say("a helix of {} leans the teeth more than {}", angle(span.helix), angle(WIDEST_HELIX)),
                "use a smaller helix",
            )
        }
    }

    /** Fails naming what is wrong where [teeth] cut into [form] cannot be made. */
    private fun check(teeth: GearTeeth, form: GearForm, tolerance: Tolerance) {
        val sizes = listOf(teeth.module, teeth.pressureAngle, teeth.shift, teeth.backlash) + when (form) {
            is GearForm.External -> form.bore
            is GearForm.Internal -> form.rim
            is GearForm.Rack -> form.back
        }
        if (sizes.any { !it.isFinite() }) invalid("a gear's sizes are not all finite numbers", "check its sizes")
        checkTeeth(teeth, form, tolerance)
        checkForm(teeth, form, tolerance)
    }

    private fun checkTeeth(teeth: GearTeeth, form: GearForm, tolerance: Tolerance) {
        if (teeth.module <= tolerance.linear) {
            invalid(Message.say("a gear's module of {} is not more than nothing", length(teeth.module)), "use a larger module")
        }
        val least = if (form is GearForm.Rack) 1 else LEAST_TEETH
        if (teeth.teeth < least) invalid("a gear of ${teeth.teeth} teeth cannot be made", "use $least teeth at least")
        if (teeth.pressureAngle <= tolerance.angular || teeth.pressureAngle >= WIDEST_PRESSURE_ANGLE) {
            invalid(
                Message.say("a pressure angle of {} is not between 0 and {}", angle(teeth.pressureAngle), angle(WIDEST_PRESSURE_ANGLE)),
                "use a pressure angle such as 20°",
            )
        }
        if (teeth.backlash < 0.0 || teeth.backlash >= teeth.pitch / 2) {
            invalid(
                Message.say("a backlash of {} is not from 0 to under half the pitch, {}", length(teeth.backlash), length(teeth.pitch / 2)),
                "use a smaller backlash",
            )
        }
        if (form is GearForm.Rack && teeth.shift != 0.0) invalid("a rack has no profile shift", "set the shift to 0")
        if (form is GearForm.External && teeth.rootRadius <= tolerance.linear) {
            invalid("the roots of ${teeth.teeth} teeth reach the axis", "use more teeth, or a larger profile shift")
        }
        if (form is GearForm.Internal && internalTip(teeth) <= tolerance.linear) {
            invalid("the tips of ${teeth.teeth} internal teeth reach the axis", "use more teeth, or a smaller profile shift")
        }
    }

    private fun checkForm(teeth: GearTeeth, form: GearForm, tolerance: Tolerance) {
        when (form) {
            is GearForm.External -> if (form.bore < 0.0 || form.bore >= teeth.rootRadius - tolerance.linear) {
                invalid(
                    Message.say("a bore of {} radius does not fit within the roots, at {}", length(form.bore), length(teeth.rootRadius)),
                    "use a smaller bore",
                )
            }
            is GearForm.Internal -> if (form.rim <= internalRoot(teeth) + tolerance.linear) {
                invalid(
                    Message.say("a rim of {} radius does not reach past the roots, at {}", length(form.rim), length(internalRoot(teeth))),
                    "use a larger rim",
                )
            }
            is GearForm.Rack -> if (form.back <= tolerance.linear) {
                invalid(Message.say("a rack's back of {} is not more than nothing", length(form.back)), "use a deeper back")
            }
        }
    }

    /**
     * The rack's root round and the half of its tip, between the rounds, where it stands at a gear's rolling line ([Cutter]):
     * the round of [ROOT_ROUND] modules, or smaller where the tip is too narrow for two of them.
     */
    private fun cutter(teeth: GearTeeth, tolerance: Tolerance): Cutter {
        val m = teeth.module
        val a = teeth.pressureAngle
        val dedendum = DEDENDUM * m
        // Half the rack tooth's width on its reference line, widened by the backlash taken off the gear's teeth.
        val half = teeth.pitch / 4 + teeth.backlash / 2
        val widest = (half - dedendum * tan(a)) / (1 / cos(a) - tan(a))
        if (widest <= tolerance.linear) {
            invalid(
                Message.say("at a pressure angle of {} the rack's tips come to a point before its full depth", angle(a)),
                "use a smaller pressure angle",
            )
        }
        val round = min(ROOT_ROUND * m, widest)
        val across = (half - (dedendum - round) * tan(a) - round / cos(a)).coerceAtLeast(0.0)
        return Cutter(round, across, dedendum - round)
    }

    private fun external(teeth: GearTeeth, form: GearForm.External, tolerance: Tolerance): Profile {
        val z = teeth.teeth
        val (root, flank) = lowerFlank(teeth, tolerance)
        val middle = PI / z
        val tipStart = flank.last().endPoint
        val tipEnd = mirrored(tipStart, middle)
        val upper = flank.asReversed().map { it.mirroredIn(middle) }
        val tooth: List<Stroke> = flank + Stroke.Arc(tipEnd) + upper
        val start = mirrored(root, 0.0)
        val period = (if (start.distanceTo(root) > tolerance.linear) listOf(Stroke.Arc(root)) else emptyList()) + tooth
        val outline = (0 until z).flatMap { k -> period.map { it.turned(TWO_PI * k / z) } }
        val bore = form.bore.takeIf { it > 0.0 }?.let { listOf(ProfileLoop.Round(Vec2(0.0, 0.0), it)) }.orEmpty()
        return Profile(closed(start, outline), bore)
    }

    /**
     * The flank below the middle of the tooth centred at half a pitch round from the x axis, from its root up to its tip:
     * the round the rack's tip generates, then the involute, which the round cuts into where the gear is undercut. With
     * the point on the root circle it starts from.
     */
    private fun lowerFlank(teeth: GearTeeth, tolerance: Tolerance): Pair<Vec2, List<Stroke>> {
        val a = teeth.pressureAngle
        val rb = teeth.baseRadius
        val r = teeth.pitchRadius
        val shift = teeth.shift * teeth.module
        val cutter = cutter(teeth, tolerance)
        val beyond = cutter.depth - shift
        if (beyond <= tolerance.linear) {
            invalid(
                Message.say("a profile shift of {} puts the rack's tip round outside the pitch circle", Message.Size.Number(teeth.shift)),
                Message.say("use a profile shift under {}", Message.Size.Number(DEDENDUM - ROOT_ROUND)),
            )
        }
        val round = Generated(r, shift, cutter)
        // From the bottom of the space to where the round meets the rack's straight flank.
        val bottom = -cutter.across / r
        val flankMeets = (beyond / tan(a) - cutter.across) / r
        val toothHalf = (teeth.pitch / 2 - teeth.backlash + 2 * shift * tan(a)) / (2 * r) + involute(a)
        val start = PI / teeth.teeth - toothHalf
        val involuteAngle = { radius: Double -> start + involuteOf(radius / rb) }
        // How far the round lies past the involute, toward the tooth, where it is beyond the base circle.
        val past = { phi: Double -> round.point(phi).let { if (it.length < rb) null else polar(it) - involuteAngle(it.length) } }
        // Where the rack's straight flank first touches beyond the base circle's tangent, the involute runs from that circle
        // and the round cuts into it: the flank is the round up to where it crosses the involute.
        val undercut = (past(flankMeets) ?: 0.0) < -tolerance.angular
        val joins = if (undercut) {
            // The round reaches the base circle where it grows past it, and crosses the involute beyond.
            val reaches = halved(bottom, flankMeets) { round.point(it).length >= rb }
            crossing(reaches, flankMeets, teeth) { phi -> (past(phi) ?: -1.0) >= 0.0 }
        } else {
            flankMeets
        }
        val join = round.point(joins)
        val tip = teeth.tipRadius
        if (join.length >= tip - tolerance.linear) {
            invalid("the teeth of ${teeth.teeth} are undercut up to their tips", "use more teeth, or a larger profile shift")
        }
        val tipHalf = toothHalf - involuteOf(tip / rb)
        if (tipHalf * tip <= tolerance.linear) {
            invalid("the teeth of ${teeth.teeth} come to a point below their tips", "use a smaller profile shift, or more teeth")
        }
        val fillet = Stroke.Curve(fitted(bottom, joins, round::point, round::slope).withEnd(join))
        val roll = { radius: Double -> (radius * radius / (rb * rb) - 1).coerceAtLeast(0.0) / 2 }
        val flank = fitted(roll(join.length), roll(tip), { involutePoint(rb, start, it) }, { involuteSlope(rb, start, it) })
        return round.point(bottom) to listOf(fillet, Stroke.Curve(flank.withStart(join)))
    }

    /**
     * Where along [from] to [to] the root round last crosses out of the involute ([cuts] true before, false after): found
     * among [UNDERCUT_SAMPLES] places, then halved to the end.
     */
    private fun crossing(from: Double, to: Double, teeth: GearTeeth, cuts: (Double) -> Boolean): Double {
        val places = (0..UNDERCUT_SAMPLES).map { from + (to - from) * it / UNDERCUT_SAMPLES }
        val last = places.indexOfLast(cuts).takeIf { it in 0 until UNDERCUT_SAMPLES }
            ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "the undercut flank of ${teeth.teeth} teeth that the root round does not cross is not built yet",
                remedy = "use more teeth, or a larger profile shift",
            )
        return halved(places[last], places[last + 1]) { !cuts(it) }
    }

    /** The first place along [from] to [to] where [past] holds, it not holding at [from] and holding at [to], by halving. */
    private fun halved(from: Double, to: Double, past: (Double) -> Boolean): Double =
        (0 until HALVINGS).fold(from to to) { (before, after), _ ->
            val middle = (before + after) / 2
            if (past(middle)) before to middle else middle to after
        }.second

    /**
     * A ring gear's teeth: each space the shape of an external tooth of the opposite shift, widened by the backlash, its
     * flanks involutes from the tips, or radial below the base circle, out to the round into the root circle.
     */
    private fun internal(teeth: GearTeeth, form: GearForm.Internal, tolerance: Tolerance): Profile {
        val z = teeth.teeth
        val rb = teeth.baseRadius
        val inner = internalTip(teeth)
        val outer = internalRoot(teeth)
        val shift = teeth.shift * teeth.module
        // Half a space's width at the base circle, as an angle: the teeth thicken as the shift moves them toward the axis.
        val spaceHalf =
            (teeth.pitch / 2 + teeth.backlash - 2 * shift * tan(teeth.pressureAngle)) / (2 * teeth.pitchRadius) +
                involute(teeth.pressureAngle)
        val from = maxOf(inner, rb)
        val innerHalf = spaceHalf - involuteOf(from / rb)
        if ((spaceHalf - involuteOf(outer / rb)) * outer <= tolerance.linear) {
            invalid(
                "the spaces of ${teeth.teeth} internal teeth come to a point before their roots",
                "use more teeth, or a smaller profile shift",
            )
        }
        if ((PI / z - innerHalf) * inner <= tolerance.linear) {
            invalid("the ${teeth.teeth} internal teeth come to a point before their tips", "use more teeth, or a larger profile shift")
        }
        val root = InternalRoot(rb, -spaceHalf, outer)
        val round = if (root.fits(ROOT_ROUND * teeth.module, from)) ROOT_ROUND * teeth.module else root.widest(from)
        val tangent = root.tangent(round)
        val roll = { radius: Double -> (radius * radius / (rb * rb) - 1) / 2 }
        val involuteCurve =
            fitted(roll(from), tangent * tangent / 2, { involutePoint(rb, -spaceHalf, it) }, { involuteSlope(rb, -spaceHalf, it) })
        val radial = if (inner < rb - tolerance.linear) listOf(Stroke.Line(polarPoint(rb, -spaceHalf))) else emptyList()
        val centre = root.centre(round)
        val lower: List<Stroke> = radial + Stroke.Curve(involuteCurve) + Stroke.Arc(centre * (outer / centre.length), centre)
        val upper = mirroredFlank(lower, inner, innerHalf)
        val start = polarPoint(inner, -innerHalf)
        val space = lower + Stroke.Arc(mirrored(lower.last().endPoint, 0.0)) + upper
        val period = space + Stroke.Arc(polarPoint(inner, TWO_PI / z - innerHalf))
        val outline = (0 until z).flatMap { k -> period.map { it.turned(TWO_PI * k / z) } }
        return Profile(ProfileLoop.Round(Vec2(0.0, 0.0), form.rim), listOf(closed(start, outline.dropShort(start, tolerance))))
    }

    /** [lower], a flank from radius [inner] at half-angle [half] below the x axis, seen in the x axis and run back down. */
    private fun mirroredFlank(lower: List<Stroke>, inner: Double, half: Double): List<Stroke> {
        val ends = listOf(polarPoint(inner, -half)) + lower.map { it.endPoint }.dropLast(1)
        return lower.zip(ends).asReversed().map { (piece, from) ->
            when (piece) {
                is Stroke.Curve -> Stroke.Curve(piece.curve.mirroredIn(0.0).reversed())
                // Seen in a mirror an arc turns the other way, and run back it turns counterclockwise again.
                is Stroke.Arc -> Stroke.Arc(mirrored(from, 0.0), mirrored(piece.centre, 0.0))
                is Stroke.Line -> Stroke.Line(mirrored(from, 0.0))
            }
        }
    }

    private fun internalTip(teeth: GearTeeth): Double = teeth.pitchRadius - teeth.module * (ADDENDUM + teeth.shift)

    private fun internalRoot(teeth: GearTeeth): Double = teeth.pitchRadius + teeth.module * (DEDENDUM - teeth.shift)

    /** A rack's profile, its teeth from 0 along x, [beyond] more teeth before and after them. */
    private fun rack(teeth: GearTeeth, form: GearForm.Rack, tolerance: Tolerance, beyond: Int = 0): Profile {
        val m = teeth.module
        val a = teeth.pressureAngle
        val p = teeth.pitch
        val addendum = ADDENDUM * m
        val dedendum = DEDENDUM * m
        val half = p / 4 - teeth.backlash / 2
        val tipHalf = half - addendum * tan(a)
        if (tipHalf <= tolerance.linear) {
            invalid(Message.say("at a pressure angle of {} the rack's teeth come to a point", angle(a)), "use a smaller pressure angle")
        }
        val cutter = cutter(teeth, tolerance)
        val round = cutter.round
        val lift = -dedendum + round
        val out = Vec2(cos(a), sin(a))
        val tooth = { k: Int ->
            val middle = (k + 0.5) * p
            val left = Vec2(middle - half + lift * tan(a) - round / cos(a), lift)
            val right = Vec2(middle + half - lift * tan(a) + round / cos(a), lift)
            listOf(
                Stroke.Line(Vec2(left.x, -dedendum)),
                Stroke.Arc(left + Vec2(out.x, -out.y) * round, left),
                Stroke.Line(Vec2(middle - tipHalf, addendum)),
                Stroke.Line(Vec2(middle + tipHalf, addendum)),
                Stroke.Line(right - out * round),
                Stroke.Arc(Vec2(right.x, -dedendum), right),
            )
        }
        val start = Vec2(-beyond * p, -dedendum)
        val end = (teeth.teeth + beyond) * p
        val teethPieces = (-beyond until teeth.teeth + beyond).flatMap(tooth).filterNot { it is Stroke.Line && it.end == start }
        val outline = teethPieces + listOf(
            Stroke.Line(Vec2(end, -dedendum)),
            Stroke.Line(Vec2(end, -dedendum - form.back)),
            Stroke.Line(Vec2(start.x, -dedendum - form.back)),
            Stroke.Line(start),
        )
        return Profile(closed(start, outline.dropShort(start, tolerance)))
    }

    /** A loop from [start] along [pieces], its last piece ending back at [start] exactly. */
    private fun closed(start: Vec2, pieces: List<Stroke>): ProfileLoop.Path {
        val ends = pieces.dropLast(1).map { it.endPoint } + start
        return ProfileLoop.Path(start, pieces.zip(ends) { piece, end -> piece.endingAt(end).segment })
    }

    /** [this] without lines and arcs too short to bound a face, each from where the one before ends. */
    private fun List<Stroke>.dropShort(start: Vec2, tolerance: Tolerance): List<Stroke> =
        fold(start to emptyList<Stroke>()) { (from, kept), piece ->
            if (piece !is Stroke.Curve &&
                from.distanceTo(piece.endPoint) <= tolerance.linear
            ) {
                from to kept
            } else {
                piece.endPoint to kept + piece
            }
        }.second

    private fun invalid(message: String, remedy: String): Nothing = fail(FailureKind.INVALID_INPUT, message, remedy = remedy)

    private fun invalid(said: Message, remedy: String): Nothing = invalid(said, Message.of(remedy))

    private fun invalid(said: Message, fix: Message): Nothing = fail(FailureKind.INVALID_INPUT, said, fix = fix)

    private fun length(millimetres: Double) = Message.Size.Length(millimetres)

    private fun angle(radians: Double) = Message.Size.Angle(radians)

    private const val UNDERCUT_SAMPLES = 64
    private const val HALVINGS = 60
}

/** A rack's tip round of [round] radius, its centre [across] from the tooth's middle and [depth] in from its reference line. */
private class Cutter(val round: Double, val across: Double, val depth: Double)

/**
 * The round from an internal gear's flank into its root circle of radius [outer]: a circle within the space, touching
 * the root circle and the involute of the base circle of radius [rb] that leaves it at angle [start], the space's lower
 * flank. Where the involute has unwound [t] radians its point is the base circle's point at [t] plus [t] times [rb]
 * along the tangent there, its normal along that tangent, so a round of radius ρ touching it has its centre that
 * tangent's length less ρ from the base circle's point: [rb]² + ([rb] [t] − ρ)² from the centre, squared.
 */
private class InternalRoot(private val rb: Double, private val start: Double, private val outer: Double) {
    /** How far the involute has unwound where a round of [round] radius touches it and the root circle. */
    fun tangent(round: Double): Double = (round + sqrt((outer - round).let { it * it } - rb * rb)) / rb

    /** The centre of the round of [round] radius. */
    fun centre(round: Double): Vec2 {
        val t = tangent(round)
        return (Vec2(cos(t), sin(t)) * rb + Vec2(sin(t), -cos(t)) * (rb * t - round)).turned(start)
    }

    /** Whether a round of [round] radius touches the flank above [from] and the root circle below the space's middle. */
    fun fits(round: Double, from: Double): Boolean = outer - round > rb &&
        rb * sqrt(1 + tangent(round).let { it * it }) >= from &&
        centre(round).y < 0.0

    /** The widest round that [fits], where the usual one does not. */
    fun widest(from: Double): Double = (0 until ROUND_HALVINGS).fold(0.0 to outer - rb) { (fitting, not), _ ->
        val middle = (fitting + not) / 2
        if (fits(middle, from)) middle to not else fitting to middle
    }.first

    private companion object {
        const val ROUND_HALVINGS = 60
    }
}

/** One piece of a profile as it is built, before it is joined to the next; an arc is always round the origin, counterclockwise. */
private sealed interface Stroke {
    val endPoint: Vec2

    val segment: Segment

    fun turned(angle: Double): Stroke

    fun mirroredIn(angle: Double): Stroke

    fun endingAt(end: Vec2): Stroke

    data class Line(val end: Vec2) : Stroke {
        override val endPoint: Vec2 get() = end
        override val segment: Segment get() = Segment.LineTo(end)

        override fun turned(angle: Double) = Line(end.turned(angle))

        override fun mirroredIn(angle: Double) = Line(mirrored(end, angle))

        override fun endingAt(end: Vec2) = Line(end)
    }

    /** An arc to [end] round [centre], counterclockwise. */
    data class Arc(val end: Vec2, val centre: Vec2 = Vec2(0.0, 0.0)) : Stroke {
        override val endPoint: Vec2 get() = end
        override val segment: Segment get() = Segment.ArcTo(end, centre, counterclockwise = true)

        override fun turned(angle: Double) = Arc(end.turned(angle), centre.turned(angle))

        override fun mirroredIn(angle: Double) = Arc(mirrored(end, angle), mirrored(centre, angle))

        override fun endingAt(end: Vec2) = Arc(end, centre)
    }

    data class Curve(val curve: BSplineCurve) : Stroke {
        override val endPoint: Vec2 get() = curve.points.last().flat
        override val segment: Segment get() = Segment.CurveTo(endPoint, curve)

        override fun turned(angle: Double) = Curve(curve.mapped { it.turned(angle) })

        // Seen in a mirror and run back, so a flank up becomes the flank down on the other side.
        override fun mirroredIn(angle: Double) = Curve(curve.mirroredIn(angle).reversed())

        override fun endingAt(end: Vec2) = Curve(curve.withEnd(end))
    }
}

/** [at], with its derivative [slope], from [from] to [to] as a cubic B-spline within [Gears.FLANK_ACCURACY] of it. */
private fun fitted(from: Double, to: Double, at: (Double) -> Vec2, slope: (Double) -> Vec2): BSplineCurve = hermiteThrough({
    at(it).let { p -> Vec3(p.x, p.y, 0.0) }
}, { slope(it).let { d -> Vec3(d.x, d.y, 0.0) } }, from, to, Gears.FLANK_ACCURACY)

private val Vec3.flat: Vec2 get() = Vec2(x, y)

private fun BSplineCurve.mapped(map: (Vec2) -> Vec2) = copy(points = points.map { map(it.flat).let { p -> Vec3(p.x, p.y, 0.0) } })

private fun BSplineCurve.mirroredIn(angle: Double) = mapped { mirrored(it, angle) }

private fun BSplineCurve.withStart(start: Vec2) = copy(points = listOf(Vec3(start.x, start.y, 0.0)) + points.drop(1))

private fun BSplineCurve.withEnd(end: Vec2) = copy(points = points.dropLast(1) + Vec3(end.x, end.y, 0.0))

private fun Vec2.turned(angle: Double) = Vec2(x * cos(angle) - y * sin(angle), x * sin(angle) + y * cos(angle))

/** [p] seen in the line through the origin at [angle]. */
private fun mirrored(p: Vec2, angle: Double) =
    Vec2(p.x * cos(2 * angle) + p.y * sin(2 * angle), p.x * sin(2 * angle) - p.y * cos(2 * angle))

private fun polar(p: Vec2) = atan2(p.y, p.x)

private fun polarPoint(radius: Double, angle: Double) = Vec2(radius * cos(angle), radius * sin(angle))

/** The involute function: how far round an involute has turned where its pressure angle is [a]. */
internal fun involute(a: Double) = tan(a) - a

/** The involute function where the involute is [ratio] times its base circle's radius from the centre. */
internal fun involuteOf(ratio: Double) = involute(acos((1 / ratio).coerceAtMost(1.0)))

/**
 * The point of the involute of the circle of radius [rb] that leaves it at [start] and unwinds counterclockwise, at
 * [roll], half the square of the angle unwound: so its parameter runs as its length does, from the circle on.
 */
internal fun involutePoint(rb: Double, start: Double, roll: Double): Vec2 {
    val t = sqrt(2 * roll)
    return Vec2(cos(t) + t * sin(t), sin(t) - t * cos(t)).turned(start) * rb
}

/** The involute's derivative by [roll]: along it, as long as its base circle's radius. */
internal fun involuteSlope(rb: Double, start: Double, roll: Double): Vec2 {
    val t = sqrt(2 * roll)
    return Vec2(cos(t), sin(t)).turned(start) * rb
}

/**
 * The root round a rack's tip generates on a gear of pitch radius [r] as it rolls, the rack's reference line [shift] out
 * from the pitch circle: at each turn of the gear, the point of the tip's round where its normal passes through the
 * pitch point, seen in the gear. The space generated is centred on the x axis; this is its side toward the tooth above.
 */
private class Generated(private val r: Double, private val shift: Double, cutter: Cutter) {
    private val across = cutter.across
    private val depth = cutter.depth
    private val round = cutter.round

    /** The point at turn [phi], in the gear. */
    fun point(phi: Double): Vec2 {
        val (rack, _) = onRack(phi)
        return gear(phi, rack, Vec2(0.0, 0.0)).first
    }

    /** The derivative of [point] by [phi]. */
    fun slope(phi: Double): Vec2 {
        val (rack, rackSlope) = onRack(phi)
        return gear(phi, rack, rackSlope).second
    }

    /** The point on the rack, along it and in from its reference line, and its derivative by [phi]. */
    private fun onRack(phi: Double): Pair<Vec2, Vec2> {
        val toward = Vec2(across + r * phi, depth - shift)
        val length = toward.length
        val unit = toward * (1 / length)
        val unitSlope = (Vec2(r, 0.0) - unit * (unit dot Vec2(r, 0.0))) * (1 / length)
        return (Vec2(across, depth) + unit * round) to unitSlope * round
    }

    /** The rack's point [rack] and its derivative [rackSlope] by [phi], seen in the gear turned [phi]. */
    private fun gear(phi: Double, rack: Vec2, rackSlope: Vec2): Pair<Vec2, Vec2> {
        val fixed = Vec2(r + shift - rack.y, rack.x + r * phi)
        val fixedSlope = Vec2(-rackSlope.y, rackSlope.x + r)
        return fixed.turned(-phi) to (fixedSlope + Vec2(fixed.y, -fixed.x)).turned(-phi)
    }
}
