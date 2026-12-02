// It measures areas and lengths, the same wherever a solid is drawn ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.check.areaMoments
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.topology.Edge
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import kotlin.math.PI
import kotlin.math.sqrt

/** How much area [faces] cover together: each face's own measure, kept by the face, with no volume built round it. */
fun areaOf(faces: List<FaceKey>): Double = faces.sumOf { it.face.areaMoments().first }

/**
 * How long the outline round [faces] is: every edge of theirs once, but those two of them share, and a closed
 * surface's seam, which bound no face of them from outside. For one face, its perimeter.
 */
fun outlineOf(faces: List<FaceKey>): Double {
    val uses = faces.flatMap { key -> key.face.loops.flatMap { it.coedges }.map { it.edge } }.groupingBy { it }.eachCount()
    return uses.filterValues { it == 1 }.keys.sumOf(::lengthOf)
}

/** How long [edge] is: exactly for a line or an arc of a circle; for any other curve, by high-order quadrature. */
fun lengthOf(edge: Edge): Double = when (val curve = edge.curve) {
    is Line -> edge.startVertex.position.distanceTo(edge.endVertex.position)
    is Circle -> curve.radius * (if (edge.isClosed) 2 * PI else edge.end - edge.start)
    else -> {
        // Gauss-Legendre with five points on each of many pieces: far finer than any length is written to.
        val step = (edge.end - edge.start) / PIECES
        (0 until PIECES).sumOf { piece ->
            val (from, to) = edge.start + step * piece to edge.start + step * (piece + 1)
            val (middle, half) = (from + to) / 2 to (to - from) / 2
            NODES.indices.sumOf { i -> WEIGHTS[i] * curve.derivative(middle + half * NODES[i]).length } * half
        }
    }
}

private const val PIECES = 64
private val NODES = listOf(
    -sqrt(5.0 + 2.0 * sqrt(10.0 / 7.0)) / 3.0,
    -sqrt(5.0 - 2.0 * sqrt(10.0 / 7.0)) / 3.0,
    0.0,
    sqrt(5.0 - 2.0 * sqrt(10.0 / 7.0)) / 3.0,
    sqrt(5.0 + 2.0 * sqrt(10.0 / 7.0)) / 3.0,
)
private val WEIGHTS = listOf(
    (322.0 - 13.0 * sqrt(70.0)) / 900.0,
    (322.0 + 13.0 * sqrt(70.0)) / 900.0,
    128.0 / 225.0,
    (322.0 + 13.0 * sqrt(70.0)) / 900.0,
    (322.0 - 13.0 * sqrt(70.0)) / 900.0,
)
