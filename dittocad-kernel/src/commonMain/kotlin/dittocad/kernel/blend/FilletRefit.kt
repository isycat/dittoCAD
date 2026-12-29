package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.DragRefit
import dittocad.kernel.construct.Layout
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.SurfaceMove
import dittocad.kernel.construct.clearForRefit
import dittocad.kernel.construct.proves
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.abs

/** Keep the end faces from a completed cut and roll the new ball on the original two walls. */
class FilletRefit(private val edge: Edge, private val name: String) {
    fun prepare(from: Body, made: Body, radius: Double, tolerance: Tolerance): DragRefit? = tried {
        val walls = from.facesOn(edge)
        if (walls.size != 2 || edge.isClosed || radius <= 0.0) return@tried null
        val label = walls.map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        val band = made.facesCalled(FaceName(label)).singleOrNull() ?: return@tried null
        if (band.surface !is Cylinder && band.surface !is Pipe) return@tried null
        val corners = band.edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        val local = corners.flatMapTo(LinkedHashSet()) { made.facesAt.getValue(it) }
        if (band !in local || local.any { it.surface !is Plane && it.loops.size > corners.size }) return@tried null
        val roll = Roll(from, edge, radius, name)
        OnWalls(made, band, local, roll, tolerance.over(from))
    }
}

private class Roll(val from: Body, val edge: Edge, val radius: Double, val name: String)

private class OnWalls(
    private val full: Body,
    private val band: Face,
    private val local: Set<Face>,
    private val roll: Roll,
    private val fit: Tolerance,
) : DragRefit {
    private val patch = Body(local.toList())

    override fun agrees(value: Double, expected: Body): Boolean = value != roll.radius && proves(value, expected, patch, fit)

    override fun at(value: Double): Body? = tried {
        stillWanted()
        if (!value.isFinite() || value <= 0.0) return@tried null
        if (value == roll.radius) return@tried full
        val next = filletBand(roll.from, roll.edge, value, roll.name, fit) ?: return@tried null
        val move = contacts(next, value - roll.radius) ?: return@tried null
        val changed = Resurfacing(patch, move, fit).remadeFaces()
        val result = carriedBody(full, changed, emptyList())
        result.takeIf {
            kept(it) && BodyCheck.newFindings(it, listOf(full), fit).isEmpty() && clearForRefit(full, it, setOf(band.name), fit)
        }
    }

    private fun kept(result: Body): Boolean {
        val layout = Layout(full, local)
        MoveWork.surfacesRead += local.size
        return local.all { before ->
            val now = result.facesCalled(before.name).singleOrNull() ?: return false
            before.forward == now.forward && layout.keeps(before, now, fit)
        }
    }

    private fun contacts(next: Face, change: Double): RailMove? {
        if (next.name != band.name || band.forward != next.forward || band.surface::class != next.surface::class) return null
        if (band.surface is Cylinder) return straight(next, change)
        val before = band.loops.singleOrNull()?.coedges ?: return null
        val after = next.loops.singleOrNull()?.coedges ?: return null
        if (before.size != after.size) return null
        val pairs = before.zip(after)
        if (pairs.any { (a, b) -> a.edge.curve::class != b.edge.curve::class }) return null
        val ends = pairs.associate { (a, b) -> a.startVertex to b.startVertex.position }
        val curves = pairs.associate { (a, b) -> a.edge to b.edge.curve }
        return RailMove(band, next, change, curves, ends)
    }

    // A cut may trim a straight rail on a face that the original sharp edge never reached.
    private fun straight(next: Face, change: Double): RailMove? {
        val lines = next.edges.mapNotNull { it.curve as? Line }
        val rails = straightRails(lines)?.takeIf { it.size == 2 && it.values.toSet().size == it.size } ?: return null
        val ends = rails.flatMap { (rail, line) ->
            listOf(rail.startVertex, rail.endVertex).map { vertex ->
                vertex to (onCap(rail, line, vertex) ?: return null)
            }
        }.toMap()
        return RailMove(band, next, change, rails, ends)
    }

    private fun straightRails(lines: List<Line>): Map<Edge, Line>? {
        return band.edges.mapNotNull { rail ->
            val side = full.facesOn(rail).singleOrNull { it !== band } ?: return null
            if (!smoothAlong(rail, band, side, fit)) return@mapNotNull null
            val line = lines.singleOrNull { rail.curve is Line && abs(side.surface.signedDistance(it.origin)) <= fit.linear } ?: return null
            rail to line
        }.toMap()
    }

    private fun onCap(rail: Edge, line: Line, end: Vertex): Vec3? {
        val cap = full.facesAt.getValue(end).singleOrNull { it !in full.facesOn(rail) } ?: return null
        val at = line.parameter(end.position)
        val reach = cap.bounds.size.length
        val roots = curveSurfaceContact(line, at - reach, at + reach, cap.surface, fit)
        return roots.parameters.minByOrNull { abs(it - at) }?.let(line::point)
    }
}

private class RailMove(
    private val was: Face,
    private val next: Face,
    private val change: Double,
    private val rails: Map<Edge, Curve>,
    override val railEnds: Map<Vertex, Vec3>,
) : SurfaceMove {
    override val followOnly = true

    override fun surfaceOf(face: Face) = if (face === was) next.surface else face.surface

    override fun distanceOf(face: Face) = if (face === was) change else 0.0

    override fun curveCarried(edge: Edge, a: Face, b: Face) = rails[edge]

    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3) =
        rails[edge] ?: edge.curve.takeUnless { a === was || b === was }
}
