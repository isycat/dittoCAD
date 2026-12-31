package dittocad.kernel.check

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.ChordSide
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Closing
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Framed
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Passing
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Recent
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Run
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.TubeSeam
import dittocad.kernel.geometry.closedSideSweep
import dittocad.kernel.geometry.closings
import dittocad.kernel.geometry.crossRounding
import dittocad.kernel.geometry.framed
import dittocad.kernel.geometry.knotsHeld
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.perThread
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.EdgeSum
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Kept
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Summing
import dittocad.kernel.topology.box
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.ulp

/** Volume, surface area and centroid of a solid, integrated over its exact faces. */
data class MassProperties(val volume: Double, val area: Double, val centroid: Vec3) {
    companion object {
        /**
         * Each face integrates over its parameter region by Green's theorem as `-∮ H du`, with `H` the integral of the
         * integrand along v. Planes and cylinders use a closed form for `H`. Two Gauss points integrate `H` on a
         * regular cone and its counterpart along a straight edge in a plane, both polynomials of degree at most three.
         */
        fun of(body: Body): MassProperties {
            val total = body.faces.fold(Integrals.ZERO) { sum, face -> sum + face.measure }
            // Each shell's volume about its own middle: the field (p − c) / 3, summed as p / 3 less c · ∫ n dA / 3 at
            // the same points. About the origin each face's volume is its distance from the origin times its area,
            // and a shell's faces cancel to what it holds: a filter's pleats cut 3 µm thin against its housing, 130 mm
            // off, are 97 slivers of 5·10⁻⁷ mm³ whose faces each summed to near a cubic millimetre, and their areas,
            // good to a part in a thousand on faces so thin, left the cut's volume twenty times its own either way.
            val volume = body.shells.sumOf { shell ->
                val middle = shellMiddle(shell)
                shell.fold(0.0) { sum, face -> face.measure.let { sum + it.volume - (middle dot it.facing) / SPACE_DIMENSIONS } }
            }
            val centroid = if (total.volume == 0.0) Vec3.ZERO else total.moment / total.volume
            return MassProperties(-volume, -total.area, centroid)
        }

        /**
         * How much more [from] holds than [left], what a cut took from it: only the faces one has and the other has
         * not are measured, about the middle of [near], the box the change lies in. A closed shell's faces sum to what
         * it holds about any point, so the faces both keep cancel and are never measured: a first cut on a part just
         * opened measures the faces it changed, not every face of the part. Nor is the small difference of two large
         * volumes taken, each good only to a part of its own size.
         */
        fun taken(from: Body, left: Body, near: Aabb): Double = difference(left.facesSince(from), from.facesSince(left), near)

        internal fun difference(added: List<Face>, removed: List<Face>, near: Aabb): Double {
            val middle = (near.min + near.max) / 2.0
            fun about(face: Face) = face.measure.let { it.volume - (middle dot it.facing) / SPACE_DIMENSIONS }
            return added.sumOf(::about) - removed.sumOf(::about)
        }
    }
}

/**
 * The area [this] face's loops bound on its surface, by the integral its solid's area is the sum of. A face whose
 * boundary runs the wrong way round it, or once round a surface that closes on itself with no second ring to bound a
 * band with, comes out less than nothing.
 */
internal fun Face.boundedArea(): Double = if (tiled) {
    tiles.sumOf { it.boundedArea() }
} else {
    boundaryIntegral(areaAlone = true).let { round ->
        // Round a surface that closes to no point a ring with no second ring bounds no band: u runs on a whole turn.
        if (surface.isEndless && abs(round.sweep) > PI) Double.NEGATIVE_INFINITY else -round.area
    }
}

/** Whether u goes round this surface and it closes to no point: a cylinder, and a torus wider than its tube. */
private val Surface.isEndless: Boolean get() = this is Cylinder || (this is Torus && closings().isEmpty())

/**
 * Whether [this] face's loops bound more than [least] of its surface, where a rough sum tells it beyond doubt: the
 * integral [boundedArea] takes, each piece its rule does not sum exactly taken by the two- and the four-point rule
 * alone, and the finer sum less [ROUGH_MARGIN] times how far the two differ, piece by piece, still above [least].
 * Two rules differ by far more than the finer of them is out, and the full sum is within a millionth of a millionth of
 * the face's size of the true one, so it comes out above [least] as well. False where the rough sum leaves it open,
 * or the face is summed another way: its area is then worked out in full. Checking a file's solids asks only whether
 * each face bounds any area at all, and the full sum, to the last bit, was a fifth of reading MiniSB's solids.
 */
internal fun Face.boundsClearlyMoreThan(least: Double): Boolean {
    if (tiled || surface.splineBase != null || roundsATube()) return false
    val base = baseLevel()
    val rough = Rough()
    val disks = diskTotals()
    val remaining = if (disks == null) loops else loops.subList(0, 1)
    for (loop in remaining) {
        val kept = if (keepsItsArea()) loop.coedges.first().edge.areaWithin(surface, forward, loop.coedges, null) else null
        if (kept != null) {
            rough.exactly(kept)
        } else {
            loop.coedges.forEach { roughly(it, base, rough) }
        }
        rough.exactly(closedSides(loop, base))
    }
    if (disks != null) rough.exactly(disks)
    // There a ring that runs more than half a turn bounds no band ([boundedArea]): the full sum tells which.
    if (surface.isEndless && abs(rough.sweep) + ROUGH_MARGIN * rough.sweepSpread >= PI) return false
    // A box no smaller than the face's, its traced edges not searched along for their extremes ([box]).
    val size = box.size.let { it dot it }
    return -rough.area - ROUGH_MARGIN * rough.spread - size * ROUNDED > least
}

/** Whether this face lies on a torus and goes round its tube, so is summed across u ([torusAcrossU]). */
private fun Face.roundsATube(): Boolean = surface is Torus && roundTube() != null

/**
 * What [coedge] adds to the area of this face, as [keptIntegral] gives it where it was kept, and otherwise summed
 * roughly into [rough]: the same integrand along the same pieces, the pieces it has no exact rule for by two rules.
 * What is summed roughly is kept with the edge and on the thread too, as a sum in full is, and given again.
 */
private fun Face.roughly(coedge: Coedge, base: Double, rough: Rough) {
    val plane = surface as? Plane
    val line = coedge.edge.curve as? Line
    if (plane != null && line != null) {
        roughlyPlaneLine(plane, line, coedge, base, rough)
        return
    }
    val (from, to) = coedge.startParameter to coedge.endParameter
    val asked = Summed(surface, forward, true, base, coedge.edge.curve, from, to, coedge.startVertex.position, coedge.endVertex.position)
    val summing = Summing(surface, forward, coedge.forward, alone = true, rough = true)
    val lately = roughLately.get()
    kept(coedge, base, asked, summing, lately)?.let { (sum, spread) -> return rough.add(sum, spread) }
    val own = Rough()
    bridgedBy(coedge, pieces(coedge), pointSums(coedge.edge.curve, areaAlone = true, crossing = null, base = base)) { curve, a, b, at ->
        val exact = exactRule(curve, areaAlone = true)
        when {
            exact != null -> gauss(a, b, exact, passing(curve, at)).also(own::exactly)
            curve is IntersectionCurve && inRuns(curve) -> curve.runs(a, b).forEach { run ->
                spans(run, curve).zipWithNext().forEach { (low, high) -> own.piece(low, high, Integrand { at(run.at(it)) }) }
            }
            else -> own.piece(a, b, passing(curve, at))
        }
        Integrals.ZERO
    }
    coedge.edge.keep(summing, EdgeSum(base, own.sum, null, own.spreads))
    lately[asked] = own.sum to own.spreads
    rough.add(own.sum, own.spreads)
}

/**
 * What [coedge] adds to the area of this face from [base], with how far two rules spread on it, where it was kept: in
 * full with the edge or on the thread, which spread on it not at all, or roughly, as [summing] keeps it, the same.
 */
private fun Face.kept(
    coedge: Coedge,
    base: Double,
    asked: Summed,
    summing: Summing,
    lately: Recent<Summed, Pair<Integrals, Integrals>>,
): Pair<Integrals, Integrals>? {
    val full = coedge.edge.summed(Summing(surface, forward, coedge.forward, true))?.let { from(it, base) } ?: summedLately.get()[asked]
    if (full != null) return full to Integrals.ZERO
    coedge.edge.summed(summing)?.takeIf { it.base == base }?.let { return it.sum to it.spread }
    return lately[asked]?.also { (sum, spread) -> coedge.edge.keep(summing, EdgeSum(base, sum, null, spread)) }
}

/** What coedges summed to roughly on each thread lately, with how far two rules spread on it ([summedLately]). */
private val roughLately = sumsLately<Pair<Integrals, Integrals>>()

/** A rough sum of a face's area ([boundsClearlyMoreThan]): the area and u's sweep, and how far two rules spread on each. */
private class Rough {
    var area = 0.0
        private set
    var spread = 0.0
        private set
    var sweep = 0.0
        private set
    var sweepSpread = 0.0
        private set

    /** The area and the sweep summed. */
    val sum: Integrals get() = Integrals(0.0, area, Vec3.ZERO, sweep = sweep)

    /** How far two rules spread on the area and on the sweep. */
    val spreads: Integrals get() = Integrals(0.0, spread, Vec3.ZERO, sweep = sweepSpread)

    /** Adds what was summed exactly, or kept from a full sum. */
    fun exactly(sum: Integrals) = add(sum, Integrals.ZERO)

    /** Adds an exact [area] and [sweep] contribution without allocating an [Integrals]. */
    fun addExact(area: Double, sweep: Double) {
        this.area += area
        this.sweep += sweep
    }

    /** Adds [sum], over which two rules [spread] as far as it says. */
    fun add(sum: Integrals, spread: Integrals) {
        area += sum.area
        this.spread += spread.area
        sweep += sum.sweep
        sweepSpread += spread.sweep
    }

    /** Adds the piece of [f] from [a] to [b] by the four-point rule, and how far the two-point rule differs from it. */
    fun piece(a: Double, b: Double, f: Integrand) {
        val coarse = gauss(a, b, TWO_POINT, f)
        val fine = gauss(a, b, FOUR_POINT, f)
        add(fine, Integrals(0.0, abs(fine.area - coarse.area), Vec3.ZERO, sweep = abs(fine.sweep - coarse.sweep)))
    }
}

private fun Face.roughlyPlaneLine(plane: Plane, line: Line, coedge: Coedge, base: Double, rough: Rough) {
    val p0 = line.point(coedge.startParameter)
    val p1 = line.point(coedge.endParameter)
    val sign = if (forward) 1.0 else -1.0
    val ox = plane.frame.origin.x
    val oy = plane.frame.origin.y
    val oz = plane.frame.origin.z
    val xx = plane.frame.x.x
    val xy = plane.frame.x.y
    val xz = plane.frame.x.z
    val yx = plane.frame.y.x
    val yy = plane.frame.y.y
    val yz = plane.frame.y.z
    fun segment(a: Vec3, b: Vec3) {
        val du = (b.x - a.x) * xx + (b.y - a.y) * xy + (b.z - a.z) * xz
        if (du != 0.0) {
            val midV = ((a.x + b.x) / 2 - ox) * yx + ((a.y + b.y) / 2 - oy) * yy + ((a.z + b.z) / 2 - oz) * yz - base
            rough.addExact(sign * midV * du, du)
        }
    }
    if (coedge.edge.endGap > BRIDGED) segment(coedge.startVertex.position, p0)
    segment(p0, p1)
    if (coedge.edge.endGap > BRIDGED) segment(p1, coedge.endVertex.position)
}

/** How many times over two rules' spread a rough sum must clear what it is asked against ([boundsClearlyMoreThan]). */
private const val ROUGH_MARGIN = 4.0

/** A share of a face's size squared past which rounding leaves no doubt of where its area lies. */
private const val ROUNDED = 1e-9

/** The area of [this] face: what its loops bound on its surface. */
fun Face.area(): Double = boundedArea()

/**
 * The area and the first moment of area `∫ p dA` of [this] face, by the integral its solid's are the sum of: their
 * quotient is the face's centroid, and over several faces the sums' quotient is theirs.
 */
fun Face.areaMoments(): Pair<Double, Vec3> = measure.let { -it.area to -it.surfaceMoment }

/**
 * What [face] adds to its solid's volume, area and moments: its integral over its own parameter region, carried out to
 * its edges. A face's region is bounded by its edges as they lie on its surface; a file fits an edge a little off the
 * faces it joins, each face's region then stops short of the edge, or past it, by as much, and the faces close only as
 * nearly. What they leave open counted against the volume as far as the solid lay from the origin (an RC buggy's ball
 * joint measured 2021.40 mm³ at its own origin and 2011.89 in place). Each face is carried out to its edges themselves
 * by the ruled strip between the two ([stripAt]), so its solid's faces close as its edges do, wherever it stands.
 */
internal fun measureOf(face: Face): Integrals = if (face.tiled) {
    face.tiles.fold(Integrals.ZERO) { sum, tile -> sum + measureOf(tile) }
} else {
    face.boundaryIntegral(areaAlone = false).also { facesMeasured++ }
}

// How near its face's surface an edge lies on it, along all of it, for its strip to be nothing.
internal const val ON_SURFACE = 1e-9

/** How many faces' volume integrals have been worked out, over the process's life: counted, never timed. */
@kotlin.concurrent.Volatile
var facesMeasured = 0L
    private set

