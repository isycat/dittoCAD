package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A sweep of sizes over the blends and shells of one convex prism, [HEIGHT] high on [points]: its uprights filleted,
 * its top rim then filleted or chamfered by a share of that radius, and the result shelled, closed all round, opened
 * at the top and opened through a side. Whether a size builds must not turn on its last digit: a probe of two sizes
 * hid 118 refusals of 312 (owner report 376). Each body's volume is held against a closed form where there is one, and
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

    /** Half the angle inside each corner. */
    private val halves = points.indices.map { i ->
        val (one, two) = (next(i) - points[i]) to (next((i + 1) % points.size) - next(i))
        (PI - atan2(one.x * two.y - one.y * two.x, one.x * two.x + one.y * two.y)) / 2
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
     * turn in all, that section turned about the uprights' axes at its centroid's distance from them. Null where the
     * blend is larger than the uprights' radius.
     */
    private fun volume(outline: Outline, height: Double, rim: Rim): Double? {
        val (radius, round, size) = rim
        if (size > radius + EXACT) return mitred(outline, height, rim)
        val section = if (round) size * size * (1 - PI / 4) else size * size / 2
        val fromWall = if (round) size * (5.0 / 6 - PI / 4) / (1 - PI / 4) else size / 3
        return (outline.area - radius * radius * (tangents - PI)) * height - (outline.length - 2 * radius * tangents) * section -
            2 * PI * (radius - fromWall) * section
    }

    /**
     * What the sharp outline, moved in until its sides lie [from] off the uprights' axes, keeps beyond a rounding of
     * [radius] about them: at each corner the point between its two sides and the rounding's arc, nothing once the
     * sides have moved in past where the arc crosses the corner's middle line.
     */
    private fun beyond(from: Double, radius: Double): Double = halves.sumOf { half ->
        val reach = if (radius <= 0.0) 0.0 else (PI / 2 - half) - acos((from / radius).coerceIn(-1.0, 1.0))
        if (reach <= 0.0) 0.0 else radius * (from / sin(half)) * sin(reach) - reach * radius * radius
    }

    /**
     * The volume of a prism [height] high on [outline] whose rim is blended by more than its uprights' radius: the
     * straight blends run on past each corner and meet in a mitre, so each level under the top is the sharp outline
     * moved in by the blend's depth there, cut to the rounded column. What the blend takes at a level is summed by
     * Simpson's rule, a fillet's over the angle its section turns through, where it is smooth. Null where the blend
     * is deeper than the outline can move in.
     */
    private fun mitred(outline: Outline, height: Double, rim: Rim): Double? {
        val (radius, round, size) = rim
        if (size >= deepest) return null
        val taken = { moved: Double ->
            moved * outline.length - moved * moved * tangents - radius * radius * (tangents - PI) + beyond(radius - moved, radius)
        }
        // A fillet's section at the angle t: moved in `size (1 - sin t)` at the depth `size (1 - cos t)`.
        val slice = { t: Double -> if (round) taken(size * (1 - sin(t))) * size * sin(t) else taken(size * (1 - t)) * size }
        val end = if (round) PI / 2 else 1.0
        val weight = { k: Int ->
            when {
                k == 0 || k == PANELS -> 1.0
                k % 2 == 1 -> 4.0
                else -> 2.0
            }
        }
        val sum = (0..PANELS).sumOf { k -> slice(end * k / PANELS) * weight(k) }
        return (outline.area - radius * radius * (tangents - PI)) * height - sum * end / PANELS / 3
    }

    /** What walls [walls] thick leave of [rim] in the hollow: of the uprights' radius and of the rim's blend. */
    private fun left(rim: Rim, walls: Double): Rim = rim.copy(
        radius = maxOf(rim.radius - walls, 0.0),
        size = maxOf(if (rim.round) rim.size - walls else rim.size - walls * (2 - sqrt(2.0)), 0.0),
    )

    /** The hollow of a shell closed all round: the same shape on the outline moved in, with what the walls leave. */
    private fun hollow(rim: Rim, walls: Double): Double? {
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
            // The hollow's flat top: under a mitred rim the sharp outline moved in, else its corners rounded by what is left.
            val mitred = inside.size > inside.radius + EXACT
            val top = if (mitred) inset(walls + inside.size).area else level(walls + inside.size, inside.radius - inside.size)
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
     * through the side [side].
     */
    fun run(radii: List<Double>, shares: List<Double>, walls: (Double, Double) -> List<Double>, side: String = "p.side1") {
        val uprights = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        val whole = Outline(area, perimeter)
        radii.forEach { radius ->
            val plain = volume(whole, HEIGHT, Rim(radius, true, 0.0))
            val column = held("uprights", "$shape r=$radius", plain, Blends.fillet(body, uprights, radius, "u")) ?: return@forEach
            val rims = shares.flatMap { share -> listOf(Rim(radius, true, radius * share), Rim(radius, false, radius * share)) }
            rims.forEach { rim -> blended(column, rim, walls(radius, rim.size), side) }
        }
    }

    /** [column] with its top rim blended as [rim] says, held against its closed form, and its shells under each of [walls]. */
    private fun blended(column: Body, rim: Rim, walls: List<Double>, side: String) {
        val edges = column.faceNamed(FaceName("p.top"))!!.edges
        val case = "$shape r=${rim.radius} ${rim.blend}=${rim.size}"
        val expected = volume(Outline(area, perimeter), HEIGHT, rim)
        val blend = if (rim.round) Blends.fillet(column, edges, rim.size, "r") else Blends.chamfer(column, edges, rim.size, "c")
        val made = held(if (rim.size == rim.radius) "${rim.blend}, equal" else rim.blend, case, expected, blend) ?: return
        walls.forEach { t -> Shelled(made, "$case t=$t", expected, rim).run(t, side) }
    }

    /** The shells of [made], a body of volume [outside] blended as [rim] says. */
    private inner class Shelled(private val made: Body, private val case: String, private val outside: Double?, private val rim: Rim) {
        fun run(walls: Double, side: String) {
            // Where the walls leave more of a chamfer than of the uprights, the corners' cones close to their points
            // inside the hollow: no closed form is held against that here.
            val fits = rim.size > rim.radius + EXACT || left(rim, walls).let { it.size <= it.radius + EXACT }
            val closed = hollow(rim, walls).takeIf { fits }
            held("${rim.blend}, shell closed", case, less(closed), Shells.shell(made, walls, emptySet(), "s"))
            val top = Shells.shell(made, walls, setOf(FaceName("p.top")), "s")
            held("${rim.blend}, shell open top", case, less(openHollow(rim, walls)), top)
            val through = FaceName(side)
            held("${rim.blend}, shell open side", case, secondRoute(made, walls, through), Shells.shell(made, walls, setOf(through), "s"))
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

        /** The panels of Simpson's rule over a blend's depth: its error is far under [CLOSE] of a volume. */
        private const val PANELS = 2000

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
