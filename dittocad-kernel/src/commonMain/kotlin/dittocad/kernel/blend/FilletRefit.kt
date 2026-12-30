package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.closedUp
import dittocad.kernel.construct.DragRefit
import dittocad.kernel.construct.Layout
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.RollingContacts
import dittocad.kernel.construct.SurfaceMove
import dittocad.kernel.construct.clearForRefit
import dittocad.kernel.construct.proves
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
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
class FilletRefit(
    private val edges: List<Edge>,
    private val name: String,
    private val chain: Boolean = false,
    private val resized: Boolean = false,
) {
    constructor(edge: Edge, name: String) : this(listOf(edge), name)

    fun prepare(from: Body, made: Body, radius: Double, tolerance: Tolerance, requireChain: Boolean = false): DragRefit? = tried {
        val fit = tolerance.over(from)
        val run = filletEdges(from, edges, radius, chain, fit)
        if (requireChain && run.size == 1) return@tried null
        if (run.size > 1 && run.none { it.curve is Circle }) return@tried null
        val bands = run.associateWith { edge -> band(from, made, edge) ?: return@tried null }
        if (bands.values.toSet().size != run.size) return@tried null
        if (bands.size == 1 && bands.values.single().surface is Torus) {
            val edge = run.single()
            if (!GroovedRails.applies(from, edge, bands.getValue(edge))) return@tried null
        }
        val corners = bands.values.flatMap { it.edges }.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        val local = corners.flatMapTo(LinkedHashSet()) { made.facesAt.getValue(it) }
        if (!local.containsAll(bands.values) || local.any { it.surface !is Plane && it.loops.size > corners.size }) return@tried null
        OnWalls(made, bands, local, rolling(from, run, radius, fit), fit)
    }

    private fun rolling(from: Body, run: List<Edge>, radius: Double, fit: Tolerance) = Roll(from, radius, name) { value ->
        val same = filletEdges(from, edges, value, chain, fit) == run
        if (same && !resized) ThinRib(from, run, value, fit).requireRoom()
        same
    }

    private fun band(from: Body, made: Body, edge: Edge): Face? {
        val walls = from.facesOn(edge)
        if (walls.size != 2 || edge.isClosed) return null
        val label = walls.map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        return made.facesCalled(FaceName(label)).singleOrNull()?.takeIf {
            it.surface is Cylinder || it.surface is Pipe || it.surface is Torus
        }
    }
}

private class Roll(val from: Body, val radius: Double, val name: String, val sameRun: (Double) -> Boolean)

private class OnWalls(
    private val full: Body,
    private val bands: Map<Edge, Face>,
    private val local: Set<Face>,
    private val roll: Roll,
    private val fit: Tolerance,
) : DragRefit {
    private val patch = Body(local.toList())
    private val names = bands.values.mapTo(LinkedHashSet()) { it.name }
    private val band: Face get() = bands.values.single()

    override fun agrees(value: Double, expected: Body): Boolean = value != roll.radius && proves(value, expected, patch, fit)

    override fun at(value: Double): Body? = tried {
        stillWanted()
        if (!value.isFinite() || value <= 0.0) return@tried null
        if (value == roll.radius) return@tried full
        if (!roll.sameRun(value)) return@tried null
        val move = if (bands.size == 1) {
            rollOne(value)
        } else {
            ChainRails(roll.from, full, bands, fit).forRadius(roll.radius, value)
        } ?: return@tried null
        refitted(move)
    }

    private fun refitted(move: SurfaceMove): Body? {
        val stopped = move as? StoppedRails
        val scope = stopped?.around(full) ?: local
        val changed = Resurfacing(if (scope === local) patch else Body(scope.toList()), move, fit).remadeFaces()
        val result = carriedBody(full, changed, emptyList())
        val rolling = if (bands.size > 1 || band.surface is Pipe) RollingContacts(full, result, bands.values.toSet(), fit) else null
        if (stopped != null) result.closedUp(full).withoutCutterFolds(roll.from, roll.name)
        return result.takeIf {
            kept(it, scope) && BodyCheck.newFindings(it, listOf(full), fit).isEmpty() &&
                clearForRefit(full, it, stopped?.names ?: names, fit, rolling)
        }
    }

    private fun rollOne(value: Double): SurfaceMove? {
        val edge = bands.keys.single()
        if (band.surface is Torus) return GroovedRails(full, band, fit).follow(roll.from, edge, roll.radius, value)
        val swept = outcomeOf { filletBand(roll.from, edge, value, roll.name, fit) }
        return when (swept) {
            is Outcome.Done -> swept.value?.let { contacts(it, value - roll.radius) }
            is Outcome.Failed -> if (swept.failure.message == NOT_REACHING) {
                roll.from.shortWedge(edge, value, roll.name, fit)?.let { StoppedRails.of(full, band, it) }
            } else {
                null
            }
        }
    }

    private fun kept(result: Body, scope: Set<Face>): Boolean {
        val layout = Layout(full, scope)
        MoveWork.surfacesRead += scope.size
        return scope.all { before ->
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
        return RailMove(band, next.surface, change, curves, ends)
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
        return RailMove(band, next.surface, change, rails, ends)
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

internal class RailMove(
    private val was: Face,
    private val next: Surface,
    private val change: Double,
    private val rails: Map<Edge, Curve>,
    override val railEnds: Map<Vertex, Vec3>,
) : SurfaceMove {
    override val followOnly = true

    override fun surfaceOf(face: Face) = if (face === was) next else face.surface

    override fun distanceOf(face: Face) = if (face === was) change else 0.0

    override fun curveCarried(edge: Edge, a: Face, b: Face) = rails[edge]

    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3) =
        rails[edge] ?: edge.curve.takeUnless { a === was || b === was }
}