/**
 * The integrals one point, piece or face contributes: volume, area, the first moment `∫ p dV` and `∫ p dA`. With the
 * area alone, by a surface's own formula, [sweep] is how far u runs, `∮ du`: what a shift of the level `H` is
 * integrated from adds along a piece is that shift's own area to each unit of u, times the sweep. [facing] is `∫ n dA`
 * as the volume's field `p / 3` sums it, at the same points by the same rules: the volume about a point c is
 * [volume] less c · [facing] / 3 ([MassProperties.of]).
 */
internal data class Integrals(
    val volume: Double,
    val area: Double,
    val moment: Vec3,
    val surfaceMoment: Vec3 = Vec3.ZERO,
    val sweep: Double = 0.0,
    val facing: Vec3 = Vec3.ZERO,
) {
    operator fun plus(other: Integrals) = Integrals(
        volume + other.volume,
        area + other.area,
        moment + other.moment,
        surfaceMoment + other.surfaceMoment,
        sweep + other.sweep,
        facing + other.facing,
    )

    operator fun minus(other: Integrals) = Integrals(
        volume - other.volume,
        area - other.area,
        moment - other.moment,
        surfaceMoment - other.surfaceMoment,
        sweep - other.sweep,
        facing - other.facing,
    )

    operator fun times(factor: Double) =
        Integrals(volume * factor, area * factor, moment * factor, surfaceMoment * factor, sweep * factor, facing * factor)

    /** Each integral's size, whichever way it counts. */
    val sizes: Integrals get() = Integrals(abs(volume), abs(area), Vec3(abs(moment.x), abs(moment.y), abs(moment.z)))

    /**
     * Whether a rule's sum agrees with [other], a finer rule's over the same points, within [floor] and the [share] of
     * the [sizes] of what was summed. The moment is a vector, as near as its whole size allows each way: a component that
     * is nought but for rounding, as across a face parallel to an axis, rounds as the others do, and held to its own size
     * the rules never agreed on it and every piece was halved as far as it goes (a filter housing's pleat measured for
     * minutes).
     */
    fun agrees(other: Integrals, sizes: Integrals, floor: Integrals, share: Double): Boolean {
        val whole = sizes.moment.x + sizes.moment.y + sizes.moment.z
        return within(other, floor + Integrals(sizes.volume, sizes.area, Vec3(whole, whole, whole)) * share)
    }

    /** Whether each integral differs from [other]'s by no more than [by] allows it. */
    fun within(other: Integrals, by: Integrals): Boolean = (this - other).sizes.let {
        it.volume <= by.volume && it.area <= by.area && it.moment.x <= by.moment.x && it.moment.y <= by.moment.y &&
            it.moment.z <= by.moment.z
    }

    companion object {
        val ZERO = Integrals(0.0, 0.0, Vec3.ZERO)
    }
}

/** The integrands at the parameters [at] gives ([FaceIntegrand]). */
private fun Face.integrand(at: ParametersAt): Integrand = FaceIntegrand(this).set(at.runsU, at.held)

/**
 * The divergence theorem with the fields `p / 3` for volume and `x² / 2`, `y² / 2`, `z² / 2` for the moment, at the
 * parameters along u or v on [face]'s surface. Worked out number by number into the point a rule sums ([AtPoint]): a
 * face is summed at thousands of points, and the vectors and integrals each made were a fifth of a collision search's garbage.
 */
private class FaceIntegrand(private val face: Face) : Integrand {
    private val frame = DoubleArray(Framed.SIZE)
    private var runsU = false
    private var held = 0.0

    fun set(alongU: Boolean, at: Double): FaceIntegrand {
        runsU = alongU
        held = at
        return this
    }

    override fun invoke(t: Double): Integrals = AtPoint().also { into(t, it) }.integrals

    override fun into(t: Double, point: AtPoint) {
        val u = if (runsU) t else held
        val v = if (runsU) held else t
        face.surface.framed(u, v, frame)
        val px = frame[Framed.POINT]
        val py = frame[Framed.POINT + 1]
        val pz = frame[Framed.POINT + 2]
        val ux = frame[Framed.ALONG_U]
        val uy = frame[Framed.ALONG_U + 1]
        val uz = frame[Framed.ALONG_U + 2]
        val vx = frame[Framed.ALONG_V]
        val vy = frame[Framed.ALONG_V + 1]
        val vz = frame[Framed.ALONG_V + 2]
        val ex = uy * vz - uz * vy
        val ey = uz * vx - ux * vz
        val ez = ux * vy - uy * vx
        val length = sqrt(ex * ex + ey * ey + ez * ez)
        val area = if (face.forward) length else -length
        point.volume = (px * ex + py * ey + pz * ez) / SPACE_DIMENSIONS
        point.area = area
        point.mx = px * px * ex / 2.0
        point.my = py * py * ey / 2.0
        point.mz = pz * pz * ez / 2.0
        point.sx = px * area
        point.sy = py * area
        point.sz = pz * area
        point.sweep = 0.0
        point.nx = ex
        point.ny = ey
        point.nz = ez
    }
}

/**
 * `∮ H(u, v) du` around every loop, with `H(u, v) = ∫ g(u, s) ds` from a fixed `s` to `v`, in the loops' stored
 * direction. The fixed `s` is where the surface closes to its one such point, if it has one, and 0 otherwise: a face
 * with a corner there has no edge along that side of its parameters, and H is nothing along it. A sphere closes to two
 * points: the side at a pole a loop passes through is integrated with the loop's edges ([closedSides]). With
 * [areaAlone] the volume and the moment are left out, and `H` is the surface's own formula where it has one. A face on
 * a B-spline patch is integrated the way its [crossing] says.
 */
private fun Face.boundaryIntegral(areaAlone: Boolean): Integrals {
    (surface as? Torus)?.let { roundTube() }?.let { from ->
        return loops.flatMap { it.coedges }.fold(Integrals.ZERO) { sum, coedge -> sum + torusAcrossU(from, coedge, areaAlone) }
    }
    val crossing = surface.splineBase?.let(::crossing)
    val base = crossing?.base ?: baseLevel()
    val disks = diskTotals() ?: return loopSum(loops, areaAlone, crossing, base)
    val outline = loopSum(loops.subList(0, 1), areaAlone, crossing, base)
    val total = outline + disks
    // Each summation order rounds once per addition. Use the original order when cancellation leaves a thin face.
    val rounding = (abs(outline.area) + disks.area) * loops.size * (2 * 1.0.ulp)
    return if (rounding < ROUNDED * abs(total.area)) total else loopSum(loops, areaAlone, crossing, base)
}

private fun Face.loopSum(rings: List<Loop>, areaAlone: Boolean, crossing: Crossing?, base: Double): Integrals =
    rings.fold(crossing?.takeIf { it.acrossU }?.let(::roundTurns) ?: Integrals.ZERO) { sum, loop ->
        val round = { loop.coedges.fold(Integrals.ZERO) { inLoop, coedge -> inLoop + keptIntegral(coedge, areaAlone, crossing, base) } }
        val own = if (areaAlone && keepsItsArea()) {
            checkNotNull(loop.coedges.first().edge.areaWithin(surface, forward, loop.coedges, round))
        } else {
            round()
        }
        sum + own + closedSides(loop, base)
    }

/**
 * Whether what a loop adds to this face's area is the same wherever `H` is integrated from: on a plane. `H` from
 * another level differs by a constant to each unit of u, and round a closed loop of a plane u comes back to where it
 * began, so the constant adds nothing. What such a loop adds is then its own, whatever the face's other loops are: it
 * is kept with the loop's edges ([dittocad.kernel.topology.Edge.areaWithin]), and a face cut only in its outline has
 * its holes' shares from the face it was cut from. On a cylinder the same holds of a loop that closes without a turn
 * round it, but to know that of a loop its edges are drawn, which costs more than it saves a face measured once.
 */
private fun Face.keepsItsArea(): Boolean = surface is Plane

/**
 * The area of the surface between the levels [base] and [uv]'s own, to each unit of u at [uv], less than nothing below
 * [base]: what the rules across a surface sum to, where a formula gives it. Null for a surface with none, and for a
 * torus narrower than its tube, which passes through itself.
 */
private fun Surface.areaAcross(base: Double, uv: Vec2): Double? = when (this) {
    is Plane -> uv.y - base
    is Cylinder -> radius * (uv.y - base)
    is Cone -> sqrt(1.0 + slope * slope) * (widthsTo(uv.y) - widthsTo(base))
    is Sphere -> radius * radius * (sin(uv.y) - sin(base))
    is Torus -> (minor * (major * (uv.y - base) + minor * (sin(uv.y) - sin(base)))).takeIf { major >= minor }
    else -> null
}

/** A cone's widths about its axis summed along it up to [level], counted as widths on either side of its apex. */
private fun Cone.widthsTo(level: Double): Double = (radius + slope * level).let { width ->
    if (slope == 0.0) abs(width) * level else width * abs(width) / (2.0 * slope)
}

/** Whether [point] lies within the face's tight bounds, asked only where it lies within its [box], which holds them. */
private fun Face.boxed(point: Vec3): Boolean =
    box.contains(point, Tolerance.DEFAULT.linear) && bounds.contains(point, Tolerance.DEFAULT.linear)

/**
 * The v from which `H` is integrated. On a surface that runs straight along v or round a circle, where the face reaches
 * no point the surface closes to, the level lies within the rim's range. `H` is then no larger than the face, however
 * far from it the surface is framed or its apex lies. Integrated from a cone's apex half a kilometre away, a small
 * face's area was the difference of two sums each thousands of times larger, and lost a hundredth of itself; and
 * integrated from the outside of a torus, a face at its inside one of whose edges stopped a fiftieth of a millimetre
 * short of its corner lost that gap's width of the whole tube between, a twentieth of itself. Across any other surface
 * the rule is not the same from every level, and a solid and its mirror image are to measure alike.
 */
private fun Face.baseLevel(): Double {
    val closings = surface.closings()
    // A face that holds a point the surface closes to, as a dome holds its pole, with no edge there, is integrated from
    // it: its box holds the other pole too where it is near all of its sphere.
    closings.singleOrNull { holds(it) }?.let { return it.level }
    val own = if (surface.linearInV || surface is Sphere || surface is Torus) rimLevel(closings) else null
    // A sphere closes at both poles; a face whose loop runs round it once, as a dome's rim, reaches the one it holds.
    return own ?: (closings.singleOrNull { boxed(it.point) } ?: closings.singleOrNull())?.level ?: 0.0
}

private fun Face.rimLevel(closings: List<Closing>): Double? {
    val first = loops.firstOrNull()?.coedges?.firstOrNull()?.edge ?: edges.firstOrNull() ?: return null
    if (closings.any { boxed(it.point) }) return null
    val rim = if (closings.isNotEmpty() && surface.periodU != null) sampled() else emptyList()
    return when {
        turnsRound(rim) != 0 -> null
        // A cone spanning its reference circle keeps that level after a local trim, so its unchanged edges keep their sums.
        surface is Cone && spansZero(rim) -> 0.0
        else -> surface.parameters(first.startVertex.position).y
    }
}

/**
 * `∫ H du` along each side of the parameters where the surface closes to a point that [loop] passes through, other than
 * the side `H` is integrated from: from the u at which the loop comes to the point to the u at which it leaves. The
 * loop passes through at a vertex, between two of its edges, or along one edge. A point a step back the way it comes,
 * and one a step on the way it leaves, give those: at the point itself u is anything.
 */
private fun Face.closedSides(loop: Loop, base: Double): Integrals {
    val period = surface.periodU ?: return Integrals.ZERO
    val sides = surface.closings().filter { it.level != base }
    if (sides.isEmpty()) return Integrals.ZERO
    val atVertices = loop.coedges.indices.map { index ->
        val (arriving, leaving) = loop.coedges[index] to loop.coedges[(index + 1) % loop.coedges.size]
        Triple(arriving.endVertex.position, travel(arriving, arriving.endParameter), travel(leaving, leaving.startParameter))
    }
    val alongEdges = loop.coedges.flatMap { coedge ->
        sides.mapNotNull { side -> coedge.edge.passing(side.point, Tolerance.DEFAULT.linear) }
            .map { t -> travel(coedge, t).let { Triple(coedge.edge.curve.point(t), it, it) } }
    }
    return (atVertices + alongEdges).fold(Integrals.ZERO) { sum, (at, coming, leaving) ->
        val side = sides.firstOrNull { it.point.distanceTo(at) <= Tolerance.DEFAULT.linear } ?: return@fold sum
        val (before, after) = surface.parameters(at - coming) to surface.parameters(at + leaving)
        val sweep = closedSideSweep(before.x, after.x, (before.y > side.level) == forward, period)
        sum + acrossFrom(before.x, before.x + sweep, SIXTEEN_POINT) { u ->
            acrossFrom(base, side.level, EIGHT_POINT, integrand(ParametersAt.alongV(u)))
        }
    }
}

/** [breaks] of the coedge's curve, and where its edge passes through a point the surface closes to: u starts anew there. */
private fun Face.pieces(coedge: Coedge): List<Double> {
    val (from, to) = coedge.startParameter to coedge.endParameter
    val own = if (inRuns(coedge.edge.curve)) listOf(from, to) else breaks(coedge.edge.curve, from, to)
    val passed = surface.closings().mapNotNull { coedge.edge.passing(it.point, Tolerance.DEFAULT.linear) }
    if (passed.isEmpty()) return own
    // A break that all but meets a closing is the closing: a piece between the two, rounded apart, would cross the
    // point where u is anything, and take a turn of u for its length (a ball parted through its poles, framed a
    // rounding off square, measured a twelfth more on one half and less on the other).
    val near = abs(to - from) * MEETING
    val kept = own.filter { t -> t == from || t == to || passed.none { abs(it - t) <= near } }
    return (kept + passed).distinct().let { all -> if (from <= to) all.sorted() else all.sortedDescending() }
}

