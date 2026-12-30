package dittocad.kernel.check

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.Runs
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.edgesMeeting
import kotlin.math.nextUp

internal class CheckedCorners(private val body: Body) {
    private val byPoint by lazy { body.vertices.groupBy { it.position } }
    private val byMiddle by lazy { body.edges.groupBy { it.midpoint } }

    fun at(point: Vec3): List<Vertex> = near(point)?.flatMap { listOf(it.startVertex, it.endVertex) }
        ?.filter { it.position == point }?.distinct() ?: byPoint[point].orEmpty()

    fun along(point: Vec3): List<Edge> = near(point)?.filter { it.midpoint == point } ?: byMiddle[point].orEmpty()

    private fun near(point: Vec3): List<Edge>? {
        if (body.faces !is RunFaces || !body.edgeLevelsHeld.isInitialized()) return null
        // The box of a traced edge covers its curve. Its corner may stand off the end by the body's largest gap.
        val gap = (body.strayMost + Tolerance.DEFAULT.linear).nextUp()
        if (!gap.isFinite()) return null
        return body.edgesMeeting(Aabb(point, point), gap)
    }
}

// A loose edge may stand off one face only. Both uses contribute to its largest gap.
internal fun Body.checkedLooseness(): Map<Edge, Double> {
    val tree = (faces as? RunFaces)?.tree ?: return looseness
    if (!ranksHeld.isInitialized() || !facesOfHeld.isInitialized() || !tree.strayMost.isFinite()) return looseness
    val loose = tree.looseFaces().flatMap { face ->
        face.edges.filter { edge -> maxOf(edge.endGap, face.strays[edge] ?: 0.0) > Tolerance.DEFAULT.linear }
    }
    return loose.distinct().sortedWith(inEdgeOrder).associateWith { edge ->
        maxOf(edge.endGap, facesOn(edge).maxOfOrNull { it.strays[edge] ?: 0.0 } ?: 0.0)
    }
}

private fun Runs.looseFaces(): Sequence<Face> = if (strayMost <= Tolerance.DEFAULT.linear) {
    emptySequence()
} else {
    when (this) {
        is Runs.Run -> faces.asSequence()
        is Runs.Fork -> runs.asSequence().flatMap { it.looseFaces() }
    }
}
