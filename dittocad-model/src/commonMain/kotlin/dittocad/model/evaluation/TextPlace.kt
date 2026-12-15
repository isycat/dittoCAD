package dittocad.model.evaluation

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Where a text of a sketch is written, as solved: its anchor, its capitals' height and its turn, in radians. */
data class TextPlace(val anchor: Vec2, val height: Double, val angle: Double)

/** A piece of a letter's outline, in font units: a line to [end], or a quadratic curve through [control] to it. */
private class Piece(val end: Vec2, val control: Vec2? = null)

/** A letter's contour in font units: where it starts and its pieces round, back to its start. */
private class Contour(val start: Vec2, val pieces: List<Piece>) {
    /** Twice its area, as its points and controls bound it: negative for a clockwise contour, a letter's outside. */
    val area: Double = (listOf(start) + pieces.flatMap { listOfNotNull(it.control, it.end) }).let { ring ->
        ring.indices.sumOf { i -> ring[i].x * ring[(i + 1) % ring.size].y - ring[(i + 1) % ring.size].x * ring[i].y }
    }

    /** Whether [point] is inside it, by its points and controls. */
    fun holds(point: Vec2): Boolean {
        val ring = listOf(start) + pieces.flatMap { listOfNotNull(it.control, it.end) }
        var inside = false
        for (i in ring.indices) {
            val (a, b) = ring[i] to ring[(i + 1) % ring.size]
            if ((a.y > point.y) != (b.y > point.y) && point.x < a.x + (point.y - a.y) / (b.y - a.y) * (b.x - a.x)) inside = !inside
        }
        return inside
    }
}

private val parsed = LinkedHashMap<String, List<Contour>>()

/** The contours of [character], parsed once, or none for a character the letters lack or that draws nothing. */
private fun contoursOf(character: String): List<Contour> = parsed.getOrPut(character) {
    val words = TextGlyphs.outlines[character]?.split(' ')?.drop(1)?.filter { it.isNotEmpty() } ?: return@getOrPut emptyList()
    val contours = ArrayList<Contour>()
    var at = 0
    var start: Vec2? = null
    var pieces = ArrayList<Piece>()
    fun number() = words[at++].toDouble()
    while (at < words.size) {
        when (words[at++]) {
            "M" -> start = Vec2(number(), number())
            "L" -> pieces += Piece(Vec2(number(), number()))
            "Q" -> {
                val control = Vec2(number(), number())
                pieces += Piece(Vec2(number(), number()), control)
            }
            "Z" -> {
                val from = checkNotNull(start)
                if (pieces.isNotEmpty() && pieces.last().end != from) pieces += Piece(from)
                if (pieces.size > 1) contours += Contour(from, pieces)
                pieces = ArrayList()
            }
        }
    }
    contours
}

/** How far [character] moves the next one on, in font units. */
private fun advanceOf(character: String): Double =
    TextGlyphs.outlines[character]?.substringBefore(' ')?.toDoubleOrNull() ?: TextGlyphs.UNITS * HALF

/**
 * The outlines of [text] written at [place], each letter's outsides with their holes, a profile each, on the sketch's
 * plane. A character the letters lack is a space.
 */
fun textProfiles(text: String, place: TextPlace): List<Profile> {
    val scale = place.height / TextGlyphs.CAPITALS
    val (c, s) = cos(place.angle) to sin(place.angle)
    fun placed(p: Vec2, origin: Vec2): Vec2 {
        val local = (p + origin) * scale
        return place.anchor + Vec2(local.x * c - local.y * s, local.x * s + local.y * c)
    }
    return text.split('\n').flatMapIndexed { line, words ->
        var x = 0.0
        words.map { it.toString() }.flatMap { character ->
            val origin = Vec2(x, -line * TextGlyphs.LINE)
            x += advanceOf(character)
            lettersOf(contoursOf(character)) { placed(it, origin) }
        }
    }
}

/** A letter's [contours] as profiles: each outside with the holes inside it, its points put where [at] says. */
private fun lettersOf(contours: List<Contour>, at: (Vec2) -> Vec2): List<Profile> {
    val (outsides, holes) = contours.partition { it.area < 0 }
    val holesOf = holes.groupBy { hole -> outsides.filter { it.holds(hole.start) }.minByOrNull { abs(it.area) } }
    return outsides.map { outside -> Profile(loopOf(outside, at), holesOf[outside].orEmpty().map { loopOf(it, at) }) }
}

/** [contour] as a loop: its lines as lines, each run of its curves one quadratic spline. */
private fun loopOf(contour: Contour, at: (Vec2) -> Vec2): ProfileLoop {
    val segments = ArrayList<Segment>()
    var from = contour.start
    var run = ArrayList<Piece>()
    fun endRun() {
        if (run.isEmpty()) return
        val controls = listOf(at(from)) + run.flatMap { listOf(at(checkNotNull(it.control)), at(it.end)) }
        val knots = listOf(0.0, 0.0, 0.0) + (1 until run.size).flatMap { listOf(it.toDouble(), it.toDouble()) } +
            List(SPLINE_ENDS) { run.size.toDouble() }
        segments += Segment.CurveTo(at(run.last().end), BSplineCurve(2, knots, controls.map { Vec3(it.x, it.y, 0.0) }))
        from = run.last().end
        run = ArrayList()
    }
    for (piece in contour.pieces) {
        if (piece.control == null) {
            endRun()
            if (piece.end != from) segments += Segment.LineTo(at(piece.end))
            from = piece.end
        } else {
            run += piece
        }
    }
    endRun()
    return ProfileLoop.Path(at(contour.start), segments)
}

private const val HALF = 0.5
private const val SPLINE_ENDS = 3
