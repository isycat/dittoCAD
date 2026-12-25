package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Ease
import dittocad.kernel.blend.EasedStretch
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Easing
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A sweep of sizes over the blends and shells of one convex prism, [HEIGHT] high on [points]: its uprights filleted,
 * its top rim then filleted or chamfered by a share of that radius, and the result shelled, closed all round, opened
 * at the top and opened through a side. Whether a size builds must not turn on its last digit: a probe of two sizes
 * hid 118 refusals of 312 (regression case 376). Each body's volume is held against a closed form where there is one, and
 * an open shell against a second route where that applies, so a sound body of the wrong shape is found as well as a
 * refusal. The sweep's size is its count of cases, [tried], which its lists of sizes fix; nothing in it is timed.
 */
class MatrixSweep(private val shape: String, private val points: List<Vec2>) {
    /** One case that did not come out right: refused with [cause], or built with a volume its closed form does not give. */
    data class Finding(val family: String, val case: String, val wrong: Boolean, val cause: String)

    val findings = ArrayList<Finding>()

    /** The cases tried, and of them those held against a closed form or a second route. */
    var tried = 0
        private set
    var compared = 0
        private set

    private val next = { i: Int -> points[(i + 1) % points.size] }
    private val area = points.indices.sumOf { i -> points[i].x * next(i).y - next(i).x * points[i].y } / 2
    private val perimeter = points.indices.sumOf { i -> (next(i) - points[i]).length }

    /** The sum over the corners of the tangent of half the turn: what a rounding or an inset takes of each side, twice over. */
    private val tangents = points.indices.sumOf { i ->
        val (one, two) = (next(i) - points[i]) to (next((i + 1) % points.size) - next(i))
        tan(atan2(one.x * two.y - one.y * two.x, one.x * two.x + one.y * two.y) / 2)
    }

    /** How far the outline moves in before one of its sides is gone: beyond that its area is no longer [inset]'s. */
    private val deepest = points.indices.minOf { i ->
        val turn = { at: Int ->
            val (one, two) = (next(at) - points[at]) to (next((at + 1) % points.size) - next(at))
            tan(atan2(one.x * two.y - one.y * two.x, one.x * two.x + one.y * two.y) / 2)
        }
        (next(i) - points[i]).length / (turn(i) + turn((i + points.size - 1) % points.size))
    }

    private val body: Body = Solids.extrude(Profile.polygon(points), Frame.WORLD, HEIGHT, "p").orThrow()

    /** A blend of a rim: the [radius] of the uprights it runs round, and its [size], a fillet's radius where [round]. */
    private data class Rim(val radius: Double, val round: Boolean, val size: Double) {
        val blend: String get() = if (round) "rim fillet" else "rim chamfer"
    }

    /** An outline by its area and the length round it. */
    private data class Outline(val area: Double, val length: Double)

    /** The prism's outline moved in by [inset]. */
    private fun inset(inset: Double) = Outline(area - inset * perimeter + inset * inset * tangents, perimeter - 2 * inset * tangents)

    /**
     * The volume of a prism [height] high on [outline], its uprights filleted and its top rim blended as [rim] says,
     * by Pappus: the rim loses the blend's section along its straight runs and, round the corners, which turn a whole
     * turn in all, that section turned about the uprights' axes at its centroid's distance from them; a blend larger
     * than the uprights' radius by [rolledOn] or, a chamfer, by [eased].
     */
    private fun volume(outline: Outline, height: Double, rim: Rim): Double? {
        val (radius, round, size) = rim
        if (size > radius + EXACT) return if (round) rolledOn(outline, height, rim) else eased(height, rim)
        val section = if (round) size * size * (1 - PI / 4) else size * size / 2
        val fromWall = if (round) size * (5.0 / 6 - PI / 4) / (1 - PI / 4) else size / 3
        return (outline.area - radius * radius * (tangents - PI)) * height - (outline.length - 2 * radius * tangents) * section -
            2 * PI * (radius - fromWall) * section
    }

    /** Half the turn at each corner, the one at the end of side i by its index. */
    private val halfTurns = points.indices.map { i ->
        val (one, two) = (next(i) - points[i]) to (next((i + 1) % points.size) - next(i))
        atan2(one.x * two.y - one.y * two.x, one.x * two.x + one.y * two.y) / 2
    }

