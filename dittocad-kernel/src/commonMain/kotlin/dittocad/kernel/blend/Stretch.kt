package dittocad.kernel.blend

import dittocad.kernel.geometry.Curve
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex

/**
 * A stretch of [curve] from [from] at [start] to [to] at [end], what a blend leaves of an edge or lays along a face
 * beside one. Where the blend is too large its ends pass each other and [end] lies before [start]: that is read off
 * [length], and no [Edge] is made of such a stretch.
 */
internal class Stretch(
    val curve: Curve,
    val start: Double,
    val end: Double,
    val from: Vertex,
    val to: Vertex,
    private val made: Edge? = null,
) {
    /** The stretch an edge already made runs along. */
    constructor(edge: Edge) : this(edge.curve, edge.start, edge.end, edge.startVertex, edge.endVertex, edge)

    /** How far it runs along its curve's parameter; negative where its ends have passed each other. */
    val length: Double get() = end - start

    /**
     * How far it runs along its curve, as a length: its parameter's run times how fast the curve goes at its middle, so a
     * file's spline edge whose parameter runs over a thousandth of its length is measured as long as it is. Negative
     * where its ends have passed each other.
     */
    val reach: Double get() = length * curve.derivative((start + end) / 2).length

    fun edge(): Edge = made ?: Edge(curve, start, end, from, to)
}
