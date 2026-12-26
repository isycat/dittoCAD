package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

private const val PIECES = 8

/** How far the cutter's cap ripples off the wave it lies on: well within [FIT], and across it many times. */
private const val RIPPLE = 2e-5
private const val FIT = 1e-3

private class Wave(val ripple: Double) {
    fun height(x: Double) = 2.0 + 0.3 * sin(1.7 * x) + ripple * sin(9 * x)

    fun slope(x: Double) = 0.51 * cos(1.7 * x) + 9 * ripple * cos(9 * x)
}

/** A block from [from] to [to] under [wave] along x, its top one B-spline face. */
private fun blockUnder(wave: Wave, from: Vec3, to: Vec3): Body {
    val piece = (to.x - from.x) / PIECES
    val profile = { y: Double ->
        (0 until PIECES).flatMap { i ->
            val (a, b) = from.x + i * piece to from.x + (i + 1) * piece
            listOf(
                Vec3(a, y, wave.height(a)),
                Vec3(a + piece / 3, y, wave.height(a) + wave.slope(a) * piece / 3),
                Vec3(b - piece / 3, y, wave.height(b) - wave.slope(b) * piece / 3),
            )
        } + Vec3(to.x, y, wave.height(to.x))
    }
    val knots = List(4) { 0.0 } + (1 until PIECES).flatMap { knot -> List(3) { knot.toDouble() } } + List(4) { PIECES.toDouble() }
    val (near, far) = profile(from.y) to profile(to.y)
    val low = listOf(from, Vec3(to.x, from.y, from.z), Vec3(to.x, to.y, from.z), Vec3(from.x, to.y, from.z)).map(::Vertex)
    val high = listOf(near.first(), near.last(), far.last(), far.first()).map(::Vertex)
    val line = { a: Vertex, b: Vertex -> (b.position - a.position).let { Edge(Line(a.position, it.normalized()), 0.0, it.length, a, b) } }
    val along = { points: List<Vec3>, a: Vertex, b: Vertex -> BSplineCurve(3, knots, points).let { Edge(it, it.from, it.to, a, b) } }
    val (lowSouth, lowEast, lowNorth, lowWest) =
        listOf(line(low[0], low[1]), line(low[1], low[2]), line(low[3], low[2]), line(low[0], low[3]))
    val posts = low.zip(high, line)
    val (south, north) = along(near, high[0], high[1]) to along(far, high[3], high[2])
    val (west, east) = line(high[0], high[3]) to line(high[1], high[2])
    val (on, back) = { edge: Edge -> Coedge(edge, true) } to { edge: Edge -> Coedge(edge, false) }
    val face = { name: String, surface: Surface, coedges: List<Coedge> -> Face(surface, true, listOf(Loop(coedges)), FaceName(name)) }
    val top = BSplineSurface(3, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), near.zip(far) { a, b -> listOf(a, b) })
    return Body(
        listOf(
            face("top", top, listOf(on(south), on(east), back(north), back(west))),
            face("bottom", Plane(Frame(from, Vec3.Y, Vec3.X)), listOf(on(lowWest), on(lowNorth), back(lowEast), back(lowSouth))),
            face("south", Plane(Frame(from, Vec3.X, Vec3.Z)), listOf(on(lowSouth), on(posts[1]), back(south), back(posts[0]))),
            face("east", Plane(Frame(low[1].position, Vec3.Y, Vec3.Z)), listOf(on(lowEast), on(posts[2]), back(east), back(posts[1]))),
            face("north", Plane(Frame(low[3].position, Vec3.Z, Vec3.X)), listOf(back(lowNorth), on(posts[3]), on(north), back(posts[2]))),
            face("west", Plane(Frame(from, Vec3.Z, Vec3.Y)), listOf(back(lowWest), on(posts[0]), on(west), back(posts[3]))),
        ),
    )
}

/**
 * A cutter whose cap lies on the face it opens, as the fill of a corner lies on the wall beside it, crosses that face in
 * no curve but its own outline: the two are not followed along each other. Counted, never timed.
 */
class CapOnAWaveTest {
    @Test
    fun aCapLyingOnTheFaceItOpensIsNotFollowedAlongIt() {
        val block = blockUnder(Wave(0.0), Vec3.ZERO, Vec3(4.0, 3.0, 0.0))
        val cutter = blockUnder(Wave(RIPPLE), Vec3(1.0, 1.0, 1.0), Vec3(3.0, 2.0, 1.0))
        val cells = TracingWork.cells
        val fit = Tolerance(FIT)
        val rest = Booleans.subtract(block, cutter, fit).orThrow()
        val searched = TracingWork.cells - cells
        assertEquals(0L, searched, "cells searched for where the cap crosses the face it lies on")
        assertEquals(block.faces.size + 5, rest.faces.size, "the pocket has a floor and four walls")
        assertEquals(emptyList(), BodyCheck.findings(rest, fit))
        assertNear(checkedProperties(block).volume - checkedProperties(cutter).volume, MassProperties.of(rest).volume, FIT, "what is left")
    }
}