/** The way [coedge] travels at parameter [t] of its curve. */
private fun travel(coedge: Coedge, t: Double): Vec3 {
    MeasureWork.closureTangents++
    return coedge.edge.curve.derivative(t).let { if (coedge.forward) it else -it }
}

/**
 * [coedgeIntegral] kept with the edge, used again for the same surface, directions and quadrature precision.
 * A change of base requires a new integral unless the surface's formula gives the correction along the edge.
 */
private fun Face.keptIntegral(coedge: Coedge, areaAlone: Boolean, crossing: Crossing?, base: Double): Integrals {
    val acrossU = crossing?.acrossU == true
    // On a repeating patch the loop determines which turn of u each point lies on.
    if (acrossU && surface.periodU != null) return coedgeIntegral(coedge, areaAlone, crossing, base)
    val edge = coedge.edge
    // Adaptive edge rules use the trimmed face's bounds to decide when their sums agree.
    val adaptive = if (crossing != null && edge.curve.adaptiveOnPatch()) bounds else null
    // patchAcrossU sums the volume and moments even when only the area was requested.
    val summing = Summing(surface, forward, coedge.forward, areaAlone && !acrossU, acrossU = acrossU, adaptiveBounds = adaptive)
    edge.summed(summing)?.let { kept -> from(kept, base) }?.let {
        Kept.count()
        return it
    }
    return if (crossing != null) {
        keepPatchIntegral(coedge, areaAlone, crossing, base, summing)
    } else {
        keepCurveIntegral(coedge, areaAlone, base, summing)
    }
}

private fun Face.keepPatchIntegral(coedge: Coedge, areaAlone: Boolean, crossing: Crossing, base: Double, summing: Summing): Integrals {
    var strip = false
    val sum = coedgeIntegral(coedge, areaAlone, crossing, base) { strip = true }
    val kept = EdgeSum(base, sum, null)
    coedge.edge.keep(summing, kept)
    // Across v the two rules on a spline are identical until a point adds its strip to the edge.
    if (!summing.acrossU && !strip) {
        coedge.edge.keep(Summing(surface, forward, coedge.forward, !areaAlone, adaptiveBounds = summing.adaptiveBounds), kept)
    }
    return sum
}

private fun Face.keepCurveIntegral(coedge: Coedge, areaAlone: Boolean, base: Double, summing: Summing): Integrals {
    val edge = coedge.edge
    val (from, to) = coedge.startParameter to coedge.endParameter
    val asked = Summed(surface, forward, areaAlone, base, edge.curve, from, to, coedge.startVertex.position, coedge.endVertex.position)
    val sums = summedLately.get()
    val formula = areaAlone && surface.areaAcross(base, Vec2(0.0, base)) != null
    return (sums[asked]?.also { Kept.count() } ?: coedgeIntegral(coedge, areaAlone, null, base).also { sums[asked] = it })
        .also { edge.keep(summing, EdgeSum(base, it, it.sweep.takeIf { formula })) }
}

private fun Curve.adaptiveOnPatch(): Boolean = this is BSplineCurve || this is TubeSeam || this is IntersectionCurve

// A proof may remake an edge on the same patch with new vertices at the very same points.
private data class ProofEdge(val curve: Curve, val from: Double, val to: Double, val start: Vec3, val end: Vec3, val forward: Boolean)

private fun Coedge.proofEdge() = ProofEdge(edge.curve, edge.start, edge.end, edge.startVertex.position, edge.endVertex.position, forward)

/** The full area's edge sums also serve an exactly matching trim of this proof's patch. */
internal fun Face.preparePatchProof(other: Face): Double? {
    val patch = surface.splineBase ?: return null
    val same = surface == other.surface && forward == other.forward && surface.periodU == null
    if (!same || tiled || other.tiled) return null
    val area = other.boundedArea()
    val known = other.loops.flatMap { it.coedges }.associateBy { it.proofEdge() }
    val crossing = crossing(patch)
    loops.asSequence().flatMap { it.coedges }.forEach { use ->
        val old = known[use.proofEdge()] ?: return@forEach
        if (use.edge.isClosed != old.edge.isClosed) return@forEach
        if (use.edge !== old.edge || surface !== other.surface) {
            takePatchSum(use, old, other, crossing, alone = false)
            if (!crossing.acrossU) takePatchSum(use, old, other, crossing, alone = true)
        }
    }
    return area
}

private fun Face.takePatchSum(use: Coedge, old: Coedge, other: Face, crossing: Crossing, alone: Boolean) {
    val adaptive = if (use.edge.curve.adaptiveOnPatch()) bounds else null
    fun key(on: Surface) = Summing(on, forward, use.forward, alone, acrossU = crossing.acrossU, adaptiveBounds = adaptive)
    val held = old.edge.summed(key(other.surface)) ?: return
    if (held.base.toBits() != crossing.base.toBits()) return
    val current = key(surface)
    if (use.edge.summed(current)?.base != crossing.base) {
        use.edge.keep(current, held)
        MeasureWork.borrowed++
    }
}

/** What a coedge sums to on a face, by all it turns on: its surface and way, its curve's span and its ends' places. */
private data class Summed(
    val surface: Surface,
    val forward: Boolean,
    val areaAlone: Boolean,
    val base: Double,
    val curve: Curve,
    val from: Double,
    val to: Double,
    val start: Vec3,
    val end: Vec3,
)

/** What coedges summed to on each thread lately: the faces a cut makes anew are bounded mostly by the curves they were before. */
private val summedLately = sumsLately<Integrals>()

private const val SUMS_KEPT = 1024

/** Each thread's sums kept lately, the knots of the curves summed along counted. */
private fun <V : Any> sumsLately() = perThread { Recent<Summed, V>(SUMS_KEPT) { asked, _ -> knotsHeld(asked.curve) } }

/** What [kept] gives from [base]: itself from its own base, shifted where its sweep of u is known; null otherwise. */
private fun Face.from(kept: EdgeSum, base: Double): Integrals? = if (kept.base == base) {
    kept.sum
} else {
    kept.sweep?.let { sweep ->
        surface.areaAcross(base, Vec2(0.0, kept.base))?.let { shift ->
            kept.sum +
                Integrals(0.0, (if (forward) shift else -shift) * sweep, Vec3.ZERO)
        }
    }
}

private fun Face.coedgeIntegral(
    coedge: Coedge,
    areaAlone: Boolean,
    crossing: Crossing?,
    base: Double,
    strip: (() -> Unit)? = null,
): Integrals {
    if (crossing != null && crossing.acrossU) return patchAcrossU(crossing, coedge)
    val at = pointSums(coedge.edge.curve, areaAlone, crossing, base, strip)
    val branch = coedge.edge.curve as? TouchingBranch
    val pipe = surface as? Pipe
    val traced = pipe != null && !pipe.varies && pipe.spine is IntersectionCurve
    return if (branch != null && traced) {
        alongBranch(branch, coedge, areaAlone, at)
    } else {
        bridged(coedge, pieces(coedge), areaAlone, at)
    }
}

// Only the caps change the curve's definition. Between them the trace knots locate one smooth intersection.
private fun Face.alongBranch(branch: TouchingBranch, coedge: Coedge, areaAlone: Boolean, at: (Passing) -> Integrals): Integrals {
    val from = coedge.startParameter
    val to = coedge.endParameter
    val start = branch.start.length
    val length = branch.tail.trace.lengths.last()
    val end = start + length
    val joins = listOf(start, end).filter { it > minOf(from, to) && it < maxOf(from, to) }
    val pieces = listOf(from) + (if (from <= to) joins else joins.asReversed()) + to
    val check = Check(agreed(), rules = listOf(KRONROD_7, KRONROD_15))
    return bridgedBy(coedge, pieces, at) { curve, a, b, f ->
        if (curve === branch && minOf(a, b) >= start && maxOf(a, b) <= end) {
            val runs = branch.tail.runs((a - start).coerceIn(0.0, length), (b - start).coerceIn(0.0, length))
            runs.fold(Integrals.ZERO) { sum, run ->
                sum + settled(run.marks.first(), run.marks.last(), check) { f(run.at(it)) }
            }
        } else {
            along(curve, a, b, areaAlone, f)
        }
    }
}

/** What a coedge adds at each point it passes, the integrand [coedgeIntegral] sums along its curve. */
private fun Face.pointSums(
    curve: Curve,
    areaAlone: Boolean,
    crossing: Crossing?,
    base: Double,
    strip: (() -> Unit)? = null,
): (Passing) -> Integrals {
    val feet = Feet(surface, curve)
    val sums = PieceSums(this)
    return { passing: Passing ->
        val uv = feet.of(passing)
        val foot = surface.footRate(uv, passing.point, passing.rate)
        if (foot != null) strip?.invoke()
        val du = foot?.x ?: surface.uRate(uv, passing.rate)
        val area = if (areaAlone && du != 0.0) surface.areaAcross(base, uv) else null
        val held = when {
            // At the point a patch closes to, where `H` is summed from, u is anything and `H` nothing; along a side of a
            // patch drawn to a point its parameters have no rate.
            du == 0.0 || du.isNaN() || (uv.y == base && !du.isFinite()) -> Integrals.ZERO
            area != null -> Integrals(0.0, (if (forward) area else -area) * du, Vec3.ZERO, sweep = du)
            uv.y == base -> Integrals.ZERO
            else -> across(base, uv, crossing?.patch, sums, foot) * du
        }
        // The area alone has no strip to the edge: nothing is added, and no sum made of it.
        if (areaAlone) held else held + surface.stripAt(uv, passing, foot)
    }
}

/** How one smooth piece of a curve, from a parameter to another, is summed by an integrand at the points it passes. */
private typealias PieceSum = (curve: Curve, a: Double, b: Double, at: (Passing) -> Integrals) -> Integrals

/** [coedge] summed by [at] along its curve's [pieces], and across from its vertices to where its curve ends ([bridge]). */
private fun Face.bridged(coedge: Coedge, pieces: List<Double>, areaAlone: Boolean, at: (Passing) -> Integrals): Integrals =
    bridgedBy(coedge, pieces, at) { curve, a, b, f -> along(curve, a, b, areaAlone, f) }

/**
 * [coedge] summed by [at] along its curve's [pieces], each by [piece], and across from its vertices to where its curve
 * ends ([bridge]).
 */
private fun bridgedBy(coedge: Coedge, pieces: List<Double>, at: (Passing) -> Integrals, piece: PieceSum): Integrals {
    val curve = coedge.edge.curve
    val own = pieces.zipWithNext().fold(Integrals.ZERO) { sum, (a, b) -> sum + piece(curve, a, b, at) }
    if (coedge.edge.endGap <= BRIDGED) return own
    val (from, to) = coedge.startParameter to coedge.endParameter
    // A bridge is summed as at its curve's end: on a surface closed along u its curve's parameter says on which turn.
    val reaching = bridge(coedge.startVertex.position, curve.point(from), piece) { at(Passing(from, it.point, it.rate, own = false)) }
    return reaching + own + bridge(curve.point(to), coedge.endVertex.position, piece) { at(Passing(to, it.point, it.rate, own = false)) }
}

/**
 * What the straight way between [from] and [to] adds, where an edge's curve stops short of its vertex or runs past it:
 * a file, or a cut through a file's loose edges, leaves a vertex off its edges' curves, up to as far as they stray (a
 * face grazing a block's edge written 1.5 µm off its faces crosses it at a third of a degree, and the cut's vertex lay
 * 0.12 mm off each curve that met there). Summed only to the curves' ends, each face's boundary was open by that gap
 * and the solid's volume came out less than nothing. Every face that meets the edge sums the same way, the other face
 * the other way round, so the solid closes as its vertices do.
 */
private fun bridge(from: Vec3, to: Vec3, piece: PieceSum, at: (Passing) -> Integrals): Integrals {
    val gap = to - from
    val length = gap.length
    if (length <= BRIDGED) return Integrals.ZERO
    return piece(Line(from, gap / length), 0.0, length, at)
}

// How far a curve's end may lie from its vertex for the gap to add nothing worth summing: as near as an edge lies on its
// surface for its strip to be nothing. A bridge of half a nanometre along a patch's collapsed side, where its parameters
// have no rate, summed to no number at all.
internal const val BRIDGED = ON_SURFACE

/**
 * The parameters on [surface] of the points an edge is summed at, each searched for first from those of the nearest of
 * the last [FEET_KEPT] found ([parametersBeside]). A rule asks its points in pairs either side of its middle, so the
 * last point found lay half a piece away, and on a file's B-spline a search from there took more evaluations than one
 * from its whole spread: each point of a collision's overlap along a spline face searched that whole spread, 6 in 100
 * of MiniSB's collision search.
 */
private class Feet(private val surface: Surface, curve: Curve) {
    private val px = DoubleArray(FEET_KEPT)
    private val py = DoubleArray(FEET_KEPT)
    private val pz = DoubleArray(FEET_KEPT)
    private val us = DoubleArray(FEET_KEPT)
    private val vs = DoubleArray(FEET_KEPT)
    private var head = 0
    private var count = 0

    /** On a pipe round the spine the curve is the foot of, each of its own points lies on the spine's ring at its parameter. */
    private val ring = (surface as? Pipe)?.ringAlong(curve)

