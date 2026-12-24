package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The curved faces the free ends of an inside edge's chamfer end on, each facing out along the edge there, as a shaft's
 * round side a step's inside edge runs out to. What the chamfer adds is carried past such an end and kept to the body's
 * side of the face's whole surface, and so ends flush with it, however it leans across the chamfer.
 */
internal class CurvedEnds(private val ctx: CarriedChamferContext) {
    private val fit = ctx.fit

    /** The edge's length and the chamfer's size: a face further past an end across the chamfer runs beside the edge. */
    private val beside = ctx.edge.startVertex.position.distanceTo(ctx.edge.endVertex.position) + ctx.size

    /** An end's face, and how squarely it faces out along the edge there: 1 square to it. */
    private inner class End(val face: Face, val at: Vertex, val out: Vec3) {
        private val normal = face.normalAt(at.position)
        val facing: Double = normal dot out

        /** How far past the end a face leaning as this does there can run across the chamfer, and the chamfer's size over. */
        val past: Double by lazy { ctx.size + ctx.size * sqrt(1.0 - facing * facing) / facing }

        /** How far what is added is carried past the end. */
        val reach: Double get() = if (past <= beside) past else pastSides

        /** As [past], to where the face meets the chamfer's own sides, each running along one of the edge's faces, out over the other. */
        val pastSides: Double by lazy {
            val (first, second) = listOf(ctx.first, ctx.second).map { it.normalAt(at.position) }
            val leans = listOf(first to second, second to first).map { (on, over) ->
                val side = (on cross out).normalized()
                (normal dot side) * (if ((side dot over) < 0.0) -1.0 else 1.0)
            }
            ctx.size + ctx.size * maxOf(0.0, -leans.min()) / facing
        }
    }

    /** The edge's free ends, and the way out along it at each. */
    private val ways: List<Pair<Vertex, Vec3>> by lazy {
        val edge = ctx.edge
        val ahead = if (edge.end >= edge.start) 1.0 else -1.0
        listOf(edge.startVertex to edge.curve.derivative(edge.start) * -ahead, edge.endVertex to edge.curve.derivative(edge.end) * ahead)
            .filter { (vertex, _) -> vertex !in ctx.joints }.map { (vertex, out) -> vertex to out.normalized() }
    }

    /** The faces round an end of the edge but its own two. */
    private fun facesBeside(vertex: Vertex): List<Face> =
        ctx.body.facesAt[vertex].orEmpty().filter { it !== ctx.first && it !== ctx.second }

    /** Whether the edge runs into a face at [vertex], as into a pocket's next wall, and what is added can sink into the body there. */
    fun runsInto(vertex: Vertex): Boolean = ways.any { (at, out) ->
        at === vertex && facesBeside(at).let { beside ->
            beside.isNotEmpty() && beside.all { (it.normalAt(at.position) dot out) < -fit.angular }
        }
    }

    private val ends: List<End> by lazy {
        if (ctx.convex || ctx.edge.isClosed) return@lazy emptyList()
        ways.flatMap { (vertex, out) ->
            val facing = facesBeside(vertex).filter { isWhole(it.surface) }.map { End(it, vertex, out) }
                .filter { it.facing > fit.angular && holdsEdge(it.face) }
            // An edge too short to tell a face it ends on from one beside it ends on the one it faces most, where its sides reach that.
            val most = facing.maxByOrNull(End::facing)?.takeIf { it.pastSides <= beside }
            facing.filter { it.past <= beside }.ifEmpty { listOfNotNull(most) }
        }
    }

    /**
     * The faces past an end's own that the chamfer reaches, as a countersink's round the corner of a socket: where the
     * end's face is narrower along one of the edge's two than the chamfer is. One that meets the edge itself is an end's own.
     */
    private val beyond: List<Face> by lazy {
        if (ctx.convex || ctx.edge.isClosed) return@lazy emptyList()
        ways.flatMap { (vertex, out) ->
            facesBeside(vertex).filter { abs(it.normalAt(vertex.position) dot out) > fit.angular }.flatMap { end ->
                listOf(ctx.first to ctx.d1, ctx.second to ctx.d2).mapNotNull { (side, distance) -> pastNarrow(end, vertex, side, distance) }
            }
        }
    }

