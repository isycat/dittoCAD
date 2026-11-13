package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.check.areaMoments
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SIDE = 10.0
private const val RULE_STEPS = 600

/** How near the midpoint rule over a grid of [RULE_STEPS] comes, as a share. */
private const val RULED = 1e-5

/**
 * A flat square drawn by a patch of high degree whose parameters run unevenly across it, as a file fits a free-form
 * face. What is summed across a polynomial patch of degree q to find a face's moments has degree 4q - 1, which the
 * 8-point rule sums exactly up to q = 4 alone: above that each piece of the patch is refined until two rules agree.
 */
class HighDegreePatchAreaTest {
    private fun knots(degree: Int) = List(degree + 1) { 0.0 } + List(degree + 1) { 1.0 }

    private fun square(degree: Int): Face {
        val net = (0..degree).map { i ->
            (0..degree).map { j -> Vec3(SIDE * (i.toDouble() / degree).pow(2), SIDE * (j.toDouble() / degree).pow(3), 0.0) }
        }
        val corners = listOf(Vec3(0.0, 0.0, 0.0), Vec3(SIDE, 0.0, 0.0), Vec3(SIDE, SIDE, 0.0), Vec3(0.0, SIDE, 0.0)).map(::Vertex)
        val sides = (corners + corners.first()).zipWithNext { from, to ->
            (to.position - from.position).let { Coedge(Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to), true) }
        }
        return Face(BSplineSurface(degree, degree, knots(degree), knots(degree), net), true, listOf(Loop(sides)), FaceName("square"))
    }

    /** A patch of [degree] over the same square, lifted in waves, bounded by its own four sides. */
    private fun hills(degree: Int): Face {
        val net = (0..degree).map { i ->
            (0..degree).map { j ->
                val (s, t) = i.toDouble() / degree to j.toDouble() / degree
                Vec3(SIDE * s.pow(2), SIDE * t.pow(3), 4.0 * sin(3.0 * PI * s) * cos(2.5 * PI * t) + 3.0 * s * t)
            }
        }
        val surface = BSplineSurface(degree, degree, knots(degree), knots(degree), net)
        val corners = listOf(net.first().first(), net.last().first(), net.last().last(), net.first().last()).map(::Vertex)
        val rows = listOf(net.map { it.first() }, net.last(), net.map { it.last() }.reversed(), net.first().reversed())
        val sides = rows.indices.map { k ->
            Coedge(Edge(BSplineCurve(degree, knots(degree), rows[k]), 0.0, 1.0, corners[k], corners[(k + 1) % 4]), true)
        }
        return Face(surface, true, listOf(Loop(sides)), FaceName("hills"))
    }

    /** The area and the moment of the whole patch of [face], by the midpoint rule over its parameters. */
    private fun ruled(face: Face): Pair<Double, Vec3> {
        val step = 1.0 / RULE_STEPS
        var area = 0.0
        var moment = Vec3.ZERO
        for (i in 0 until RULE_STEPS) {
            for (j in 0 until RULE_STEPS) {
                val uv = Vec2((i + 0.5) * step, (j + 0.5) * step)
                val (du, dv) = face.surface.derivatives(uv)
                val piece = (du cross dv).length * step * step
                area += piece
                moment += face.surface.point(uv) * piece
            }
        }
        return area to moment
    }

    @Test
    fun hillsOnAPatchOfHighDegreeMeasureWhatTheyCover() {
        listOf(5, 8, 10).forEach { degree ->
            val face = hills(degree)
            val (area, moment) = face.areaMoments()
            val (ruledArea, ruledMoment) = ruled(face)
            assertTrue(abs(area - ruledArea) <= RULED * ruledArea, "degree $degree: the hills measure $area, their patch $ruledArea")
            assertTrue(
                (moment / area).distanceTo(ruledMoment / ruledArea) <= RULED * SIDE,
                "degree $degree: the hills' middle is at ${moment / area}, their patch's at ${ruledMoment / ruledArea}",
            )
        }
    }

    @Test
    fun aSquareOnAPatchOfHighDegreeMeasuresItsAreaAndItsMiddle() {
        listOf(3, 5, 8, 10).forEach { degree ->
            val face = square(degree)
            val (area, moment) = face.areaMoments()
            assertTrue(abs(face.area() - SIDE * SIDE) <= 1e-9 * SIDE * SIDE, "degree $degree: the square measures ${face.area()}")
            assertTrue(abs(area - SIDE * SIDE) <= 1e-9 * SIDE * SIDE, "degree $degree: the square's moments measure $area")
            val middle = moment / area
            assertTrue(middle.distanceTo(Vec3(SIDE / 2, SIDE / 2, 0.0)) <= 1e-9 * SIDE, "degree $degree: the square's middle is at $middle")
        }
    }
}