    fun of(passing: Passing): Vec2 {
        val p = passing.point
        if (passing.own) ring?.let { return it(passing.t, p) }
        if (surface.splineBase == null) return surface.parameters(p)
        // The foot as found is kept, as a search starts from: one carried past a side lies off the patch.
        val before = nearestKept(p)
        val found = surface.parametersBeside(p, before)
        val slot = (head + count) % FEET_KEPT
        px[slot] = p.x
        py[slot] = p.y
        pz[slot] = p.z
        us[slot] = found.x
        vs[slot] = found.y
        if (count == FEET_KEPT) head = (head + 1) % FEET_KEPT else count++
        return surface.carriedPastItsSide(p, found)
    }

    private fun nearestKept(p: Vec3): Vec2? {
        if (count == 0) return null
        var bestSlot = -1
        var bestDist = Double.POSITIVE_INFINITY
        for (i in 0 until count) {
            val slot = (head + i) % FEET_KEPT
            val dx = px[slot] - p.x
            val dy = py[slot] - p.y
            val dz = pz[slot] - p.z
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dist < bestDist) {
                bestDist = dist
                bestSlot = slot
            }
        }
        return if (bestSlot >= 0) Vec2(us[bestSlot], vs[bestSlot]) else null
    }
}

/**
 * The foot of [p], found at [uv], carried on past the side of the surface's patch it is held on, as the patch's
 * polynomials carry on, to the point whose surface stands square to [p]. A file's patch may stop short of the edge that
 * bounds its face, its edge running a few micrometres past the patch's side and back (MiniSB's cowling against its
 * coupler: up to 13 µm about a thread's flank). Held on the side, the foot ran along it while the strip out to the edge
 * ([stripAt]) and the rate across ([footRate]) took it for one square to the edge, and the overlap's volume changed by
 * 0.4% as it was moved. Carried past, the region runs out to where the edge stands square above it, as a foot inside
 * the patch does. A foot the steps do not settle, as about a side the patch closes to a point, stays where it was held.
 */
private fun Surface.carriedPastItsSide(p: Vec3, uv: Vec2): Vec2 {
    val patch = splineBase ?: return uv
    val heldU = patch.periodU == null && (uv.x == patch.breaksU.first() || uv.x == patch.breaksU.last())
    val heldV = patch.periodV == null && (uv.y == patch.breaksV.first() || uv.y == patch.breaksV.last())
    if (!heldU && !heldV) return uv
    var at = uv
    var steps = SIDE_STEPS
    val f = footScratch.get().frame
    while (steps > 0) {
        framed(at.x, at.y, f)
        val ux = f[Framed.ALONG_U]
        val uy = f[Framed.ALONG_U + 1]
        val uz = f[Framed.ALONG_U + 2]
        val vx = f[Framed.ALONG_V]
        val vy = f[Framed.ALONG_V + 1]
        val vz = f[Framed.ALONG_V + 2]
        val gx = p.x - f[Framed.POINT]
        val gy = p.y - f[Framed.POINT + 1]
        val gz = p.z - f[Framed.POINT + 2]
        val a = ux * ux + uy * uy + uz * uz
        val b = ux * vx + uy * vy + uz * vz
        val d = vx * vx + vy * vy + vz * vz
        val x = gx * ux + gy * uy + gz * uz
        val y = gx * vx + gy * vy + gz * vz
        val det = a * d - b * b
        if (abs(x) <= ON_SURFACE * sqrt(a) && abs(y) <= ON_SURFACE * sqrt(d)) {
            steps = -1
        } else if (det > 0.0) {
            at = Vec2(at.x + (x * d - b * y) / det, at.y + (a * y - b * x) / det)
            steps--
        } else {
            steps = 0
        }
    }
    // Settled square to the point, or held where it was.
    return if (steps < 0 && patch.reachesBeside(at)) at else uv
}

/**
 * Whether [at] lies in this patch's spans or no further past them than they are long. Beside a corner a patch narrows
 * to, a point a tenth of a micrometre past its side stands thousands of its widths off, or none: its polynomials so far
 * on are no more of the patch, and summed to there a sliver of a hundredth of a square millimetre measured thousands.
 */
private fun BSplineSurface.reachesBeside(at: Vec2): Boolean {
    val within = { span: ClosedRange<Double>, along: Double ->
        val long = span.endInclusive - span.start
        along >= span.start - long && along <= span.endInclusive + long
    }
    return within(spanU, at.x) && within(spanV, at.y)
}

/** How many steps a held foot is carried past its side in at most ([carriedPastItsSide]): a few micrometres take two or three. */
private const val SIDE_STEPS = 8

/** How many points' parameters along an edge a point's search may start from ([Feet]): those of a rule's points either side of it. */
private const val FEET_KEPT = 32

/**
 * The parameters of [p], searched for first from [before], those of a point the edge was summed at beside it ([Feet]), where the
 * surface is a file's B-spline or one set off from it: each point of a rule along an edge of the cut bench's bottle
 * asked a search of the whole surface, two thirds of the three seconds its volume took.
 */
private fun Surface.parametersBeside(p: Vec3, before: Vec2?): Vec2 = when {
    before == null -> parameters(p)
    this is BSplineSurface -> parametersNear(p, before, edgeFit)
    // A file's edge lies a few micrometres off a face set off from another (1.2 to 4.8 on the cut bench's bottle).
    this is OffsetSurface -> parametersNear(p, before, OFFSET_EDGE_FIT)
    else -> parameters(p)
}

/**
 * What the strip between where an edge runs, at [passing], and its foot on this surface, at [uv], adds at that point of
 * the edge to its face's volume and moment: ruled straight across from the edge to the surface, its far side running as
 * the foot does ([foot]), exactly across. It carries a face's region out to its edge, so its solid's faces close as its
 * edges do: a file fits an edge a little off the faces it joins, and what they left open counted against the volume as
 * far as the solid lay from the origin. Nothing where the edge lies on the surface.
 */
private fun Surface.stripAt(uv: Vec2, passing: Passing, foot: Vec2?): Integrals {
    if (foot == null) return Integrals.ZERO
    val scratch = footScratch.get()
    framed(uv.x, uv.y, scratch.frame)
    scratch.strip.set(passing, scratch.frame, foot)
    return gauss(0.0, 1.0, TWO_POINT, scratch.strip)
}

/**
 * What the strip from where an edge runs, across the gap to its foot, adds at `t` across it ([stripAt]): worked out
 * number by number into the point a rule sums, as [Vec3]'s operators work each.
 */
private class StripIntegrand : Integrand {
    private var px0 = 0.0
    private var py0 = 0.0
    private var pz0 = 0.0
    private var rx0 = 0.0
    private var ry0 = 0.0
    private var rz0 = 0.0
    private var gx = 0.0
    private var gy = 0.0
    private var gz = 0.0
    private var fx = 0.0
    private var fy = 0.0
    private var fz = 0.0

    fun set(passing: Passing, frame: DoubleArray, foot: Vec2) {
        px0 = passing.point.x
        py0 = passing.point.y
        pz0 = passing.point.z
        rx0 = passing.rate.x
        ry0 = passing.rate.y
        rz0 = passing.rate.z
        gx = frame[Framed.POINT] - px0
        gy = frame[Framed.POINT + 1] - py0
        gz = frame[Framed.POINT + 2] - pz0
        fx = frame[Framed.ALONG_U] * foot.x + frame[Framed.ALONG_V] * foot.y
        fy = frame[Framed.ALONG_U + 1] * foot.x + frame[Framed.ALONG_V + 1] * foot.y
        fz = frame[Framed.ALONG_U + 2] * foot.x + frame[Framed.ALONG_V + 2] * foot.y
    }

    override fun invoke(t: Double): Integrals = AtPoint().also { into(t, it) }.integrals

    override fun into(t: Double, point: AtPoint) {
        val px = px0 + gx * t
        val py = py0 + gy * t
        val pz = pz0 + gz * t
        val rx = rx0 + (fx - rx0) * t
        val ry = ry0 + (fy - ry0) * t
        val rz = rz0 + (fz - rz0) * t
        val ex = gy * rz - gz * ry
        val ey = gz * rx - gx * rz
        val ez = gx * ry - gy * rx
        point.volume = (px * ex + py * ey + pz * ez) / SPACE_DIMENSIONS
        point.area = 0.0
        point.mx = px * px * ex / 2.0
        point.my = py * py * ey / 2.0
        point.mz = pz * pz * ez / 2.0
        point.sx = 0.0
        point.sy = 0.0
        point.sz = 0.0
        point.sweep = 0.0
        point.nx = ex
        point.ny = ey
        point.nz = ez
    }
}

private class FootScratch {
    val frame = DoubleArray(Framed.SIZE)
    val normals = DoubleArray(2 * COORDINATES)
    val strip = StripIntegrand()
}

private val footScratch = perThread { FootScratch() }

/**
 * How fast the foot on this surface of a point running off it at [rate] runs in the surface's parameters, the foot at
 * [uv]: null where the point lies on the surface, or where the surface's parameters have no rate there, as at a pole.
 * The point stands off its foot along the normal, `e = S + d n`; its rate `e' = S_u u' + S_v v' + d (n_u u' + n_v v') + d' n`
 * taken along `S_u` and `S_v` gives the foot's. A face's edge a file fits a little off it bounds the face where its foot
 * runs: taken as the edge's rate laid on the surface, the faces of its solid closed only to a part of the gap in a
 * thousand, each side of every edge, what the strips to the edges ([stripAt]) carried out to them did not make up.
 */
internal fun Surface.footRate(uv: Vec2, point: Vec3, rate: Vec3): Vec2? {
    val scratch = footScratch.get()
    val frame = scratch.frame
    framed(uv.x, uv.y, frame)
    val ux = frame[Framed.ALONG_U]
    val uy = frame[Framed.ALONG_U + 1]
    val uz = frame[Framed.ALONG_U + 2]
    val vx = frame[Framed.ALONG_V]
    val vy = frame[Framed.ALONG_V + 1]
    val vz = frame[Framed.ALONG_V + 2]
    val ax = uy * vz - uz * vy
    val ay = uz * vx - ux * vz
    val az = ux * vy - uy * vx
    val acrossLen = sqrt(ax * ax + ay * ay + az * az)
    val off = if (acrossLen <= crossRounding) {
        0.0
    } else {
        val gx = point.x - frame[Framed.POINT]
        val gy = point.y - frame[Framed.POINT + 1]
        val gz = point.z - frame[Framed.POINT + 2]
        gx * (ax / acrossLen) + gy * (ay / acrossLen) + gz * (az / acrossLen)
    }
    if (abs(off) <= ON_SURFACE) return null
    val normals = scratch.normals
    val nu = normalRate(uv, true, frame, normals)
    val nv = normalRate(uv, false, frame, normals)
    val a = (ux * ux + uy * uy + uz * uz) + off * (nu.x * ux + nu.y * uy + nu.z * uz)
    val b = (vx * ux + vy * uy + vz * uz) + off * (nv.x * ux + nv.y * uy + nv.z * uz)
    val c = (ux * vx + uy * vy + uz * vz) + off * (nu.x * vx + nu.y * vy + nu.z * vz)
    val d = (vx * vx + vy * vy + vz * vz) + off * (nv.x * vx + nv.y * vy + nv.z * vz)
    val det = a * d - b * c
    val x = rate.x * ux + rate.y * uy + rate.z * uz
    val y = rate.x * vx + rate.y * vy + rate.z * vz
    return if (det == 0.0) null else Vec2((x * d - b * y) / det, (a * y - c * x) / det)
}

// The step in a surface's parameters its normal's rate is measured across.
private const val NORMAL_STEP = 1e-6

private const val COORDINATES = 3

/**
 * How the unit normal, the derivatives crossed, changes along u at [uv] if [alongU], else along v: from [NORMAL_STEP]
 * behind it to as far ahead. Worked number by number in [frame] and [normals], as at every point of every edge of a
 * face its foot's rate is asked.
 */
private fun Surface.normalRate(uv: Vec2, alongU: Boolean, frame: DoubleArray, normals: DoubleArray): Vec3 {
    if (alongU) {
        unitNormal(uv.x + NORMAL_STEP, uv.y, frame, normals, 0)
        unitNormal(uv.x - NORMAL_STEP, uv.y, frame, normals, COORDINATES)
    } else {
        unitNormal(uv.x, uv.y + NORMAL_STEP, frame, normals, 0)
        unitNormal(uv.x, uv.y - NORMAL_STEP, frame, normals, COORDINATES)
    }
    val step = 2 * NORMAL_STEP
    return Vec3(
        (normals[0] - normals[COORDINATES]) / step,
        (normals[1] - normals[COORDINATES + 1]) / step,
        (normals[2] - normals[COORDINATES + 2]) / step,
    )
}

/**
 * The derivatives at [u] and [v] crossed and made a unit long, as [Vec3.normalized] does, written into [into] from [at],
 * read by way of [frame]; where they cross to rounding alone, as on a side its net closes to a point, the normal the
 * surface comes to there.
 */
private fun Surface.unitNormal(u: Double, v: Double, frame: DoubleArray, into: DoubleArray, at: Int) {
    framed(u, v, frame)
    val ux = frame[Framed.ALONG_U]
    val uy = frame[Framed.ALONG_U + 1]
    val uz = frame[Framed.ALONG_U + 2]
    val vx = frame[Framed.ALONG_V]
    val vy = frame[Framed.ALONG_V + 1]
    val vz = frame[Framed.ALONG_V + 2]
    val x = uy * vz - uz * vy
    val y = uz * vx - ux * vz
    val z = ux * vy - uy * vx
    val length = sqrt(x * x + y * y + z * z)
    if (length <= crossRounding) {
        // A step onto a side the net closes to a point: there the normal is the one the surface comes to.
        val closing = normal(Vec2(u, v))
        into[at] = closing.x
        into[at + 1] = closing.y
        into[at + 2] = closing.z
        return
    }
    into[at] = x / length
    into[at + 1] = y / length
    into[at + 2] = z / length
}

