package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.concurrent.Volatile
import kotlin.math.max
import kotlin.math.min

/** The solid that takes off a chamfer along a curved edge, or adds it: three rails with ruled sides between them. */
internal class RuledWedge(private val ctx: CarriedChamferContext) {
    private val fit = ctx.fit
    private val half = 0.5
    private val linearKnots = listOf(0.0, 0.0, 1.0, 1.0)
    private var lastUnfolded: Triple<BSplineCurve, BSplineCurve, BSplineCurve>? = null

    /** The closed ring between the rails [railsA] from [from] to [mid] and [railsB] on to [to], null where either half folds. */
    fun ring(from: Double, mid: Double, to: Double, railsA: List<BSplineCurve>, railsB: List<BSplineCurve>): Body? {
        if (hasFold(railsA) || hasFold(railsB)) return null
        val v0 = railsA.map { Vertex(it.point(from)) }
        val v1 = railsA.map { Vertex(it.point(mid)) }
        val seam0 = triangleEdges(v0)
        val seam1 = triangleEdges(v1)
        val edgesA = (0..2).map { i -> Edge(railsA[i], from, mid, v0[i], v1[i]) }
        val edgesB = (0..2).map { i -> Edge(railsB[i], mid, to, v1[i], v0[i]) }
        val midA = (from + mid) * half
        val midB = (mid + to) * half
        return Body(
            listOf(
                ruledPrismSide(railsA[0], railsA[1], listOf(edgesA[0], edgesA[1], seam0[0], seam1[0]), midA, "faceA"),
                ruledPrismSide(railsA[1], railsA[2], listOf(edgesA[1], edgesA[2], seam0[1], seam1[1]), midA, "side1A"),
                ruledPrismSide(railsA[2], railsA[0], listOf(edgesA[2], edgesA[0], seam0[2], seam1[2]), midA, "side2A"),
                ruledPrismSide(railsB[0], railsB[1], listOf(edgesB[0], edgesB[1], seam1[0], seam0[0]), midB, "faceB"),
                ruledPrismSide(railsB[1], railsB[2], listOf(edgesB[1], edgesB[2], seam1[1], seam0[1]), midB, "side1B"),
                ruledPrismSide(railsB[2], railsB[0], listOf(edgesB[2], edgesB[0], seam1[2], seam0[2]), midB, "side2B"),
            ),
        )
    }

    private fun ruledPrismSide(ca: BSplineCurve, cb: BSplineCurve, edges: List<Edge>, midU: Double, tag: String): Face {
        val (ea, eb, capA, capB) = edges
        val net = ca.points.zip(cb.points) { p, q -> listOf(p, q) }
        val surf = BSplineSurface(ca.degree, 1, ca.knots, linearKnots, net)
        // u runs low->high, v runs ca->cb. Triangle (v0, v1, v2) has (v1-v0) x (v2-v0) along +u, so outward normal is dv x du.
        val orientedLoop = Loop(listOf(Coedge(capA, true), Coedge(eb, true), Coedge(capB, false), Coedge(ea, false)))
        val du = (ca.derivative(midU) + cb.derivative(midU)) * half
        val dv = cb.point(midU) - ca.point(midU)
        val fwd = (surf.normal(Vec2(midU, half)) dot (dv cross du)) > 0.0
        val faceName = FaceName("${ctx.name}.chamfer.$tag")
        return Face(surf, fwd, listOf(orientedLoop), faceName, setOf(faceName))
    }

    /** Whether the flat triangles [a] and [b] pass through each other: a side of one through the other's inside, clear of its rim. */
    fun cross(a: List<Vec3>, b: List<Vec3>): Boolean = pierces(a, b) || pierces(b, a)

    private fun pierces(sides: List<Vec3>, triangle: List<Vec3>): Boolean {
        val (p, q, r) = triangle
        val normal = ((q - p) cross (r - p)).takeIf { it.length > 0.0 }?.normalized() ?: return false
        return sides.indices.any { i ->
            val (from, to) = sides[i] to sides[(i + 1) % sides.size]
            val (above, below) = ((from - p) dot normal) to ((to - p) dot normal)
            val through = min(above, below) < -fit.linear && max(above, below) > fit.linear
            through && (from + (to - from) * (above / (above - below))).let { at ->
                triangle.indices.all { j ->
                    val side = (triangle[(j + 1) % triangle.size] - triangle[j]).normalized()
                    ((normal cross side) dot (at - triangle[j])) > fit.linear
                }
            }
        }
    }