    /**
     * The volume of a prism [height] high on [outline] whose rim is filleted by more than its uprights' radius: the fillet
     * keeps its size up to each corner, and a ball of the uprights' radius rolls up every upright and on along the line
     * where the two fillets there meet. That ball rolled inside the prism with its rim filleted up to sharp corners fills
     * what is left, so it is the shape every ball centre keeps to, grown back by the radius: by Steiner's formula, from
     * that inner shape's volume, area and mean curvature. Grown so its floor's edges are rounded too, which is given back.
     */
    private fun rolledOn(outline: Outline, height: Double, rim: Rim): Double {
        val radius = rim.radius
        val inner = rim.size - radius
        val base = Outline(outline.area - radius * outline.length + radius * radius * tangents, outline.length - 2 * radius * tangents)
        val tall = height - 2 * radius
        val top = base.area - inner * base.length + inner * inner * tangents
        val volume = base.area * tall - filleted(base, inner)
        val band = base.length * inner * PI / 2 - 2 * tangents * inner * inner * (PI / 2 - 1)
        val area = base.area + top + base.length * (tall - inner) + band
        val seams = halfTurns.sumOf { half ->
            // The turn between the two fillets' faces where both have turned [up] from the sides towards the top.
            val turn = { up: Double -> cos(up).pow(2).let { acos(it * cos(2 * half) + 1 - it) } }
            inner * PI / 2 * simpson { t -> (t * PI / 2).let { turn(it) * hypot(sin(it) / cos(half), cos(it)) } }
        }
        val curvature = base.length * PI / 4 + (tall - inner) * PI + (if (inner > 0.0) band / (2 * inner) else 0.0) + seams / 2
        val grown = volume + area * radius + curvature * radius * radius + 4 * PI / 3 * radius * radius * radius
        val floor = listOf(0.0, radius).map { checkNotNull(volume(outline, height, Rim(radius, true, it))) }
        return grown + floor.first() - floor.last()
    }

    /** What a fillet of [size] up to sharp corners takes of the top of a prism on [outline]: by how far in it stands at each level. */
    private fun filleted(outline: Outline, size: Double): Double =
        outline.length * size * size * (1 - PI / 4) - tangents * size * size * size * (5.0 / 3 - PI / 2)

    private fun simpson(f: (Double) -> Double): Double = (0..PANELS).sumOf { k ->
        val weight = when {
            k == 0 || k == PANELS -> 1.0
            k % 2 == 1 -> 4.0
            else -> 2.0
        }
        weight * f(k.toDouble() / PANELS)
    } / PANELS / 3

    /** What a rim fillet of [size] and uprights of the smaller [radius] take at each corner beyond the fillet run up to the sharp corner. */
    fun takenAtEachCorner(radius: Double, size: Double): Double {
        val whole = Outline(area, perimeter)
        return (area * HEIGHT - filleted(whole, size) - rolledOn(whole, HEIGHT, Rim(radius, true, size))) / points.size
    }

    /** What is left straight of each side once its corners are rounded by [radius]. */
    private fun straights(radius: Double): List<Double> = points.indices.map { i ->
        (next(i) - points[i]).length - radius * (tan(halfTurns[(i + points.size - 1) % points.size]) + tan(halfTurns[i]))
    }

    /**
     * The volume of a prism [height] high on [outline] whose rim is chamfered by more than its uprights' radius. Round
     * each corner the blend is the one just as wide as the uprights' radius, by Pappus; along each side's straight run
     * it is the blend's own section, but for a stretch at each end over which its size eases down to the radius
     * ([easedTaken]), as long as the kernel's rule has it ([EasedStretch.lengthFor]), within 0.45 of the run and, at a
     * corner sharper than square, no steeper than the bisector draws away. Null where that is too short for the easing ([dittocad.kernel.blend.EasedCorner]).
     */
    private fun eased(height: Double, rim: Rim): Double? {
        val (radius, round, size) = rim
        val section = { s: Double -> if (round) s * s * (1 - PI / 4) else s * s / 2 }
        val fromWall = { s: Double -> if (round) s * (5.0 / 6 - PI / 4) / (1 - PI / 4) else s / 3 }
        // At a corner sharper than square the easing grows no faster than nine tenths of the bisector draws away from the side.
        val sides = straights(radius)
        // Round a corner both sides' easings are one length, as the shorter side has room for.
        val easing = { straight: Double, corner: Int ->
            EasedStretch.lengthFor(
                Ease(
                    size,
                    radius,
                    straight * SHARED,
                    STEEPEST / tan(halfTurns[corner]),
                    minOf(sides[corner], sides[(corner + 1) % sides.size]) * SHARED,
                ),
            )
        }
        val runs = sides.mapIndexed { i, straight ->
            Triple(straight, easing(straight, (i + points.size - 1) % points.size), easing(straight, i))
        }
        if (runs.any { (_, a, b) -> listOf(a, b).any { !Easing(size, radius, 0.0, it).keepsCirclesApart(1.0) } }) return null
        val removed = runs.sumOf { (straight, a, b) ->
            (straight - a - b) * section(size) + easedTaken(a, size, radius, round) + easedTaken(b, size, radius, round)
        } + 2 * PI * (radius - fromWall(radius)) * section(radius)
        return (area - radius * radius * (tangents - PI)) * height - removed
    }

