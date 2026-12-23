package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.sqrt

/**
 * The curved faces the free ends of an inside edge's chamfer end on, each facing out along the edge there, as a shaft's
 * round side a step's inside edge runs out to. What the chamfer adds is carried past such an end and kept to the body's
 * side of the face's whole surface, and so ends flush with it, however it leans across the chamfer.
 */
internal class CurvedEnds(private val ctx: CarriedChamferContext) {
    private val fit = ctx.fit

    /** An end's face, and how squarely it faces out along the edge there: 1 square to it. */
    private class End(val face: Face, val at: Vertex, val out: Vec3) {
        val facing: Double = face.normalAt(at.position) dot out
    }

    private val ends: List<End> by lazy {
        if (ctx.convex || ctx.edge.isClosed) return@lazy emptyList()
        val edge = ctx.edge
        val ahead = if (edge.end >= edge.start) 1.0 else -1.0
        listOf(edge.startVertex to edge.curve.derivative(edge.start) * -ahead, edge.endVertex to edge.curve.derivative(edge.end) * ahead)
            .filter { (vertex, _) -> vertex !in ctx.joints }
            .flatMap { (vertex, out) ->
                ctx.body.facesAt[vertex].orEmpty().filter { it !== ctx.first && it !== ctx.second && isWhole(it.surface) }
                    .map { End(it, vertex, out.normalized()) }
            }.filter {
                it.facing > fit.angular && past(it) <= edge.startVertex.position.distanceTo(edge.endVertex.position) + ctx.size &&
                    holdsEdge(it.face)
            }
    }

    /** How far past the edge's ends what is added is carried to reach these faces all across the chamfer: 0 where none is. */
    val reach: Double by lazy { ends.maxOfOrNull { reachAt(it.at) } ?: 0.0 }

    /** As [reach], past the edge's end at [vertex] alone. */
    fun reachAt(vertex: Vertex): Double = ends.filter { it.at === vertex }
        .maxOfOrNull(::past) ?: 0.0

    /** How far past [end] a face leaning as it does there can run across the chamfer, and the chamfer's size over; further than the edge is long, it runs beside it. */
    private fun past(end: End): Double = ctx.size + ctx.size * sqrt(1.0 - end.facing * end.facing) / end.facing

    /** [tool] kept to the body's side of each end's face. */
    fun kept(tool: Body): Body {
        val (drawn, exact) = ends.partition { it.face.surface is BSplineSurface }
        val inside = exact.map(End::face).distinct().fold(tool) { left, face ->
            val whole = whole(face.surface, left)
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

    private fun isWhole(surface: Surface): Boolean =
        surface is Cylinder || surface is Cone || surface is Sphere || surface is BSplineSurface

    /** The solid inside [surface], as far as [held] reaches. */
    private fun whole(surface: Surface, held: Body): Body {
        val name = "${ctx.name}.past"
        val from = { origin: Vec3 -> held.bounds.size.length + (held.bounds.center - origin).length }
        return when (surface) {
            is Cylinder -> from(surface.frame.origin).let { reach ->
                Solids.cylinder(
                    surface.radius,
                    2 * reach,
                    name,
                    Frame.fromZ(surface.frame.origin - surface.frame.z * reach, surface.frame.z),
                    fit,
                )
            }
            is Cone -> Solids.revolve(coneOutline(surface, from(surface.frame.origin)), upright(surface.frame), UPRIGHT, 2 * PI, name, fit)
            is Sphere -> Solids.revolve(ballOutline(surface.radius), upright(surface.frame), UPRIGHT, 2 * PI, name, fit)
            else -> error("no solid stands inside ${surface::class.simpleName}")
        }.orFail()
    }

    /** The frame a half section is drawn in, its y along [frame]'s z. */
    private fun upright(frame: Frame) = Frame(frame.origin, frame.x, frame.z)

    private fun ballOutline(radius: Double) = Profile(
        ProfileLoop.Path(
            Vec2(0.0, -radius),
            listOf(Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), counterclockwise = true), Segment.LineTo(Vec2(0.0, -radius))),
        ),
    )

    /** Half the cone's section from [reach] below its frame to [reach] above, short of its apex. */
    private fun coneOutline(cone: Cone, reach: Double): Profile {
        val apex = -cone.radius / cone.slope
        val low = if (cone.slope > 0.0) maxOf(-reach, apex) else -reach
        val high = if (cone.slope < 0.0) minOf(reach, apex) else reach
        val rims = listOf(low, high).map { Vec2(cone.radius + cone.slope * it, it) }.filter { it.x > fit.linear }
        return Profile.polygon(listOf(Vec2(0.0, low)) + rims + Vec2(0.0, high))
    }

    private companion object {
        val UPRIGHT = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    }
}