    /** Whether a side of the wedge between [rails] runs back while another runs on, as inside a round tighter than the wedge is deep. */
    fun foldsOver(rails: List<BSplineCurve>): Boolean {
        if (rails.lastIndex == 2) {
            val (r0, r1, r2) = rails
            if (lastUnfolded?.let { it.first === r0 && it.second === r1 && it.third === r2 } == true) return false
            RuledWedgeWork.foldChecks++
            val folds = foldsOverThree(r0, r1, r2)
            if (!folds) lastUnfolded = Triple(r0, r1, r2)
            return folds
        }
        RuledWedgeWork.foldChecks++
        val stations = rails.flatMap(BSplineCurve::knots).distinct().sorted()
        return (stations + stations.zipWithNext { a, b -> (a + b) * half }).any { t ->
            RuledWedgeWork.foldStations++
            val runs = rails.map { it.derivative(t) }
            runs.indices.any { (runs[it] dot runs[(it + 1) % runs.size]) <= 0.0 }
        }
    }

    private fun foldsOverThree(r0: BSplineCurve, r1: BSplineCurve, r2: BSplineCurve): Boolean =
        if (r0.knots == r1.knots && r0.knots == r2.knots) {
            foldsOverSharedKnots(r0, r1, r2)
        } else {
            foldsOverStations(r0, r1, r2, (r0.knots + r1.knots + r2.knots).distinct().sorted())
        }

    private fun foldsOverSharedKnots(r0: BSplineCurve, r1: BSplineCurve, r2: BSplineCurve): Boolean =
        anyStation(r0.knots) { foldsAt(r0, r1, r2, it) }

    private fun anyStation(knots: List<Double>, test: (Double) -> Boolean): Boolean {
        var hasPrev = false
        var prev = 0.0
        for (k in knots) {
            if (!hasPrev || k != prev) {
                if (test(k) || (hasPrev && test((prev + k) * half))) return true
                prev = k
                hasPrev = true
            }
        }
        return false
    }

    /** Whether a ruled side between [rails] flips its surface normal across a ruling, folding the solid through a cusp. */
    fun reversesNormal(rails: List<BSplineCurve>): Boolean {
        if (rails.lastIndex != 2) return false
        val (r0, r1, r2) = rails
        val reversed = if (r0.knots == r1.knots && r0.knots == r2.knots) {
            anyStation(r0.knots) { reversesAt(r0, r1, r2, it) }
        } else {
            val stations = (r0.knots + r1.knots + r2.knots).distinct().sorted()
            stations.indices.any { i ->
                reversesAt(r0, r1, r2, stations[i]) ||
                    (i + 1 < stations.size && reversesAt(r0, r1, r2, (stations[i] + stations[i + 1]) * half))
            }
        }
        if (reversed) RuledWedgeWork.reversedNormals++
        return reversed
    }

    private fun reversesAt(r0: BSplineCurve, r1: BSplineCurve, r2: BSplineCurve, t: Double): Boolean {
        val (p0, p1, p2) = Triple(r0.point(t), r1.point(t), r2.point(t))
        val (d0, d1, d2) = Triple(r0.derivative(t), r1.derivative(t), r2.derivative(t))
        return sideReverses(p0, p1, d0, d1) || sideReverses(p1, p2, d1, d2) || sideReverses(p2, p0, d2, d0)
    }

    private fun sideReverses(pa: Vec3, pb: Vec3, da: Vec3, db: Vec3): Boolean {
        val ruling = pb - pa
        val width = ruling.length
        if (width <= fit.linear) return false
        val n0 = ruling cross da
        val n1 = ruling cross db
        val len0 = n0.length
        val len1 = n1.length
        val minLen = width * fit.angular
        if (len0 <= minLen * da.length || len1 <= minLen * db.length) return false
        return (n0 dot n1) < -len0 * len1 * fit.angular
    }

    private fun hasFold(rails: List<BSplineCurve>): Boolean = if (ctx.convex) reversesNormal(rails) else foldsOver(rails)