    /** What walls [walls] thick leave of [rim] in the hollow: of the uprights' radius and of the rim's blend. */
    private fun left(rim: Rim, walls: Double): Rim = rim.copy(
        radius = maxOf(rim.radius - walls, 0.0),
        size = maxOf(if (rim.round) rim.size - walls else rim.size - walls * (2 - sqrt(2.0)), 0.0),
    )

    /** The hollow of a shell closed all round: the same shape on the outline moved in, with what the walls leave. */
    private fun hollow(rim: Rim, walls: Double): Double? {
        // The walls' inner face under an eased chamfer is no eased chamfer of what they leave: its stretches are as long.
        if (!rim.round && rim.size > rim.radius + EXACT) return null
        val inside = left(rim, walls)
        return if (walls + maxOf(inside.radius, inside.size) >= deepest) null else volume(inset(walls), HEIGHT - 2 * walls, inside)
    }

    /** The area of the outline moved in by [inset], its corners rounded by [corner] about centres that far further in. */
    private fun level(inset: Double, corner: Double): Double =
        inset(inset + corner).let { it.area + corner * it.length + PI * corner * corner }

    /**
     * The hollow of a shell opened at the top. Under a filleted rim, which runs smoothly into the top, the closed
     * hollow is carried straight up by its own flat top. Under a chamfered rim the top stays, and each level of the
     * hollow is the outline moved in by the walls, and above the chamfer's foot by as much again as it rises, its
     * corners sharp once that is more than the uprights' radius: a quadratic between those levels, by Simpson's rule.
     */
    private fun openHollow(rim: Rim, walls: Double): Double? {
        if (rim.round) {
            val inside = left(rim, walls)
            val top = level(walls + inside.size, maxOf(inside.radius - inside.size, 0.0))
            return hollow(rim, walls)?.let { it + walls * top }
        }
        val foot = HEIGHT - rim.size - walls * (sqrt(2.0) - 1)
        // Where the walls' inner faces under the chamfers meet below the top, nothing is left to open: no closed form.
        if (rim.size > rim.radius + EXACT || walls + (HEIGHT - foot) >= deepest) return null
        val slice = { z: Double ->
            val moved = walls + maxOf(0.0, z - foot)
            if (moved <= rim.radius) level(moved, rim.radius - moved) else level(moved, 0.0)
        }
        val levels = listOf(walls, foot, foot + rim.radius - walls, HEIGHT).filter { it in walls..HEIGHT }.distinct().sorted()
        return levels.zipWithNext().sumOf { (low, high) ->
            (high - low) / 6 * (slice(low) + 4 * slice((low + high) / 2) + slice(high))
        }
    }

    /**
     * An open shell by another route: the face pulled out, the longer body moved in whole, and that taken from the body.
     * None where the face takes the rounds that run into it out with it: the longer body's hollow then runs straight
     * through the opening, where a shell's is carried up to it by the outline of its own end.
     */
    private fun secondRoute(body: Body, walls: Double, face: FaceName): Double? = runCatching {
        val longer = Shells.moveFace(body, face, 3 * walls).orThrow()
        check(longer.faces.zip(body.faces).count { (now, was) -> now.surface != was.surface } == 1)
        checkedProperties(Booleans.subtract(body, Shells.offset(longer, -walls).orThrow()).orThrow()).volume
    }.getOrNull()

    private fun held(family: String, case: String, expected: Double?, made: Outcome<Body>): Body? {
        tried++
        val built = (made as? Outcome.Done)?.value
        if (built == null) {
            findings += Finding(family, case, false, causeOf((made as Outcome.Failed).failure.message))
            return null
        }
        val volume = runCatching { checkedProperties(built).volume }.getOrElse {
            findings += Finding(family, case, true, "the body fails its check: ${causeOf(it.message.orEmpty())}")
            return null
        }
        if (expected != null) {
            compared++
            if (abs(volume - expected) > CLOSE * maxOf(1.0, abs(expected))) {
                findings += Finding(family, case, true, "volume $volume, expected $expected")
            }
        }
        return built
    }