private data class PatchPoint(val face: Face, val base: Double, val uv: Vec2)

// A proof keeps one sum per point on a spline trim with a gap. The strip to the edge is summed separately.
private class ProofPoints {
    private var held: MutableMap<PatchPoint, Integrals>? = null

    fun <T> within(check: () -> T): T {
        val previous = held
        held = mutableMapOf()
        return try {
            check()
        } finally {
            held = previous
        }
    }

    inline fun at(face: Face, base: Double, uv: Vec2, measure: () -> Integrals): Integrals {
        val saved = held ?: return measure()
        val key = PatchPoint(face, base, uv)
        return saved[key]?.also { MeasureWork.sharedAcross++ } ?: measure().also { saved[key] = it }
    }
}

private val proofPoints = perThread { ProofPoints() }

internal fun <T> sharingPatchPoints(check: () -> T): T = proofPoints.get().within(check)

// The normal stays constant along v. A coordinate's mean square is its midpoint squared plus its variance.
private fun Face.straightStrip(base: Double, uv: Vec2): Integrals {
    val width = uv.y - base
    val middle = Vec2(uv.x, (base + uv.y) / 2)
    MeasureWork.points++
    val point = surface.point(middle)
    val (du, dv) = surface.derivatives(middle)
    val normal = du cross dv
    val area = (if (forward) normal.length else -normal.length) * width
    fun meanSquare(at: Double, along: Double): Double {
        val span = along * width
        val variance = span * span / 12
        return at * at + variance
    }
    val moment = Vec3(
        meanSquare(point.x, dv.x) * normal.x,
        meanSquare(point.y, dv.y) * normal.y,
        meanSquare(point.z, dv.z) * normal.z,
    ) * (width / 2)
    return Integrals((point dot normal) / SPACE_DIMENSIONS * width, area, moment, point * area, facing = normal * width)
}

/** `H` at [uv] from [base], by a rule across the surface. */
private fun Face.across(base: Double, uv: Vec2, patch: BSplineSurface?, sums: PieceSums, foot: Vec2?): Integrals = when {
    surface is Plane || surface is Cylinder -> straightStrip(base, uv)
    surface.linearInV -> sums.gaussRule(base, uv.y, TWO_POINT, sums.alongV(uv.x))
    patch == null -> (surface as? Pipe)?.ringIntegral(base, uv, forward)
        ?: sums.acrossRule(base, uv.y, EIGHT_POINT, sums.alongV(uv.x))
    foot == null -> acrossPatch(base, uv, patch, sums)
    else -> proofPoints.get().at(this, base, uv) { acrossPatch(base, uv, patch, sums) }
}

private fun Face.acrossPatch(base: Double, uv: Vec2, patch: BSplineSurface, sums: PieceSums): Integrals = sums.apply {
    across.clear()
    val f = alongV(uv.x)
    forEachPiece(patch.breaksV, base, uv.y) { low, high -> add(exactAlongV(patch), low, high, f) }
}.across.integrals

/**
 * Whether the 8-point rule sums a piece of the face's [patch] exactly along u: where the face lies on the patch itself,
 * not an offset of it, and it is a polynomial that way of degree q, the moment's integrand has degree 4q - 1, which
 * that rule sums exactly up to q = 4. A file's free-form patch of degree 5 to 10 in one piece was summed by it as if
 * exact, and its area was out by three parts in a hundred thousand.
 */
private fun Face.exactAlongU(patch: BSplineSurface): Boolean =
    surface === patch && patch.polynomialAlongU && patch.degreeU <= EIGHT_POINT_EXACT_DEGREE

/** Whether the 8-point rule sums a piece of the face's [patch] exactly along v ([exactAlongU]). */
private fun Face.exactAlongV(patch: BSplineSurface): Boolean =
    surface === patch && patch.polynomialAlongV && patch.degreeV <= EIGHT_POINT_EXACT_DEGREE

/** The highest degree of a polynomial patch whose moments the 8-point rule sums exactly: 4q - 1 at most 15. */
private const val EIGHT_POINT_EXACT_DEGREE = 4

/**
 * The integrands summed from [low] to [high] within one piece of a patch, at the parameters [at] gives. Where the patch
 * is a [polynomial] of low degree that way the 8-point rule sums the volume and the moment exactly. Elsewhere it is a
 * quotient of two, or of a degree too high for that rule, which is a millionth out across a half circle in one piece:
 * it is halved until two rules agree to [HALF_AGREED].
 */
private fun Face.acrossPiece(polynomial: Boolean, low: Double, high: Double, at: ParametersAt): Integrals =
    pieceSum(polynomial, low, high, integrand(at))

/** [f] summed from [low] to [high] within one piece of a patch: by the 8-point rule where it sums the patch exactly that way. */
private fun pieceSum(polynomial: Boolean, low: Double, high: Double, f: Integrand): Integrals =
    if (polynomial) gauss(low, high, EIGHT_POINT, f) else settled(low, high, ACROSS, f = f)

/**
 * What the pieces across a patch add at one point of an edge, summed in place ([across]), with the scratch the rule sums
 * each piece's nodes in: one for all the points of a coedge, as each runs the rule over every piece between it and the base.
 */
private class PieceSums(face: Face) {
    private val nodes = Adding()
    private val above = AtPoint()
    private val below = AtPoint()
    private val integrand = FaceIntegrand(face)
    val across = Adding()

    fun alongU(v: Double): FaceIntegrand = integrand.set(true, v)

    fun alongV(u: Double): FaceIntegrand = integrand.set(false, u)

    fun gaussRule(a: Double, b: Double, rule: List<Pair<Double, Double>>, f: Integrand): Integrals =
        nodeSum(a, b, rule, f, nodes, above, below).times((b - a) / 2.0)

    fun acrossRule(from: Double, to: Double, rule: List<Pair<Double, Double>>, f: Integrand): Integrals {
        val pieces = max(1, ceil(abs(to - from) / MAX_PIECE_ANGLE).toInt())
        val step = (to - from) / pieces
        val half = step * 0.5
        across.clear()
        for (k in 0 until pieces) {
            across.add(nodeSum(from + step * k, from + step * (k + 1), rule, f, nodes, above, below), half)
        }
        return across.integrals
    }

    /** Adds [pieceSum] to [across]. */
    fun add(polynomial: Boolean, low: Double, high: Double, f: Integrand) {
        val half = (high - low) * 0.5
        if (polynomial) {
            across.add(
                nodeSum(low, high, EIGHT_POINT, f, nodes, above, below),
                half,
            )
        } else {
            across.add(settled(low, high, ACROSS, f = f))
        }
    }
}

/**
 * Across which parameter of its [patch] a face is integrated, u or v, and the [base] it is integrated from. Across u,
 * each loop that runs whole turns round the patch is given with the v it closes at and its turns ([turned]), counted
 * from the [level] they share.
 */
private class Crossing(
    val patch: BSplineSurface,
    val acrossU: Boolean,
    val base: Double,
    val turned: List<Pair<Double, Int>> = emptyList(),
    val level: Double = base,
)

/**
 * How a face on [patch] is integrated: across u or across v, whichever has fewer of the patch's pieces within the
 * face's own reach, from the low end of that reach. The inner rule runs over each piece between there and the boundary,
 * at every point of the rule along an edge: a file's turned or extruded B-spline can have a few pieces one way and
 * hundreds the other, and a small face on a large patch reaches few of either. Loops that run whole turns round the
 * patch are counted from one level: the v one of them closes at, or the patch's own start if their turns do not undo
 * one another, since what one ring bounds is counted from there.
 */
private fun Face.crossing(patch: BSplineSurface): Crossing {
    val (low, high) = rim.reach
    val turned = rim.closes.filter { it.second != 0 }
    // A face that comes to the one side where its patch closes to a point is integrated from that side, along which u or
    // v is anything and no edge runs: what lies across from it then needs no side of its own.
    apexOf(patch, low, high)?.takeIf { turned.isEmpty() || !it.first }?.let { (acrossU, level) -> return Crossing(patch, acrossU, level) }
    val fromStart = turned.sumOf { it.second } != 0
    // Where the turns hold a side that closes to a point, as a dome's rim holds its pole, from that side.
    val start = rim.held ?: patch.spanV.start
    val alongFrom = if (fromStart) start else low.y
    val level = if (fromStart) start else turned.firstOrNull()?.first ?: low.y
    val fewerAcrossU = between(patch.breaksU, low.x, high.x, patch.periodU).size < between(patch.breaksV, alongFrom, high.y).size
    return if (fewerAcrossU) Crossing(patch, acrossU = true, low.x, turned, level) else Crossing(patch, acrossU = false, alongFrom)
}

/**
 * The one side of [patch]'s parameters where its net closes to a point, a writer's apex, that the face reaching from
 * [low] to [high] comes to, with whether it lies at a level of u; null where it comes to no such side, or to two. It
 * comes to one where it reaches the side, or a level the patch has closed to a point by: along that level u or v is
 * anything as along the side, and a file's edges may stop a ten-thousandth of the way short of it.
 */
private fun apexOf(patch: BSplineSurface, low: Vec2, high: Vec2): Pair<Boolean, Double>? {
    val net = patch.net
    val onePoint = { points: List<Vec3> -> points.all { it.distanceTo(points.first()) <= Tolerance.DEFAULT.linear } }
    val (spanU, spanV) = patch.spanU to patch.spanV
    val (nearU, nearV) = (spanU.endInclusive - spanU.start) * APEX_REACH to (spanV.endInclusive - spanV.start) * APEX_REACH
    val alongV = { u: Double -> onePoint(patch.breaksV.withMiddles().map { patch.point(Vec2(u, it)) }) }
    val alongU = { v: Double -> onePoint(patch.breaksU.withMiddles().map { patch.point(Vec2(it, v)) }) }
    val sides = listOf(
        Triple(true, spanU.start, onePoint(net.first()) && (low.x - spanU.start <= nearU || alongV(low.x))),
        Triple(true, spanU.endInclusive, onePoint(net.last()) && (spanU.endInclusive - high.x <= nearU || alongV(high.x))),
        Triple(false, spanV.start, onePoint(net.map { it.first() }) && (low.y - spanV.start <= nearV || alongU(low.y))),
        Triple(false, spanV.endInclusive, onePoint(net.map { it.last() }) && (spanV.endInclusive - high.y <= nearV || alongU(high.y))),
    ).filter { it.third }
    return sides.singleOrNull()?.let { (acrossU, level) -> acrossU to level }
}

/** These breaks and the middle of each piece between them. */
private fun List<Double>.withMiddles(): List<Double> = this + zipWithNext { a, b -> (a + b) / 2 }

/**
 * What the loops that run whole turns round a patch add to a face integrated across u. Along such a loop `K` ends a
 * turn's worth above where it began, at the v the loop closes at: the loop is closed by going down to the level all
 * are counted from, back the turns, and up again, which sums a whole turn of the patch at each v between, once for
 * each turn. So a band between two rings takes the rule round the few pieces of a turn at each point of its rings,
 * and once over each piece between them, where across v every point took all the pieces from the band's low side.
 */
private fun Face.roundTurns(crossing: Crossing): Integrals = crossing.turned.fold(Integrals.ZERO) { sum, (closes, turns) ->
    val patch = crossing.patch
    sum + between(patch.breaksV, crossing.level, closes).zipWithNext().fold(Integrals.ZERO) { along, (low, high) ->
        along + pieceSum(exactAlongV(patch), low, high) { v ->
            patch.breaksU.zipWithNext().fold(Integrals.ZERO) { round, (from, to) ->
                round + acrossPiece(exactAlongU(patch), from, to, ParametersAt.alongU(v))
            }
        }
    } * turns.toDouble()
}

/**
 * [from], the [breaks] between it and [to] in the order they are met, and [to]: the ends of the pieces a rule runs over
 * in turn. On a surface that repeats each [period] the breaks come round again every turn.
 */
private fun between(breaks: List<Double>, from: Double, to: Double, period: Double? = null): List<Double> {
    val ends = arrayListOf(from)
    forEachPiece(breaks, from, to, period) { _, high -> ends += high }
    return ends
}

/**
 * Each piece from [from] to [to] between the [breaks] met on the way ([between]), its [low] and [high] end in the order
 * met, with no list made: along every edge the rule across a patch runs over them at each of its points. The breaks
 * of each turn come in order, so a break met twice, at the end of one turn and the start of the next, is met at once again.
 */
private inline fun forEachPiece(
    breaks: List<Double>,
    from: Double,
    to: Double,
    period: Double? = null,
    piece: (low: Double, high: Double) -> Unit,
) {
    if (from == to) return
    val low = minOf(from, to)
    val high = maxOf(from, to)
    val firstTurn = if (period == null) 0 else floor((low - breaks.first()) / period).toInt()
    val lastTurn = if (period == null) 0 else floor((high - breaks.first()) / period).toInt()
    val count = (lastTurn - firstTurn + 1) * breaks.size
    var start = from
    var last = Double.NaN
    for (k in 0 until count) {
        val n = if (from <= to) k else count - 1 - k
        val end = breaks[n % breaks.size] + (firstTurn + n / breaks.size) * (period ?: 0.0)
        if (end > low && end < high && end.toBits() != last.toBits()) {
            piece(start, end)
            start = end
            last = end
        }
    }
    piece(start, to)
}

