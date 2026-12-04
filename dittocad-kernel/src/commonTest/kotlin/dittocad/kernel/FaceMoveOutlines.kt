package dittocad.kernel

import dittocad.kernel.math.Vec2
import kotlin.math.abs
import kotlin.math.tan

/**
 * The outline of a prism's top face at any level when each of its walls leans by its own angle: in the face's plane each
 * wall's line moves out by the tangent of its lean for each unit of height, the weighted straight skeleton of the
 * outline with weights of both signs and zero. It answers, independently of the kernel, where the face's outline is,
 * what area it has, and at which levels its shape changes (an edge shrinks to nothing, a corner reaches another wall, the
 * face closes up), so a generated drag can be placed before, at and past each of those levels and its volume known
 * exactly where a closed form holds.
 *
 * [points] run counterclockwise; wall i runs from point i to point i + 1 and leans out by [leans] i radians (in for a
 * negative lean). Level 0 is the outline as drawn.
 */
class FaceMoveOutlines(val points: List<Vec2>, val leans: List<Double>) {
    private val count = points.size
    private val normals = points.indices.map { i ->
        val along = points[(i + 1) % count] - points[i]
        Vec2(along.y, -along.x) * (1 / along.length)
    }
    private val offsets = points.indices.map { i -> normals[i] dot points[i] }
    private val rates = leans.map(::tan)

    /** Whether no corner turns back: every wall's half-plane bounds the outline, so the outline is their intersection. */
    val convex: Boolean = points.indices.all { i ->
        (points[(i + 1) % count] - points[i]) cross (points[(i + 2) % count] - points[(i + 1) % count]) > 0.0
    }

    /** The corner between wall i - 1 and wall i at level [h]: where their two lines, each moved out, cross. */
    private fun corner(i: Int, h: Double): Vec2 =
        checkNotNull(crossing((i + count - 1) % count, i, h)) { "neighbouring walls are parallel" }

    /** Where the lines of walls [i] and [j], each moved out to level [h], cross; null where they are parallel. */
    private fun crossing(i: Int, j: Int, h: Double): Vec2? {
        val (a, b) = normals[i] to normals[j]
        val (ca, cb) = (offsets[i] + h * rates[i]) to (offsets[j] + h * rates[j])
        val det = a cross b
        return if (abs(det) <= SINGULAR) null else Vec2((ca * b.y - cb * a.y) / det, (a.x * cb - b.x * ca) / det)
    }

    /** The outline at level [h] with every wall still there: each corner where its two walls' lines cross. */
    fun corners(h: Double): List<Vec2> = points.indices.map { corner(it, h) }

    /**
     * The outline's area at level [h]: of the half-planes' intersection for a convex outline, which holds past every
     * change of shape; else of the corners as they stand, which holds up to the first change of shape.
     */
    fun area(h: Double): Double = shoelace(if (convex) clipped(h) else corners(h))

    /** The area swept from level [from] to level [to], signed as [to] - [from]: exact, as the area is quadratic between changes. */
    fun swept(from: Double, to: Double): Double {
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val cuts = (listOf(low, high) + changes().filter { it > low && it < high }).sorted()
        val total = cuts.zipWithNext().sumOf { (a, b) -> (b - a) / SIMPSON_SIXTHS * (area(a) + 4 * area((a + b) / 2) + area(b)) }
        return if (to >= from) total else -total
    }

    /**
     * The levels at which the outline changes shape, in order: where three walls' lines meet at one point (an edge
     * shrinks to nothing, or the face closes up), and for a corner that turns back, where it reaches a wall it is not
     * on. Each is linear in the level, so each is found exactly.
     */
    fun changes(): List<Double> {
        val triples = (0 until count).flatMap { i ->
            (i + 1 until count).flatMap { j -> (j + 1 until count).mapNotNull { k -> concurrent(i, j, k) } }
        }
        val reaching = if (convex) {
            emptyList()
        } else {
            points.indices.filter(::turnsBack).flatMap { i ->
                points.indices.filter { k -> k != i && k != (i + count - 1) % count }.mapNotNull { k -> reaches(i, k) }
            }
        }
        return (triples + reaching).sorted().fold(emptyList()) { kept, level ->
            if (kept.isNotEmpty() && level - kept.last() <= EVENT_APART * maxOf(1.0, abs(level))) kept else kept + level
        }
    }

