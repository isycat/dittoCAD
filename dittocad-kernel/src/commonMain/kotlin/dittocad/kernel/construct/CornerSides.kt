package dittocad.kernel.construct

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Vec3
import kotlin.math.abs

// How far off a right angle, as a triple product of unit normals, three faces must meet for the way round to tell.
private const val HANDED = 1e-3

// The first step, in millimetres, along a curve in the search for where a surface crosses it.
private const val SIDE_STEP = 1e-3

// The faces at a plain corner.
internal const val CORNER_FACES = 3

// How many halvings settle where a surface crosses a curve.
private const val HALVINGS = 60

/**
 * Which way round three faces meet, as the triple product of their outward unit [normals]: none at any but a plain
 * corner, or where two of them meet nearly smoothly and the sign says nothing.
 */
internal fun handOf(normals: List<Vec3>): Double? {
    if (normals.size != CORNER_FACES) return null
    val (a, b, c) = normals
    return ((a cross b) dot c).takeIf { abs(it) > HANDED }
}

/**
 * Where [surface] crosses [curve] nearest [from] either way along it, apart from at [from] itself, within [reach]
 * millimetres: by steps that double until it changes side, then halving.
 */
internal fun crossingsEitherWay(curve: Curve, surface: Surface, from: Vec3, reach: Double): List<Vec3> {
    val start = curve.parameter(from)
    val off = { t: Double -> surface.signedDistance(curve.point(t)) }
    val unit = SIDE_STEP / curve.derivative(start).length
    return listOf(1.0, -1.0).mapNotNull { way ->
        generateSequence(unit) { it * 2 }.takeWhile { it <= unit * reach / SIDE_STEP }.map { start + way * it }.zipWithNext()
            .firstOrNull { (a, b) -> off(a) * off(b) <= 0.0 }
            ?.let { (a, b) -> curve.point(halved(a, b, off)) }
    }
}

/** Where [off] changes sign between [a] and [b], by halving. */
private fun halved(a: Double, b: Double, off: (Double) -> Double): Double = (0 until HALVINGS).fold(a to b) { (lo, hi), _ ->
    val mid = (lo + hi) / 2
    if (off(lo) * off(mid) <= 0.0) lo to mid else mid to hi
}.let { (lo, hi) -> (lo + hi) / 2 }