/**
 * `-∮ K dv` along [coedge], with `K(u, v) = ∫ g(s, v) ds` from the base to u: by Green's theorem the same integral over
 * the face's parameters as `∮ H du`, which [coedgeIntegral] takes otherwise. Round a patch that repeats u is taken as
 * the face's boundary is drawn, running on round each loop, so `K` is one function all the way round it.
 */
private fun Face.patchAcrossU(crossing: Crossing, coedge: Coedge): Integrals {
    val patch = crossing.patch
    val curve = coedge.edge.curve
    val drawn = rim.drawnU(coedge)
    val pieces = (coedge.startParameter to coedge.endParameter).let { (from, to) ->
        if (inRuns(curve)) listOf(from, to) else breaks(curve, from, to)
    }
    val feet = Feet(surface, curve)
    val sums = PieceSums(this)
    return bridged(coedge, pieces, areaAlone = false) { passing ->
        val uv = feet.of(passing)
        val (du, dv) = surface.derivatives(uv)
        val normal = du cross dv
        val foot = surface.footRate(uv, passing.point, passing.rate)
        val vRate = foot?.y ?: (((du cross passing.rate) dot normal) / (normal dot normal))
        val strip = surface.stripAt(uv, passing, foot)
        val to = drawn(passing.t, uv.x)
        // At the level summed from, which a patch closing to a point is summed from, the sum across is nothing, whatever
        // the rate: there the parameters have none, and a corner a file leaves a little off the point summed to no number.
        strip + if (vRate == 0.0 || to == crossing.base) {
            Integrals.ZERO
        } else {
            sums.apply {
                across.clear()
                val f = alongU(uv.y)
                forEachPiece(patch.breaksU, crossing.base, to, patch.periodU) { low, high -> add(exactAlongU(patch), low, high, f) }
            }.across.times(-vRate)
        }
    }
}

private fun spansZero(rim: List<List<Vec2>>): Boolean =
    rim.any { loop -> loop.any { it.y <= 0.0 } } && rim.any { loop -> loop.any { it.y >= 0.0 } }

/** How many times this face's loops run round its surface along u, all told: none for a face bounded on every side. */
private fun turnsRound(rim: List<List<Vec2>>): Int {
    val climb = rim.sumOf { uvs -> (uvs + uvs.first()).zipWithNext { a, b -> wrapped(b.x - a.x, -PI, TWO_PI) }.sum() }
    return round(climb / TWO_PI).toInt()
}

/** Each loop's points in the surface's parameters, [TUBE_SAMPLES] to an edge, in the loop's direction. */
private fun Face.sampled(): List<List<Vec2>> = loops.map { loop ->
    loop.coedges.flatMap { coedge ->
        val edge = coedge.edge
        val ts = List(TUBE_SAMPLES) { edge.start + (edge.end - edge.start) * it / TUBE_SAMPLES }
        (if (coedge.forward) ts else ts.map { edge.start + edge.end - it }).map { surface.parameters(edge.curve.point(it)) }
    }
}

/**
 * Where a face on a torus goes round its tube, the u from which it is integrated across u: the middle of the widest
 * stretch of u its boundary leaves out, where the face is not. Null for a face that goes round the tube nowhere: across v serves it.
 * Round the tube v comes back to where it began, and `∮ H du` along such a loop, at one u, is nothing, where across u
 * each point of it takes the band's width ([torusAcrossU]).
 */
private fun Face.roundTube(): Double? {
    tubeCut?.let { return it.around }
    val sampled = sampled()
    val round = sampled.any { uvs ->
        abs((uvs + uvs.first()).zipWithNext { a, b -> wrapped(b.y - a.y, -PI, TWO_PI) }.sum()) > PI
    }
    if (!round) return null
    return emptiestGap(sampled.map { uvs -> uvs.map { Vec2(wrapped(it.x, 0.0, TWO_PI), it.y) } }, TWO_PI, forward)
}

/**
 * The middle of the widest stretch of u, round a [turn], that the face whose boundary [loops] are, in u along x and v
 * along y, leaves out, where it goes round its surface along v: away from every point of the boundary. A loop that
 * climbs v leaves the face behind it, toward less u, where the face is [forward], so the stretch past it is empty; a
 * face more than half way round has its widest stretch inside it. Shared by the measure and the mesh of such a face.
 */
internal fun emptiestGap(loops: List<List<Vec2>>, turn: Double, forward: Boolean): Double {
    val behind = loops.map { uvs ->
        val climb = (uvs + uvs.first()).zipWithNext { a, b -> wrapped(b.y - a.y, -PI, TWO_PI) }.sum()
        abs(climb) > PI && (climb > 0.0) == forward
    }
    val points = loops.flatMapIndexed { index, uvs -> uvs.map { it.x to index } }.sortedBy { it.first }
    val gaps = points.indices.map { i ->
        Triple(points[i].first, if (i + 1 < points.size) points[i + 1].first else points.first().first + turn, behind[points[i].second])
    }
    // The middle of the gap: a point at the start of a turn rounds to either end.
    return (gaps.filter { it.third }.ifEmpty { gaps }).maxBy { (from, to) -> to - from }.let { (from, to) -> (from + to) / 2 }
}

/**
 * `-∮ K dv` along [coedge] of a face round a torus's tube, with `K(u, v) = ∫ g(s, v) ds` from [from] to u, u taken
 * within a turn on from [from]: by Green's theorem the same integral over the face's parameters as `∮ H du`.
 */
private fun Face.torusAcrossU(from: Double, coedge: Coedge, areaAlone: Boolean): Integrals {
    val torus = surface as Torus
    val sums = PieceSums(this)
    return bridged(coedge, pieces(coedge), areaAlone) { passing ->
        val uv = torus.parameters(passing.point)
        val (du, dv) = torus.derivatives(uv)
        val normal = du cross dv
        val foot = surface.footRate(uv, passing.point, passing.rate)
        val vRate = foot?.y ?: (((du cross passing.rate) dot normal) / (normal dot normal))
        val strip = if (areaAlone) Integrals.ZERO else surface.stripAt(uv, passing, foot)
        val u = wrapped(uv.x, from, TWO_PI)
        strip + when {
            vRate == 0.0 -> Integrals.ZERO
            areaAlone -> {
                val width = torus.minor * (torus.major + torus.minor * cos(uv.y)) * (u - from)
                Integrals(0.0, (if (forward) width else -width) * -vRate, Vec3.ZERO)
            }
            else -> sums.acrossRule(from, u, EIGHT_POINT, sums.alongU(uv.y)) * -vRate
        }
    }
}

/**
 * The parameters from [from] to [to] at which a curve's integral is split, each piece smooth: arcs of conics in turns of
 * at most [MAX_PIECE_ANGLE], a curve where two surfaces cross at its knots, one where they touch at its joins and halfway
 * between them, a chamfer's cut where its edge is split.
 */
private fun breaks(curve: Curve, from: Double, to: Double): List<Double> = when (curve) {
    is NormalFoot -> breaks(curve.edge, from, to)
    is SectionAcross -> curve.pieces(from, to)
    is ChordSide -> breaks(curve.contact, from, to)
    is IntersectionCurve -> {
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val knots = curve.knots.flatMap { knot -> curve.period?.let { listOf(knot - it, knot, knot + it) } ?: listOf(knot) }
            .filter { it > low && it < high }
        val ordered = listOf(low) + knots.sorted() + high
        if (from <= to) ordered else ordered.asReversed()
    }
    is TouchingBranch -> {
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val inner = (
            listOf(low) + curve.joins.filter {
                it > low && it < high
            } + high
            ).zipWithNext { a, b -> listOf(a, (a + b) / 2) }.flatten().drop(1)
        val ordered = listOf(low) + inner + high
        if (from <= to) ordered else ordered.asReversed()
    }
    is BSplineCurve -> curve.pieces(from, to)
    is ContactCurve -> if (curve.period == null || curve.spine is IntersectionCurve) {
        breaks(curve.spine, from, to)
    } else {
        val pieces = max(1, ceil(abs(to - from) / (checkNotNull(curve.period) / CONTACT_PIECES_PER_TURN)).toInt())
        List(pieces + 1) { from + (to - from) * it / pieces }
    }
    else -> {
        val pieces = curve.period?.let { max(1, ceil(abs(to - from) / MAX_PIECE_ANGLE).toInt()) } ?: 1
        List(pieces + 1) { from + (to - from) * it / pieces }
    }
}

/**
 * The integral of [f] along one smooth piece of [curve], from [a] to [b], on this face. Where what is integrated is a
 * polynomial the rule that is exact for it is used: on a plane, along a line, of degree three at most; along a B-spline
 * of degree p with no weights, of degree 4p - 1, since the plane's `H` has degree three in a point's coordinates and
 * u's rate one less than the curve's, and for the [areaAlone], whose `H` has degree one, of degree 2p - 1. Any other
 * piece of a B-spline is as long and bends as much as its file made it, so it is integrated until two rules agree
 * ([settled]). A curve where two surfaces cross is traced in hundreds of pieces that bend little, with a joint in its
 * parameter at each knot: it is summed in its runs, by how far along each a point lies, between the places it passes
 * from one piece of a B-spline surface to the next ([spans]), by the first of three rules that gives the same as the
 * one before. On a surface whose own parameters have joints it is summed from knot to knot of its trace instead.
 * On a pipe every other curve is integrated until two rules agree, and every other curve's pieces elsewhere are cut short
 * enough for one rule.
 */
private fun Face.along(curve: Curve, a: Double, b: Double, areaAlone: Boolean, at: (Passing) -> Integrals): Integrals {
    val exact = exactRule(curve, areaAlone)
    val f = passing(curve, at)
    return when {
        exact != null -> gauss(a, b, exact, f)
        curve is BSplineCurve -> settled(a, b, Check(agreed()), f = f)
        surface is Sphere && curve is Circle -> polarArc(curve, curve.radius, a, b, f)
        surface is Sphere && curve is Ellipse -> polarArc(curve, maxOf(curve.major, curve.minor), a, b, f)
        // Two blends' seam leaves its touching point flat and turns square to their paths' plane: no one rule fits it.
        curve is TubeSeam -> settled(a, b, Check(agreed()), f = f)
        curve is IntersectionCurve && inRuns(curve) -> curve.runs(a, b).fold(Integrals.ZERO) { sum, run ->
            sum + spans(run, curve).zipWithNext().fold(Integrals.ZERO) { inRun, (from, to) ->
                inRun + settled(from, to, Check(agreed(), rules = listOf(KRONROD_7, KRONROD_15))) { at(run.at(it)) }
            }
        }
        curve is IntersectionCurve -> settled(a, b, Check(agreed(), rules = listOf(KRONROD_7)), f = f)
        // A pipe's parameters along a curve on it run as smoothly as the curve only where the ball through each point
        // moves along it: where its balls pivot on one point of a rim the curve rolls over, a curve that ends there
        // passes from ring to ring ever faster towards its end, as the root of its distance from it. Summed over w,
        // with t = a + (b - a)(1 - cos πw) / 2, which leaves each end as the square of w, what is summed is smooth again.
        surface is Pipe -> settled(0.0, 1.0, Check(agreed())) { w ->
            f(a + (b - a) * (1 - cos(PI * w)) / 2) *
                ((b - a) * PI * sin(PI * w) / 2)
        }
        else -> piecesPassed(curve, a, b).zipWithNext().fold(Integrals.ZERO) { sum, (from, to) -> sum + gauss(from, to, SIXTEEN_POINT, f) }
    }
}

/**
 * The parameters from [a] to [b] that a line's or a conic's piece is summed between on this face: the ends, and on a
 * B-spline surface each place it passes from one of the patch's pieces to the next. The surface bends there, and one
 * rule across the bend is out by a part in ten thousand of the face.
 */
private fun Face.piecesPassed(curve: Curve, a: Double, b: Double): List<Double> {
    val patch = surface.splineBase?.takeIf { it.breaksU.size > 2 || it.breaksV.size > 2 } ?: return listOf(a, b)
    val marks = listOf(minOf(a, b), (a + b) / 2, maxOf(a, b))
    val feet = marks.drop(1).runningFold(surface.parameters(curve.point(marks.first()))) { before, mark ->
        surface.parametersBeside(curve.point(mark), before)
    }
    val changes = pieceChanges(marks, patch, feet) { mark ->
        surface.parametersBeside(curve.point(mark), feet[marks.indices.minBy { abs(marks[it] - mark) }])
    }
    val passed = listOf(marks.first()) + changes.sorted() + marks.last()
    return if (a <= b) passed else passed.asReversed()
}

// A conic in a plane containing the sphere's polar axis keeps constant longitude between poles.
private fun meridianOn(sphere: Sphere, curve: Curve): Boolean {
    val frame = when (curve) {
        is Circle -> curve.frame
        is Ellipse -> curve.frame
        else -> return false
    }
    return abs(sphere.frame.z dot frame.z) <= Tolerance.DEFAULT.angular &&
        abs((sphere.frame.origin - frame.origin) dot frame.z) <= Tolerance.DEFAULT.linear
}