    /** The first change of shape above level [h] going up ([up]) or below it going down. */
    fun nextChange(h: Double, up: Boolean): Double? =
        changes().filter { if (up) it > h + EVENT_APART else it < h - EVENT_APART }.let { if (up) it.minOrNull() else it.maxOrNull() }

    /**
     * The level at which the face closes up going up from [h]: where its area comes to nothing, so past it there is no
     * face. For an outline that turns back, only its first change of shape is read, past which [area] no longer holds.
     */
    fun closing(h: Double, up: Boolean): Double? {
        val levels = changes().filter { if (up) it > h else it < h }.let { if (up) it.sorted() else it.sortedDescending() }
        val read = if (convex) levels else levels.take(1)
        return read.firstOrNull { area(it) <= EVENT_APART * maxOf(1.0, abs(it)) * points.maxOf { p -> p.length } }
    }

    private fun turnsBack(i: Int): Boolean = (points[i] - points[(i + count - 1) % count]) cross (points[(i + 1) % count] - points[i]) < 0.0

    /** The level at which the three walls' lines meet at a point: the outline's corners on them meet there. */
    private fun concurrent(i: Int, j: Int, k: Int): Double? {
        val rows = listOf(i, j, k).map { w -> Triple(normals[w], rates[w], offsets[w]) }
        // n·x - h·t = c for the three walls, solved for h by Cramer's rule.
        val det = det3(rows.map { (n, t, _) -> listOf(n.x, n.y, -t) })
        if (abs(det) <= SINGULAR) return null
        return det3(rows.map { (n, _, c) -> listOf(n.x, n.y, c) }) / det
    }

    /** The level at which corner [i] reaches wall [k]'s line inside wall [k]'s length at that level. */
    private fun reaches(i: Int, k: Int): Double? {
        val (at0, at1) = corner(i, 0.0) to corner(i, 1.0)
        val rate = (normals[k] dot (at1 - at0)) - rates[k]
        if (abs(rate) <= SINGULAR) return null
        val h = (offsets[k] - (normals[k] dot at0)) / rate
        val (a, b) = corner(k, h) to corner((k + 1) % count, h)
        val along = (corner(i, h) - a) dot (b - a)
        return h.takeIf { along > 0.0 && along < (b - a) dot (b - a) }
    }

    /** The outline at level [h] as the intersection of every wall's half-plane, cut from a square that holds it. */
    private fun clipped(h: Double): List<Vec2> {
        // Every corner of the intersection is where two walls' lines cross, so the furthest crossing bounds it.
        val reach =
            points.indices.flatMap { i -> points.indices.filter { it != i }.mapNotNull { j -> crossing(i, j, h)?.length } }.max() + 1.0
        val square = listOf(Vec2(-reach, -reach), Vec2(reach, -reach), Vec2(reach, reach), Vec2(-reach, reach))
        return points.indices.fold(square) { kept, w -> clip(kept, normals[w], offsets[w] + h * rates[w]) }
    }

    private companion object {
        /** Simpson's rule: the integral of a quadratic over a span is the span over six times this weighted sum. */
        const val SIMPSON_SIXTHS = 6.0

        /** A determinant below this is two walls parallel: their lines never meet. */
        const val SINGULAR = 1e-12

        /** Levels closer than this are the same change of shape. */
        const val EVENT_APART = 1e-9

        fun det3(m: List<List<Double>>): Double = m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) -
            m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) +
            m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0])

        /** The part of [polygon] where n·x ≤ c. */
        fun clip(polygon: List<Vec2>, n: Vec2, c: Double): List<Vec2> = polygon.indices.flatMap { i ->
            val (p, q) = polygon[i] to polygon[(i + 1) % polygon.size]
            val (dp, dq) = ((n dot p) - c) to ((n dot q) - c)
            listOfNotNull(p.takeIf { dp <= 0.0 }, (p + (q - p) * (dp / (dp - dq))).takeIf { (dp < 0.0) != (dq < 0.0) && dp != dq })
        }

        fun shoelace(polygon: List<Vec2>): Double =
            if (polygon.size < 3) 0.0 else polygon.indices.sumOf { i -> polygon[i] cross polygon[(i + 1) % polygon.size] } / 2
    }
}