    private fun foldsOverStations(r0: BSplineCurve, r1: BSplineCurve, r2: BSplineCurve, stations: List<Double>): Boolean =
        stations.indices.any { i ->
            foldsAt(r0, r1, r2, stations[i]) ||
                (i + 1 < stations.size && foldsAt(r0, r1, r2, (stations[i] + stations[i + 1]) * half))
        }

    private fun foldsAt(r0: BSplineCurve, r1: BSplineCurve, r2: BSplineCurve, t: Double): Boolean {
        RuledWedgeWork.foldStations++
        val d0 = r0.derivative(t)
        val d1 = r1.derivative(t)
        if ((d0 dot d1) <= 0.0) return true
        val d2 = r2.derivative(t)
        return (d1 dot d2) <= 0.0 || (d2 dot d0) <= 0.0
    }

    /** The wedge between [rails] from [low] to [high], flat at both ends; null where it is no whole solid. */
    fun between(low: Double, high: Double, rails: List<BSplineCurve>): Body? = shape(low, high, rails)?.takeIf(::isWhole)

    /** Whether [wedge] is a whole solid: its rails' sides may pass through each other, or fold over. */
    fun isWhole(wedge: Body): Boolean = BodyCheck.findings(wedge, fit).isEmpty()

    /** The wedge [between] rails, not yet asked whether it [isWhole], which takes longer than to see one of its ends would stand. */
    fun shape(low: Double, high: Double, rails: List<BSplineCurve>): Body? {
        if (hasFold(rails)) return null
        val (r0, r1, r2) = rails
        val lowVerts = listOf(Vertex(r0.point(low)), Vertex(r1.point(low)), Vertex(r2.point(low)))
        val highVerts = listOf(Vertex(r0.point(high)), Vertex(r1.point(high)), Vertex(r2.point(high)))
        val sideEdges = listOf(
            Edge(r0, low, high, lowVerts[0], highVerts[0]),
            Edge(r1, low, high, lowVerts[1], highVerts[1]),
            Edge(r2, low, high, lowVerts[2], highVerts[2]),
        )
        val lowEdges = triangleEdges(lowVerts)
        val highEdges = triangleEdges(highVerts)
        val midU = (low + high) * half
        val nLow = ((lowVerts[1].position - lowVerts[0].position) cross (lowVerts[2].position - lowVerts[0].position)).normalized()
        val nHigh = ((highVerts[1].position - highVerts[0].position) cross (highVerts[2].position - highVerts[0].position)).normalized()
        val lowCap = capFace(lowVerts[0].position, -nLow, Loop(lowEdges.map { Coedge(it, true) }).reversed(), "low")
        val highCap = capFace(highVerts[0].position, nHigh, Loop(highEdges.map { Coedge(it, true) }), "high")
        return Body(
            listOf(
                lowCap,
                highCap,
                ruledPrismSide(r0, r1, listOf(sideEdges[0], sideEdges[1], lowEdges[0], highEdges[0]), midU, "face"),
                ruledPrismSide(r1, r2, listOf(sideEdges[1], sideEdges[2], lowEdges[1], highEdges[1]), midU, "side1"),
                ruledPrismSide(r2, r0, listOf(sideEdges[2], sideEdges[0], lowEdges[2], highEdges[2]), midU, "side2"),
            ),
        )
    }

    private fun triangleEdges(verts: List<Vertex>): List<Edge> = listOf(
        lineSegment(verts[0], verts[1]),
        lineSegment(verts[1], verts[2]),
        lineSegment(verts[2], verts[0]),
    )

    private fun lineSegment(a: Vertex, b: Vertex): Edge {
        val d = b.position - a.position
        return Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
    }

    private fun capFace(origin: Vec3, normal: Vec3, loop: Loop, tag: String): Face {
        val faceName = FaceName("${ctx.name}.chamfer.$tag")
        return Face(Plane(Frame.fromZ(origin, normal)), true, listOf(loop), faceName, setOf(faceName))
    }
}

/** Counted work done by [RuledWedge], deterministic on every machine. */
internal object RuledWedgeWork {
    @Volatile
    var foldChecks: Long = 0L

    @Volatile
    var foldStations: Long = 0L

    @Volatile
    var reversedNormals: Long = 0L
}