    /** A failure's message without its sizes and names, so that one cause reads the same in every case. */
    private fun causeOf(message: String): String =
        message.replace(Regex("""[a-z]\[[^ ]*"""), "<face>").replace(Regex("""\bp\.[a-z0-9.]+"""), "<face>")
            .replace(Regex("""-?\d+(\.\d+)?(E-?\d+)?( mm)?"""), "N").take(CAUSE_LENGTH)

    /**
     * Sweeps the uprights' [radii], for each the rim's blend by each of [shares] of it, a fillet and a chamfer, and for
     * each body walls of each of [walls], given the radius and the blend's size: closed, opened at the top, opened
     * through the side [side], where one is given; [closedAndTop] false leaves the first two to another run.
     */
    fun run(
        radii: List<Double>,
        shares: List<Double>,
        walls: (Double, Double) -> List<Double>,
        side: String? = "p.side1",
        closedAndTop: Boolean = true,
    ) {
        val uprights = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        val whole = Outline(area, perimeter)
        radii.forEach { radius ->
            val plain = volume(whole, HEIGHT, Rim(radius, true, 0.0))
            val column = held("uprights", "$shape r=$radius", plain, Blends.fillet(body, uprights, radius, "u")) ?: return@forEach
            val rims = shares.flatMap { share -> listOf(Rim(radius, true, radius * share), Rim(radius, false, radius * share)) }
            rims.forEach { rim -> blended(column, rim, walls(radius, rim.size), side, closedAndTop) }
        }
    }

    /** [column] with its top rim blended as [rim] says, held against its closed form, and its shells under each of [walls]. */
    private fun blended(column: Body, rim: Rim, walls: List<Double>, side: String?, closedAndTop: Boolean) {
        val edges = column.faceNamed(FaceName("p.top"))!!.edges
        val case = "$shape r=${rim.radius} ${rim.blend}=${rim.size}"
        val expected = volume(Outline(area, perimeter), HEIGHT, rim)
        val blend = if (rim.round) Blends.fillet(column, edges, rim.size, "r") else Blends.chamfer(column, edges, rim.size, "c")
        val made = held(if (rim.size == rim.radius) "${rim.blend}, equal" else rim.blend, case, expected, blend) ?: return
        walls.forEach { t -> Shelled(made, "$case t=$t", expected, rim).run(t, side, closedAndTop) }
    }

    /** The shells of [made], a body of volume [outside] blended as [rim] says. */
    private inner class Shelled(private val made: Body, private val case: String, private val outside: Double?, private val rim: Rim) {
        fun run(walls: Double, side: String?, closedAndTop: Boolean) {
            if (closedAndTop) closedAndTop(walls)
            side?.let(::FaceName)?.let { through ->
                held(
                    "${rim.blend}, shell open side",
                    case,
                    secondRoute(made, walls, through),
                    Shells.shell(made, walls, setOf(through), "s"),
                )
            }
        }

        private fun closedAndTop(walls: Double) {
            // Where the walls leave more of a chamfer than of the uprights, the corners' cones close to their points
            // inside the hollow: no closed form is held against that here.
            val fits = rim.size > rim.radius + EXACT || left(rim, walls).let { it.size <= it.radius + EXACT }
            val closed = hollow(rim, walls).takeIf { fits }
            held("${rim.blend}, shell closed", case, less(closed), Shells.shell(made, walls, emptySet(), "s"))
            val top = Shells.shell(made, walls, setOf(FaceName("p.top")), "s")
            held("${rim.blend}, shell open top", case, less(openHollow(rim, walls)), top)
        }

        private fun less(hollow: Double?): Double? = if (outside == null || hollow == null) null else outside - hollow
    }

    /** The findings as a table: by family and cause, how many were refused and how many came out wrong, with one case of each. */
    fun table(): List<String> = findings.groupBy { Triple(it.family, it.wrong, it.cause) }.entries
        .sortedByDescending { it.value.size }
        .map { (key, cases) ->
            "${if (key.second) "WRONG" else "refused"} ${cases.size} | ${key.first} | ${key.third} | e.g. ${cases.first().case}"
        }

