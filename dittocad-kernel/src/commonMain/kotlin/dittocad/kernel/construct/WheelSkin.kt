package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

internal class WheelSkin(private val width: Double, private val count: Int, private val section: (Double) -> List<WheelCurve>) {
    private val step = TWO_PI / count
    private val degree = 3
    private val order = degree + 1
    private val accuracy = Gears.FLANK_ACCURACY / 2

    fun body(name: String): Body {
        val tooth = tooth(order)
        val sides = (0 until count).flatMap { i ->
            val turn = Transform.rotation(Vec3.Z, i * step)
            tooth.map { surface -> surface.copy(net = surface.net.map { row -> row.map(turn::point) }) }
        }
        val panels = sides.mapIndexed { i, side ->
            val next = sides[(i + 1) % sides.size]
            side.copy(net = side.net.dropLast(1) + listOf(next.net.first()))
        }
        return WheelPanels(panels).body(name)
    }

    // All the sections share their knots along a flank. All the flanks share their knots across the width.
    private tailrec fun tooth(spans: Int): List<BSplineSurface> {
        val last = spans * order
        val samples = List(last + 1) { i -> section(width * (i.toDouble() / last - 0.5)) }
        val knots = listOf(0.0) + (0..spans).flatMap { i -> List(degree) { i.toDouble() / spans } } + 1.0
        val panels = samples.first().indices.mapNotNull { i -> fitted(samples.map { it[i] }, knots) }
        if (panels.size < samples.first().size) return tooth(spans * 2)
        val (_, root, flank) = panels
        return panels + listOf(opposite(flank), opposite(root))
    }

    // The opposite flank at the other end of the wheel is the same curve turned half a turn about X.
    private fun opposite(surface: BSplineSurface): BSplineSurface = surface.copy(
        knotsU = surface.knotsU.reversed().map { 1 - it },
        knotsV = surface.knotsV.reversed().map { 1 - it },
        net = surface.net.reversed().map { row -> row.reversed().map { Vec3(it.x, -it.y, -it.z).aroundZ(step) } },
    )

    private fun fitted(slices: List<WheelCurve>, knots: List<Double>): BSplineSurface? {
        val curves = hermitesThrough(
            slices.map { curve ->
                val at = { u: Double -> curve.evaluate(u).first }
                val slope = { u: Double -> curve.evaluate(u).second }
                at to slope
            },
            0.0,
            1.0,
            accuracy,
        )
        val first = curves.first()
        val net = first.points.indices.map { i ->
            val samples = curves.map { it.points[i] }
            val across = interpolate(samples.filterIndexed { k, _ -> k % order == 0 })
            val line = BSplineCurve(degree, knots, across)
            if (samples.indices.any { j -> line.point(j.toDouble() / samples.lastIndex).distanceTo(samples[j]) > accuracy }) return null
            across
        }
        return BSplineSurface(first.degree, degree, first.knots, knots, net)
    }

    private fun interpolate(points: List<Vec3>): List<Vec3> {
        val handles = points.indices.map { slope(points, it) / degree.toDouble() }
        return listOf(points.first()) + (0 until points.lastIndex).flatMap { i ->
            listOf(points[i] + handles[i], points[i + 1] - handles[i + 1], points[i + 1])
        }
    }

    // The derivative of the Newton polynomial through five neighbouring values, in units of one span.
    private fun slope(points: List<Vec3>, i: Int): Vec3 {
        val start = (i - order / 2).coerceIn(0, points.lastIndex - order)
        val t = (i - start).toDouble()
        val first = points.subList(start, start + order + 1).zipWithNext { a, b -> b - a }
        val second = first.zipWithNext { a, b -> b - a }
        val third = second.zipWithNext { a, b -> b - a }
        val cubic = t * (t / 2 - 1) + 1.0 / 3
        val quartic = (2 * t - 3) * (t * (t - 3) + 1) / 12
        val quadratic = t - 0.5
        return first.first() + second.first() * quadratic + third.first() * cubic + (third.last() - third.first()) * quartic
    }
}

private class WheelPanels(private val sides: List<BSplineSurface>) {
    private val below = sides.map { Vertex(it.net.first().first()) }
    private val above = sides.map { Vertex(it.net.first().last()) }

    private fun next(i: Int) = (i + 1) % sides.size

    fun body(name: String): Body {
        val base = rim(below) { it.first() }
        val top = rim(above) { it.last() }
        val rails = sides.mapIndexed { i, side ->
            val curve = BSplineCurve(side.degreeV, side.knotsV, side.net.first())
            Coedge(Edge(curve, curve.from, curve.to, below[i], above[i]), true)
        }
        val walls = sides.mapIndexed { i, side ->
            val border = Loop(listOf(base[i], rails[next(i)], top[i].reversed(), rails[i].reversed()))
            Face(side, true, listOf(border), FaceName("$name.${SweepRoles.side(0, i, 0)}"))
        }
        val start = Plane(Frame.WORLD.copy(origin = Vec3.Z * below.first().position.z))
        val end = Plane(Frame.WORLD.copy(origin = Vec3.Z * above.first().position.z))
        return Body(
            walls + listOf(
                Face(start, false, listOf(Loop(base).reversed()), FaceName("$name.${SweepRoles.START}")),
                Face(end, true, listOf(Loop(top)), FaceName("$name.${SweepRoles.END}")),
            ),
        )
    }

    private fun rim(vertices: List<Vertex>, at: (List<Vec3>) -> Vec3): List<Coedge> = sides.mapIndexed { i, side ->
        val curve = BSplineCurve(side.degreeU, side.knotsU, side.net.map(at))
        Coedge(Edge(curve, curve.from, curve.to, vertices[i], vertices[next(i)]), true)
    }
}