    private fun pastNarrow(end: Face, at: Vertex, side: Face, distance: Double): Face? {
        val between = side.edges.singleOrNull { it in end.edges && (it.startVertex === at || it.endVertex === at) } ?: return null
        val far = if (between.startVertex === at) between.endVertex else between.startVertex
        if (far.position.distanceTo(at.position) >= distance) return null
        val next = side.edges.singleOrNull { it !== between && (it.startVertex === far || it.endVertex === far) } ?: return null
        return ctx.body.facesOn(next).singleOrNull { it !== side }
            ?.takeIf { past -> WholeRound.stands(past.surface) && holdsEdge(past) && ways.none { (end, _) -> past in facesBeside(end) } }
    }

    /** How far past the edge's ends what is added is carried to reach these faces all across the chamfer: 0 where none is. */
    val reach: Double by lazy { ends.maxOfOrNull { reachAt(it.at) } ?: 0.0 }

    /** As [reach], past the edge's end at [vertex] alone. */
    fun reachAt(vertex: Vertex): Double = ends.filter { it.at === vertex }.maxOfOrNull { it.reach } ?: 0.0

    /** Whether the chamfer ends on no curved face, and what is added is [kept] as it is. */
    val isEmpty: Boolean get() = ends.isEmpty() && beyond.isEmpty()

    /** [tool] kept to the body's side of each end's face. */
    fun kept(tool: Body): Body {
        val (drawn, exact) = ends.partition { it.face.surface is BSplineSurface }
        val inside = (exact.map(End::face) + beyond).fold(emptyList<Face>()) { kept, face ->
            if (kept.any { it.surface.coincidesWith(face.surface, fit, ctx.edge.midpoint) }) kept else kept + face
        }.fold(tool) { left, face ->
            val whole = WholeRound.solid(face.surface, left, "${ctx.name}.past", fit)
            (if (face.forward) Booleans.intersect(left, whole, fit) else Booleans.subtract(left, whole, fit)).orFail()
        }
        return if (drawn.isEmpty()) inside else keptBehind(drawn, inside)
    }

    /**
     * [tool] less all that lies out past the B-spline faces of [drawn]: what the stretch about each end of its surface,
     * run on past its borders, sweeps carried on out along the edge. Both ends are taken off at once, as they can lie on
     * one surface. The faces this leaves are put on the surfaces whole, so they are known for the body's own where the
     * two are united.
     */
    private fun keptBehind(drawn: List<End>, tool: Body): Body {
        val names = drawn.indices.map { "${ctx.name}.past$it" }
        val whole = drawn.map { (it.face.surface as BSplineSurface).runOnPastBorders(2 * reach, fit) }
        val stretches = drawn.zip(whole) { end, surface -> SplineSweep.stretchAbout(surface, end.at.position, 2 * reach, fit) }
        val past = drawn.indices.flatMap { SplineSweep.solid(stretches[it], drawn[it].out * (4 * reach), names[it], fit).faces }
        val left = Booleans.subtract(tool, Body(past), fit).orFail()
        val borders = names.flatMapTo(LinkedHashSet(), SplineSweep::borders)
        if (left.faces.any { face -> face.origins.any { it in borders } }) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a face the chamfer ends on stops short of the chamfer",
                at = drawn.map {
                    it.at.position
                },
            )
        }
        return Body(
            left.faces.map { face ->
                stretches.indexOf(face.surface).takeIf {
                    it >= 0
                }?.let { Face(whole[it], face.forward, face.loops, face.name, face.origins) }
                    ?: face
            },
        )
    }

    /** Whether the edge lies on the body's side of [face]'s surface, so the surface carried on cuts none of it off. */
    private fun holdsEdge(face: Face): Boolean = listOf(ctx.edge.startVertex.position, ctx.edge.midpoint, ctx.edge.endVertex.position).all {
        face.surface.signedDistance(it) * (if (face.forward) 1.0 else -1.0) <= maxOf(fit.linear, ctx.body.fit)
    }

    private fun isWhole(surface: Surface): Boolean = WholeRound.stands(surface) || surface is BSplineSurface
}