    companion object {
        const val HEIGHT = 20.0

        /** How near a closed form a volume lies, as a share of it. */
        const val CLOSE = 1e-9
        private const val EXACT = 1e-12
        private const val CAUSE_LENGTH = 240

        /** The panels of Simpson's rule along an eased chamfer, and each way over an eased fillet's canal: its error is far under [CLOSE] of a volume. */
        private const val PANELS = 2000
        private const val CANAL_PANELS = 200

        /** The share of a run a stretch easing at one of its ends may take, another easing at its other. */
        private const val SHARED = 0.45
        private const val STEEPEST = 0.9

        /**
         * What a blend takes over a stretch [length] long along a straight edge between square faces as its size eases from
         * [from] to [to] by the smootherstep. A chamfer's section is a right triangle at every point. A fillet's balls sweep
         * a canal surface: each touches it on a circle leaning back along their centres' path, (p − c)·c' = −ρρ'. What it
         * takes is summed, by the divergence theorem with the field half the point's offset across the edge, over the canal
         * alone, which bounds it with the two faces, on which that field lies flat, and its two ends, square to the edge,
         * along which it lies too: half the offset, dotted with the normal into the blend, over the canal's area, by
         * Simpson's rule over each way. The canal is drawn from its definition here, not from the kernel's surface.
         */
        fun easedTaken(length: Double, from: Double, to: Double, round: Boolean): Double {
            val size = { u: Double -> (u / length).let { x -> from + (to - from) * x * x * x * (x * (x * 6 - 15) + 10) } }
            val rate = { u: Double -> (u / length).let { x -> (to - from) / length * 30 * x * x * (1 - x) * (1 - x) } }
            val simpson = { n: Int, f: (Double) -> Double ->
                (0..n).sumOf { k ->
                    f(k.toDouble() / n) * (
                        if (k == 0 || k == n) {
                            1.0
                        } else if (k % 2 == 1) {
                            4.0
                        } else {
                            2.0
                        }
                        )
                } / n / 3
            }
            if (!round) return length * simpson(PANELS) { x -> size(x * length).let { it * it / 2 } }
            // Across the edge: y in from the side, z down from the top; x along it. The balls' centres are (u, ρ, ρ).
            val point = { u: Double, w: Double ->
                val r = size(u)
                val velocity = doubleArrayOf(1.0, rate(u), rate(u))
                val speed = sqrt(velocity.sumOf { it * it })
                val tangent = velocity.map { it / speed }
                val lean = rate(u) / speed
                val square = { d: List<Double> -> d.indices.map { d[it] - tangent[it] * (d.indices.sumOf { k -> d[k] * tangent[k] }) } }
                val toTop = square(listOf(0.0, 0.0, -1.0)).let { v -> v.map { it / sqrt(v.sumOf { c -> c * c }) } }
                val toSide = square(listOf(0.0, -1.0, 0.0))
                val along = toSide.indices.sumOf { toSide[it] * toTop[it] }
                val across = toSide.indices.map { toSide[it] - toTop[it] * along }.let { v -> v.map { it / sqrt(v.sumOf { c -> c * c }) } }
                val turn = atan2(toSide.indices.sumOf { toSide[it] * across[it] }, along) * w
                val out = (0..2).map { -lean * tangent[it] + sqrt(1 - lean * lean) * (cos(turn) * toTop[it] + sin(turn) * across[it]) }
                listOf(u, r, r).indices.map { listOf(u, r, r)[it] + out[it] * r } to out
            }
            val step = 1e-5
            val taken = { u: Double, w: Double ->
                val (p, out) = point(u, w)
                val du = (0..2).map { (point(u + step, w).first[it] - point(u - step, w).first[it]) / (2 * step) }
                val dw = (0..2).map { (point(u, w + step).first[it] - point(u, w - step).first[it]) / (2 * step) }
                val area = sqrt(
                    (du[1] * dw[2] - du[2] * dw[1]).let { it * it } + (du[2] * dw[0] - du[0] * dw[2]).let { it * it } +
                        (du[0] * dw[1] - du[1] * dw[0]).let { it * it },
                )
                -(p[1] * out[1] + p[2] * out[2]) / 2 * area
            }
            return length * simpson(CANAL_PANELS) { x -> simpson(CANAL_PANELS) { w -> taken(x * length, w) } }
        }

        /** The prisms swept: square, blunt and sharp corners. */
        val SHAPES: Map<String, List<Vec2>> = mapOf(
            "block" to listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 30.0), Vec2(0.0, 30.0)),
            "hexagon" to (0 until 6).map { Vec2(20.0 * kotlin.math.cos(it * PI / 3), 20.0 * kotlin.math.sin(it * PI / 3)) },
            "parallelogram" to listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(60.0, 30.0), Vec2(20.0, 30.0)),
            "triangle" to listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0)),
        )

        /**
         * Walls for a body with uprights of [radius] and a rim blend of [size]: thinner than the blend, as thick, as
         * thick as the uprights' radius, and thicker.
         */
        fun walls(radius: Double, size: Double): List<Double> = listOf(size * 0.4, size, radius, radius + 0.7).distinct()
    }
}