// A projected arc in a disk of radius reach can turn in longitude by at most asin(reach / distance) from its middle.
private fun Face.polarArc(curve: Curve, radius: Double, a: Double, b: Double, f: Integrand): Integrals {
    val sphere = surface as Sphere
    val half = (b - a) / 2.0
    val mid = a + half
    val reach = 2.0 * radius * sin(abs(half) / 2.0)
    val distance = sphere.frame.offAxis(curve.point(mid))
    return when {
        meridianOn(sphere, curve) || reach <= distance * sin(MAX_PIECE_ANGLE) -> gauss(a, b, SIXTEEN_POINT, f)
        reach <= Tolerance.DEFAULT.linear || mid == a || mid == b -> settled(a, b, Check(agreed()), f = f)
        else -> polarArc(curve, radius, a, mid, f) + polarArc(curve, radius, mid, b, f)
    }
}

/** The rule that sums [curve] along this face exactly, where what is summed along it is a polynomial ([along]); null otherwise. */
private fun Face.exactRule(curve: Curve, areaAlone: Boolean): List<Pair<Double, Double>>? = when {
    surface !is Plane -> null
    curve is Line -> TWO_POINT
    curve is BSplineCurve && curve.weights == null ->
        EXACT_RULES.firstOrNull { (points, _) -> points >= if (areaAlone) curve.degree else 2 * curve.degree }?.second
    else -> null
}

/** [at] at the point of [curve] at each parameter, the tangent found first: a B-spline curve keeps the point it found it at. */
private fun passing(curve: Curve, at: (Passing) -> Integrals): Integrand =
    Integrand { t -> curve.derivative(t).let { at(Passing(t, curve.point(t), it)) } }

/**
 * Whether [curve] is summed along this face in runs: a curve where two surfaces meet, on a surface whose parameters are
 * as smooth as it is but for the lines between a B-spline's pieces. A surface drawn along a traced curve has a joint
 * in its parameters at each of that curve's knots, as the curve's own parameter has, and a curve on it is summed from
 * knot to knot.
 */
private fun Face.inRuns(curve: Curve): Boolean = curve is IntersectionCurve &&
    when (surface) {
        is Plane, is Cylinder, is Cone, is Sphere, is Torus, is BSplineSurface, is OffsetSurface -> true
        is Pipe, is Ruled -> false
    }

/**
 * The marks [run] is summed between: its ends, and each place it passes from one piece to the next of a B-spline
 * surface it lies on, [curve]'s two or this face's own. Within a piece what is summed has every derivative, and a
 * rule converges as fast as rules do; from piece to piece it has only as many as the surface.
 */
private fun Face.spans(run: Run, curve: IntersectionCurve): List<Double> {
    val patches = listOf(curve.first, curve.second, surface)
        .fold(emptyList<Surface>()) { met, side -> if (met.any { it === side }) met else met + side }
    val changes = patches.flatMap { side ->
        val patch = side.splineBase ?: return@flatMap emptyList()
        val foot = { mark: Double -> side.parameters(run.at(mark).point) }
        val feet = run.knots.map { side.parameters(it.point) }
        pieceChanges(run.marks, patch, feet, foot) + sideChanges(run, patch, feet, foot)
    }
    return (listOf(run.marks.first()) + changes.sorted() + run.marks.last()).distinct()
}

/**
 * The marks at which [run]'s foot on [patch] comes onto a side of the patch or leaves it, where the run passes a
 * little beyond the side: a file's patch may stop a micrometre or two short of a curve traced across it (MiniSB's
 * cowling against its coupler: 1.7 µm). Held on the side, the foot's way bends where it leaves, and no rule converges
 * across that bend: the cowling's overlap with the coupler came out 5 parts in a million apart by three rules. Each
 * mark is found between the two knots of the run whose feet lie one on the side and the other off it, by halving.
 */
private fun sideChanges(run: Run, patch: BSplineSurface, feet: List<Vec2>, foot: (Double) -> Vec2): List<Double> {
    val onSide = { uv: Vec2 ->
        (patch.periodU == null && (uv.x == patch.breaksU.first() || uv.x == patch.breaksU.last())) ||
            uv.y == patch.breaksV.first() || uv.y == patch.breaksV.last()
    }
    val held = feet.map(onSide)
    return run.marks.indices.zipWithNext().filter { (from, to) -> held[from] != held[to] }.map { (from, to) ->
        var low = run.marks[from]
        var high = run.marks[to]
        repeat(SIDE_HALVINGS) {
            val middle = (low + high) / 2
            if (onSide(foot(middle)) == held[from]) low = middle else high = middle
        }
        (low + high) / 2
    }
}

/** Halvings that find where a run's foot leaves a patch's side: to a part in 2^40 of the run between two knots. */
private const val SIDE_HALVINGS = 40

/**
 * The marks at which a run passes from one piece of [patch] to the next, each found between the two of its [marks]
 * whose [feet] lie either side of the line between the pieces, or at a mark on that line. [foot] is the run's foot at
 * any mark. A run along such a line, its points on it as nearly as [ON_BREAK] of the patch's span, passes none there.
 */
private fun pieceChanges(marks: List<Double>, patch: BSplineSurface, feet: List<Vec2>, foot: (Double) -> Vec2): List<Double> {
    val ways = listOf(
        Way(patch.breaksU, patch.periodU) { it.x },
        Way(patch.breaksV, null) { it.y },
    )
    return ways.flatMap { way ->
        val near = (way.breaks.last() - way.breaks.first()) * ON_BREAK
        val onBreak = feet.map { foot -> way.breaks.firstOrNull { abs(way.near(way.of(foot), it) - it) <= near } }
        // A knot on a line between pieces, as a trace's knots are where it was traced piece by piece, is where the run
        // passes from one to the next, unless the knots either side lie on that line too and the run runs along it.
        val atKnots = (1 until feet.lastIndex).filter { k ->
            onBreak[k] != null && onBreak[k - 1] != onBreak[k] && onBreak[k + 1] != onBreak[k]
        }.map { marks[it] }
        atKnots + marks.indices.zipWithNext().flatMap { (from, to) ->
            val start = way.of(feet[from])
            val end = way.near(way.of(feet[to]), start)
            between(way.breaks, start, end, way.period).drop(1).dropLast(1)
                .filter { abs(start - it) > near && abs(end - it) > near }
                .map { level ->
                    monotoneRoot({ way.near(way.of(foot(it)), level) - level }, marks[from], marks[to])
                }
        }
    }
}

/** One of a patch's two parameters: its [breaks], the [period] it repeats in if it does, and its value [of] a point's parameters. */
private class Way(val breaks: List<Double>, val period: Double?, val of: (Vec2) -> Double) {
    /** [value] or the turn of it nearest [to]. */
    fun near(value: Double, to: Double): Double = period?.let { wrapped(value, to - it / 2.0, it) } ?: value
}

/**
 * How nearly two rules must agree on a piece of this face's boundary: to [AGREED] of the most the whole face could add
 * to each integral, an area of its size, and for the volume and the moment that area as far from the origin as the
 * face reaches, once and twice over. What a piece itself adds is no measure: along an edge that runs where u does not
 * change it is rounding alone.
 */
private fun Face.agreed(): Integrals {
    val area = bounds.size.let { it dot it }
    val reach = maxOf(bounds.min.length, bounds.max.length)
    return Integrals(area * reach, area, Vec3(1.0, 1.0, 1.0) * (area * reach * reach)) * AGREED
}

/**
 * The integral of [f] from [a] to [b] by the first nested pair of [check] whose two rules agree, as nearly as the check
 * asks: two rules only agree where they have converged, and no nearer than their own sums are rounded, which are far
 * larger than the face where the surface's parameters are counted from far off. A pair's Kronrod rule reads every node
 * of its Gauss rule and adds its own between them, so the check costs no point twice. Where none agrees, as across a
 * place where [f] is not smooth or along a piece that winds far round its surface, each half is integrated so, to
 * [halvings] deep, and there the finest Kronrod rule stands. Stops where the work is wanted no more ([stillWanted]).
 */
private fun settled(a: Double, b: Double, check: Check, halvings: Int = HALVINGS, f: Integrand): Integrals {
    // Halved within halved pieces, a measure across a face at each point along an edge can run long: work dropped stops.
    stillWanted()
    MeasureWork.pieces++
    val scratch = nestedScratch.get()
    val sums = scratch.take()
    val settled = try {
        if (halvings == 0) {
            sums.of(a, b, check.rules.last(), f).fine
        } else {
            check.rules.firstOrNull { sums.of(a, b, it, f).agree(check) }?.let { sums.fine }
        }
    } finally {
        scratch.give()
    }
    return settled ?: ((a + b) / 2).let { settled(a, it, check, halvings - 1, f) + settled(it, b, check, halvings - 1, f) }
}

/**
 * The [NestedSums] a thread sums pieces in, one to each depth: an integrand asked at a point of a piece may settle
 * pieces of its own, as the sum across a patch at each point along an edge does, and each runs within the one asking.
 */
private class NestedScratch {
    private val made = ArrayList<NestedSums>()
    private var depth = 0

    fun take(): NestedSums = (made.getOrNull(depth) ?: NestedSums().also { made += it }).also { depth++ }

    fun give() {
        depth--
    }
}

private val nestedScratch = perThread { NestedScratch() }

/**
 * How an integral is checked: by nested pairs of [rules], finer one after another, the Gauss and Kronrod rule of each
 * coming within [agreed] of each other, or within the [share] of the sizes of what the Kronrod rule summed.
 */
private class Check(val agreed: Integrals, val share: Double = AGREED, val rules: List<Nested> = listOf(KRONROD_15))

/**
 * A Gauss rule and the Kronrod rule that extends it, positive half, the centre first: the Kronrod rule's [nodes] and
 * [kronrod] weights, and the Gauss rule's [gauss] weights at the same nodes, nothing at the nodes the Kronrod rule adds.
 */
private class Nested(val nodes: DoubleArray, val kronrod: DoubleArray, val gauss: DoubleArray)

/**
 * What one nested pair sums over a piece: the Kronrod rule's sum ([fine]), the Gauss rule's from the same
 * points, and the sizes of what the Kronrod rule summed ([NestedScratch]).
 */
private class NestedSums {
    private val fineSum = Adding()
    private val coarseSum = Adding()
    private val sizeSum = Adding()
    private val above = AtPoint()
    private val below = AtPoint()
    private var half = 0.0

    val fine: Integrals get() = fineSum.times(half)

    /** Sums [f] from [a] to [b] by both rules of [rule]. */
    fun of(a: Double, b: Double, rule: Nested, f: Integrand): NestedSums {
        half = (b - a) / 2
        val mid = (a + b) / 2
        fineSum.clear()
        coarseSum.clear()
        sizeSum.clear()
        f.into(mid, above)
        fineSum.add(above, rule.kronrod[0])
        coarseSum.add(above, rule.gauss[0])
        sizeSum.addSizes(above, rule.kronrod[0])
        for (node in 1 until rule.nodes.size) {
            val x = rule.nodes[node]
            f.into(mid + half * x, above)
            f.into(mid - half * x, below)
            fineSum.add(above, below, rule.kronrod[node])
            if (rule.gauss[node] != 0.0) coarseSum.add(above, below, rule.gauss[node])
            sizeSum.addSizes(above, below, rule.kronrod[node])
        }
        MeasureWork.points += 2L * rule.nodes.size - 1
        return this
    }

    /**
     * Whether the two rules agree as nearly as [check] asks ([Integrals.agrees]).
     */
    fun agree(check: Check): Boolean = coarseSum.times(half).agrees(fine, sizeSum.times(abs(half)), check.agreed, check.share)
}

/** What working out mass properties has done since the kernel was loaded: what a test counts that work by. */
internal object MeasureWork {
    var disks: Long = 0L
    var borrowed: Long = 0L
    var sharedAcross: Long = 0L
    var closureTangents: Long = 0L

    /** Points evaluated along and across, including the midpoint of each straight strip. */
    var points: Long = 0L

    /** The pieces summed, each asking first whether the work is still wanted. */
    var pieces: Long = 0L
}

private const val OFFSET_EDGE_FIT = 10 * LOOSEST_FIT

/** A face comes to a side of its patch's parameters where it reaches this share of their span from it. */
private const val APEX_REACH = 1e-6

/** Two rules this near, as a share of what a face could add, have converged: rounding alone leaves them a thousandth of this apart. */
internal const val AGREED = 1e-12

/**
 * A Gauss rule and its Kronrod rule this near leave the Kronrod rule within about a ten-thousandth of that where what
 * they sum has every derivative, as within one piece of a patch: the 15-point Kronrod rule converges with the degree it
 * sums exactly, 22, the 7-point Gauss rule with 13, so the one is out by about the 23/14th power of what the other is.
 */
private const val HALF_AGREED = 1e-6

/** As many times as a piece is halved before its integral is taken as it is. */
private const val HALVINGS = 6

/** A point this near a line between two pieces of a patch, as a share of the patch's span, is on it: its parameters are rounded so. */
private const val ON_BREAK = 1e-9

internal const val SPACE_DIMENSIONS = 3.0
private const val CONTACT_PIECES_PER_TURN = 64.0
private const val MAX_PIECE_ANGLE = PI / 4.0

/** How near, as a share of a coedge's span, a break lies to where its edge passes a closing to be taken as the closing. */
private const val MEETING = 1e-9

/** Points of each edge a face's boundary is sampled at to count how it runs round its surface. */
private const val TUBE_SAMPLES = 8

