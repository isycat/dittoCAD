package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.clamped
import dittocad.kernel.geometry.followedBy
import dittocad.kernel.geometry.partedAlongV
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/** The solid a whole B-spline surface sweeps when it is carried straight along. */
internal object SplineSweep {
    /** The names of the faces of a solid named [name] that are not on the surface it sweeps. */
    fun borders(name: String): Set<FaceName> =
        listOf("side0", "side1", "side2", "side3", "far").mapTo(LinkedHashSet()) { FaceName("$name.$it") }

    /**
     * The stretch of [surface] reaching about [reach] each way from [at]: a whole surface can close round on itself or turn
     * back against the way it is swept, where what is asked of it is near [at].
     */
    fun stretchAbout(surface: BSplineSurface, at: Vec3, reach: Double, tolerance: Tolerance): BSplineSurface {
        val uv = surface.parameters(at)
        val (alongU, acrossU) = surface.derivatives(uv)
        val parted = windowed(surface.clamped(), uv.y, reach / acrossU.length, surface.periodV != null, tolerance)
        return windowed(parted.transposed(), uv.x, reach / alongU.length, surface.periodU != null, tolerance).transposed()
    }

    /** [surface] between [half] either side of [t] along v, as far as it goes: across its seam, where it is [closed] round v. */
    private fun windowed(surface: BSplineSurface, t: Double, half: Double, closed: Boolean, tolerance: Tolerance): BSplineSurface {
        val (from, to) = surface.knotsV.first() to surface.knotsV.last()
        if (closed && (t - half <= from || t + half >= to)) {
            val opposite = if (t < (from + to) / 2) t + (to - from) / 2 else t - (to - from) / 2
            val (before, after) = surface.partedAlongV(opposite)
            val opened = after.transposed().followedBy(before.transposed(), tolerance)?.transposed()
            if (opened == null || 2 * half >= to - from) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "the surface closes round on itself too near",
                    at = listOf(surface.net.first().first()),
                )
            }
            return windowed(opened, if (t < opposite) t + (to - from) else t, half, closed = false, tolerance)
        }
        val upper = if (t - half > from) surface.partedAlongV(t - half).second else surface
        return if (t + half < to) upper.partedAlongV(t + half).first else upper
    }

    /** What [surface], clamped at its borders, sweeps carried by [by]; refused where it folds back over itself on the way. */
    fun solid(surface: BSplineSurface, by: Vec3, name: String, tolerance: Tolerance): Body {
        val near = Sheet(surface)
        val far = Sheet(surface.copy(net = surface.net.map { line -> line.map { it + by } }))
        val rises = near.corners.indices.map { straight(near.corners[it], far.corners[it]) }
        val along = near.normal dot by > 0.0
        val sides = near.borders.indices.map { i ->
            val next = (i + 1) % near.curves.size
            val border = near.curves[i]
            val swept = BSplineSurface(
                border.degree,
                1,
                border.knots,
                listOf(0.0, 0.0, 1.0, 1.0),
                border.points.map { listOf(it, it + by) },
                border.weights?.map { listOf(it, it) },
            )
            val runsOn = near.runsOn(i)
            val loop = Loop(
                listOf(
                    Coedge(near.borders[i], runsOn),
                    Coedge(rises[next], true),
                    Coedge(far.borders[i], !runsOn),
                    Coedge(rises[i], false),
                ),
            )
            val named = FaceName("$name.side$i")
            // Round the sheet the way its normal turns, the swept border's own normal looks out where the sheet is carried that way.
            Face(swept, runsOn == along, listOf(if (along) loop else loop.reversed()), named, setOf(named))
        }
        val made = Body(listOf(near.face(!along, "$name.near"), far.face(along, "$name.far")) + sides)
        if (BodyCheck.findings(made, tolerance).isNotEmpty()) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "the surface folds back over itself on the way",
                at = listOf(near.corners.first().position),
            )
        }
        return made
    }

    private fun straight(from: Vertex, to: Vertex): Edge {
        val way = to.position - from.position
        return Edge(Line(from.position, way.normalized()), 0.0, way.length, from, to)
    }

    /** A whole surface as a face, its borders in turn round its normal: v least, u greatest, v greatest, u least. */
    private class Sheet(private val surface: BSplineSurface) {
        val curves: List<BSplineCurve> = surface.net.let { net ->
            listOf(
                BSplineCurve(surface.degreeU, surface.knotsU, net.map { it.first() }, surface.weights?.map { it.first() }),
                BSplineCurve(surface.degreeV, surface.knotsV, net.last(), surface.weights?.last()),
                BSplineCurve(surface.degreeU, surface.knotsU, net.map { it.last() }, surface.weights?.map { it.last() }),
                BSplineCurve(surface.degreeV, surface.knotsV, net.first(), surface.weights?.first()),
            )
        }
        val corners: List<Vertex> = listOf(
            surface.net.first().first(),
            surface.net.last().first(),
            surface.net.last().last(),
            surface.net.first().last(),
        )
            .map { Vertex(it) }
        val borders: List<Edge> = curves.mapIndexed { i, curve ->
            val (from, to) = corners[i] to corners[(i + 1) % corners.size]
            val span = curve.knots.first() to curve.knots.last()
            if (runsOn(i)) Edge(curve, span.first, span.second, from, to) else Edge(curve, span.first, span.second, to, from)
        }
        val normal: Vec3 = surface.normal(
            Vec2((surface.knotsU.first() + surface.knotsU.last()) / 2, (surface.knotsV.first() + surface.knotsV.last()) / 2),
        )

        /** Whether border [i]'s curve runs the way the borders are gone round. */
        fun runsOn(i: Int): Boolean = i < curves.size / 2

        fun face(forward: Boolean, name: String): Face {
            val round = Loop(borders.mapIndexed { i, edge -> Coedge(edge, runsOn(i)) })
            return Face(surface, forward, listOf(if (forward) round else round.reversed()), FaceName(name), setOf(FaceName(name)))
        }
    }
}