/** The middle of [shell]'s combined bounds, worked out in one pass with no intermediate boxes made. */
private fun shellMiddle(shell: List<Face>): Vec3 {
    val first = shell.first().bounds
    var minX = first.minX
    var minY = first.minY
    var minZ = first.minZ
    var maxX = first.maxX
    var maxY = first.maxY
    var maxZ = first.maxZ
    for (i in 1 until shell.size) {
        val b = shell[i].bounds
        if (b.minX < minX) minX = b.minX
        if (b.minY < minY) minY = b.minY
        if (b.minZ < minZ) minZ = b.minZ
        if (b.maxX > maxX) maxX = b.maxX
        if (b.maxY > maxY) maxY = b.maxY
        if (b.maxZ > maxZ) maxZ = b.maxZ
    }
    return Vec3((minX + maxX) / 2.0, (minY + maxY) / 2.0, (minZ + maxZ) / 2.0)
}

/**
 * The integral of [f] from [from] to [to] by [rule], in pieces of at most [MAX_PIECE_ANGLE]: a torus's tube angle or a
 * sphere's latitude can run most of a turn, further than one rule integrates their sines and cosines exactly.
 */
private fun acrossFrom(from: Double, to: Double, rule: List<Pair<Double, Double>>, f: Integrand): Integrals {
    val pieces = max(1, ceil(abs(to - from) / MAX_PIECE_ANGLE).toInt())
    val step = (to - from) / pieces
    val half = step * 0.5
    val scratch = gaussScratch.get()
    val frame = scratch.take()
    return try {
        frame.total.clear()
        for (k in 0 until pieces) {
            frame.total.add(nodeSum(from + step * k, from + step * (k + 1), rule, f, frame.nodes, frame.above, frame.below), half)
        }
        frame.total.integrals
    } finally {
        scratch.give()
    }
}

/** The integral of [f] from [a] to [b] by the symmetric Gauss–Legendre [rule]. */
private fun gauss(a: Double, b: Double, rule: List<Pair<Double, Double>>, f: Integrand): Integrals {
    val half = (b - a) * 0.5
    val scratch = gaussScratch.get()
    val frame = scratch.take()
    return try {
        nodeSum(a, b, rule, f, frame.nodes, frame.above, frame.below).times(half)
    } finally {
        scratch.give()
    }
}

private class GaussFrame {
    val total = Adding()
    val nodes = Adding()
    val above = AtPoint()
    val below = AtPoint()
}

private class GaussScratch {
    private val made = ArrayList<GaussFrame>()
    private var depth = 0

    fun take(): GaussFrame = (made.getOrNull(depth) ?: GaussFrame().also { made += it }).also { depth++ }

    fun give() {
        depth--
    }
}

private val gaussScratch = perThread { GaussScratch() }

/** What [gauss] sums at the nodes of [rule], weighed, before it is scaled to the piece from [a] to [b]. */
private fun nodeSum(
    a: Double,
    b: Double,
    rule: List<Pair<Double, Double>>,
    f: Integrand,
    sum: Adding = Adding(),
    above: AtPoint = AtPoint(),
    below: AtPoint = AtPoint(),
): Adding {
    val half = (b - a) * 0.5
    val mid = (a + b) * 0.5
    sum.clear()
    for (node in rule.indices) {
        val pair = rule[node]
        val x = pair.first
        val w = pair.second
        f.into(mid + half * x, above)
        f.into(mid - half * x, below)
        sum.add(above, below, w)
    }
    MeasureWork.points += 2L * rule.size
    return sum
}

/** An integrand along one parameter, asked with the number itself: a function type boxed every parameter it was asked at. */
private fun interface Integrand {
    operator fun invoke(t: Double): Integrals

    /** What it gives at [t], written into [point]. */
    fun into(t: Double, point: AtPoint) = point.set(invoke(t))
}

/** What an [Integrand] gives at one point, number by number, written in place by the rule that sums it. */
private class AtPoint {
    var volume = 0.0
    var area = 0.0
    var mx = 0.0
    var my = 0.0
    var mz = 0.0
    var sx = 0.0
    var sy = 0.0
    var sz = 0.0
    var sweep = 0.0
    var nx = 0.0
    var ny = 0.0
    var nz = 0.0

    fun set(integrals: Integrals) {
        volume = integrals.volume
        area = integrals.area
        mx = integrals.moment.x
        my = integrals.moment.y
        mz = integrals.moment.z
        sx = integrals.surfaceMoment.x
        sy = integrals.surfaceMoment.y
        sz = integrals.surfaceMoment.z
        sweep = integrals.sweep
        nx = integrals.facing.x
        ny = integrals.facing.y
        nz = integrals.facing.z
    }

    val integrals: Integrals get() = Integrals(volume, area, Vec3(mx, my, mz), Vec3(sx, sy, sz), sweep, Vec3(nx, ny, nz))
}

/**
 * Where along a piece a parameter is on its face's surface: u runs with it and v is [held] there, or the other way
 * round ([runsU]). Asked with the number itself, as an [Integrand] is, for both parameters as numbers.
 */
private class ParametersAt private constructor(val runsU: Boolean, val held: Double) {
    companion object {
        /** u running, v held at [v]. */
        fun alongU(v: Double) = ParametersAt(true, v)

        /** v running, u held at [u]. */
        fun alongV(u: Double) = ParametersAt(false, u)
    }
}

/**
 * A sum of integrals added to in place, a rule's nodes one pair after another: every number as [Integrals.plus] and
 * [Integrals.times] work it out, in the same order, so the same sum to the last bit, without the three sums and their
 * six vectors each pair of nodes made on the way, a third of what a collision search's volumes left behind them.
 */
private class Adding {
    private var volume = 0.0
    private var area = 0.0
    private var mx = 0.0
    private var my = 0.0
    private var mz = 0.0
    private var sx = 0.0
    private var sy = 0.0
    private var sz = 0.0
    private var sweep = 0.0
    private var nx = 0.0
    private var ny = 0.0
    private var nz = 0.0

    /** Adds [above] and [below] weighed by [w]: the sum + (above + below) * w. */
    fun add(above: AtPoint, below: AtPoint, w: Double) {
        volume += (above.volume + below.volume) * w
        area += (above.area + below.area) * w
        mx += (above.mx + below.mx) * w
        my += (above.my + below.my) * w
        mz += (above.mz + below.mz) * w
        sx += (above.sx + below.sx) * w
        sy += (above.sy + below.sy) * w
        sz += (above.sz + below.sz) * w
        sweep += (above.sweep + below.sweep) * w
        nx += (above.nx + below.nx) * w
        ny += (above.ny + below.ny) * w
        nz += (above.nz + below.nz) * w
    }

    /** Adds the sizes of [above] and [below] weighed by [w]: the sizes + (above.sizes + below.sizes) * w. */
    fun addSizes(above: AtPoint, below: AtPoint, w: Double) {
        volume += (abs(above.volume) + abs(below.volume)) * w
        area += (abs(above.area) + abs(below.area)) * w
        mx += (abs(above.mx) + abs(below.mx)) * w
        my += (abs(above.my) + abs(below.my)) * w
        mz += (abs(above.mz) + abs(below.mz)) * w
    }

    /** Adds [point] weighed by [w]: the sum + point * w. */
    fun add(point: AtPoint, w: Double) {
        volume += point.volume * w
        area += point.area * w
        mx += point.mx * w
        my += point.my * w
        mz += point.mz * w
        sx += point.sx * w
        sy += point.sy * w
        sz += point.sz * w
        sweep += point.sweep * w
        nx += point.nx * w
        ny += point.ny * w
        nz += point.nz * w
    }

    /** Adds the sizes of [point] weighed by [w]. */
    fun addSizes(point: AtPoint, w: Double) {
        volume += abs(point.volume) * w
        area += abs(point.area) * w
        mx += abs(point.mx) * w
        my += abs(point.my) * w
        mz += abs(point.mz) * w
    }

    /** Sets the sum to nothing, as one made anew. */
    fun clear() {
        volume = 0.0
        area = 0.0
        mx = 0.0
        my = 0.0
        mz = 0.0
        sx = 0.0
        sy = 0.0
        sz = 0.0
        sweep = 0.0
        nx = 0.0
        ny = 0.0
        nz = 0.0
    }

    /** Adds [integrals]: the sum + integrals, as [Integrals.plus] works each number out. */
    fun add(integrals: Integrals) {
        volume += integrals.volume
        area += integrals.area
        mx += integrals.moment.x
        my += integrals.moment.y
        mz += integrals.moment.z
        sx += integrals.surfaceMoment.x
        sy += integrals.surfaceMoment.y
        sz += integrals.surfaceMoment.z
        sweep += integrals.sweep
        nx += integrals.facing.x
        ny += integrals.facing.y
        nz += integrals.facing.z
    }

    /** Adds what [other] sums times [factor]: the sum + other.times(factor). */
    fun add(other: Adding, factor: Double) {
        volume += other.volume * factor
        area += other.area * factor
        mx += other.mx * factor
        my += other.my * factor
        mz += other.mz * factor
        sx += other.sx * factor
        sy += other.sy * factor
        sz += other.sz * factor
        sweep += other.sweep * factor
        nx += other.nx * factor
        ny += other.ny * factor
        nz += other.nz * factor
    }

    /** What is summed. */
    val integrals: Integrals get() = Integrals(volume, area, Vec3(mx, my, mz), Vec3(sx, sy, sz), sweep, Vec3(nx, ny, nz))

    /** What is summed, times [factor]. */
    fun times(factor: Double) = Integrals(
        volume * factor,
        area * factor,
        Vec3(mx * factor, my * factor, mz * factor),
        Vec3(sx * factor, sy * factor, sz * factor),
        sweep * factor,
        Vec3(nx * factor, ny * factor, nz * factor),
    )
}

/** The node and weight of the 2-point rule, positive half: exact for polynomials up to degree three. */
private val TWO_POINT = listOf(0.5773502691896258 to 1.0)

/** Nodes and weights of the 4-point rule, positive half. */
internal val FOUR_POINT = listOf(0.3399810435848563 to 0.6521451548625461, 0.8611363115940526 to 0.3478548451374538)

/** Nodes and weights of the 6-point rule, positive half. */
private val SIX_POINT = listOf(
    0.2386191860831969 to 0.4679139345726910,
    0.6612093864662645 to 0.3607615730481386,
    0.9324695142031521 to 0.1713244923791704,
)

/** Nodes and weights of the 8-point rule, positive half. */
internal val EIGHT_POINT = listOf(
    0.1834346424956498 to 0.3626837833783620,
    0.5255324099163290 to 0.3137066458778873,
    0.7966664774136267 to 0.2223810344533745,
    0.9602898564975363 to 0.1012285362903763,
)

/** Nodes and weights of the 16-point rule, positive half. */
private val SIXTEEN_POINT = listOf(
    0.0950125098376374 to 0.1894506104550685,
    0.2816035507792589 to 0.1826034150449236,
    0.4580167776572274 to 0.1691565193950025,
    0.6178762444026438 to 0.1495959888165767,
    0.7554044083550030 to 0.1246289712555339,
    0.8656312023878318 to 0.0951585116824928,
    0.9445750230732326 to 0.0622535239386479,
    0.9894009349916499 to 0.0271524594117541,
)

/** The rules by how many points each takes: one of n points is exact for polynomials of degree 2n - 1. */
private val EXACT_RULES = listOf(2 to TWO_POINT, 4 to FOUR_POINT, 6 to SIX_POINT, 8 to EIGHT_POINT, 16 to SIXTEEN_POINT)

/** The 3-point Gauss rule within the 7-point Kronrod rule: the Kronrod rule sums polynomials up to degree 11 exactly. */
private val KRONROD_7 = Nested(
    doubleArrayOf(0.0, 0.4342437493468026, 0.7745966692414834, 0.9604912687080203),
    doubleArrayOf(0.4509165386584741, 0.4013974147759622, 0.2684880898683334, 0.1046562260264673),
    doubleArrayOf(0.8888888888888889, 0.0, 0.5555555555555556, 0.0),
)

/** The 7-point Gauss rule within the 15-point Kronrod rule: the Kronrod rule sums polynomials up to degree 22 exactly. */
private val KRONROD_15 = Nested(
    doubleArrayOf(
        0.0,
        0.2077849550078985,
        0.4058451513773972,
        0.5860872354676911,
        0.7415311855993945,
        0.8648644233597691,
        0.9491079123427585,
        0.9914553711208126,
    ),
    doubleArrayOf(
        0.2094821410847278,
        0.2044329400752989,
        0.1903505780647854,
        0.1690047266392679,
        0.1406532597155259,
        0.1047900103222502,
        0.0630920926299786,
        0.0229353220105292,
    ),
    doubleArrayOf(
        0.4179591836734694,
        0.0,
        0.3818300505051189,
        0.0,
        0.2797053914892767,
        0.0,
        0.1294849661688697,
        0.0,
    ),
)

/** The check across a piece of a patch with weights: by what the rules summed alone, which is no smaller than the piece adds. */
private val ACROSS = Check(Integrals.ZERO, HALF_AGREED)

// A spline crossing may lose its projection only in the reverse traversal on the second face.
internal fun Face.canFollow(coedge: Coedge): Boolean {
    val edge = coedge.edge
    val curve = edge.curve
    if (curve !is IntersectionCurve) return true
    if (curve.period == null && (edge.start < curve.knots.first() || edge.end > curve.knots.last())) return false
    val runs = curve.runs(coedge.startParameter, coedge.endParameter)
    return runs.isNotEmpty() && runs.all { run ->
        run.marks.increasing() && spans(run, curve).increasing()
    }
}

private fun List<Double>.increasing(): Boolean = size > 1 && (1..lastIndex).all { this[it] > this[it - 1] }
