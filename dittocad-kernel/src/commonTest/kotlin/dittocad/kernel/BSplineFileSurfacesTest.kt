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
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Cubic knots with a knot of multiplicity three inside: two pieces that need only meet, as a file's surfaces do. */
private val EVEN = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 2.0, 2.0, 2.0, 2.0)

/** The same two pieces, the second run through at half the speed. */
private val UNEVEN = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 3.0, 3.0, 3.0, 3.0)
private val ACROSS = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

private const val WIDTH = 4.0
private const val DEPTH = 3.0

/** As many steps of the three-point rule over each stretch of a round hole's angle: the rule's error falls with their sixth power. */
private const val ROUND_STEPS = 200

/** Where the seven control points stand along x: the means of [EVEN]'s knots, so x runs evenly through both pieces. */
private val STATIONS = (0 until 7).map { EVEN.subList(it + 1, it + 4).average() * WIDTH / 2.0 }

/** A roof: heights rising to a ridge along the triple knot and falling beyond it, a true crease inside the face. */
private val RIDGE = listOf(
    listOf(2.0, 2.2, 2.0),
    listOf(2.4, 2.7, 2.5),
    listOf(3.2, 3.4, 3.1),
    listOf(4.0, 4.3, 4.1),
    listOf(3.0, 3.3, 3.2),
    listOf(2.3, 2.6, 2.2),
    listOf(2.0, 2.1, 2.0),
)

/** The cubic `a + b w + c w² + d w³` as control values over [EVEN]: one polynomial through both pieces, smooth at the knot. */
private fun smooth(a: Double, b: Double, c: Double, d: Double): List<Double> = (0 until 7).map { i ->
    val k = EVEN.subList(i + 1, i + 4)
    a + b * k.average() + c * (k[0] * k[1] + k[0] * k[2] + k[1] * k[2]) / 3.0 + d * k[0] * k[1] * k[2]
}

/** A smooth hump written in two pieces: three cubics in w, one for each control point across. */
private val HUMP = listOf(smooth(2.0, 0.6, 0.1, -0.2), smooth(2.5, 1.5, -0.4, -0.1), smooth(2.2, 0.2, 0.9, -0.4))
    .let { columns -> (0 until 7).map { i -> columns.map { it[i] } } }

/** The volume under a top of [heights]: each basis function's integral is its knots' reach over its order, over [EVEN]. */
private fun volumeUnder(heights: List<List<Double>>): Double = (WIDTH / 2.0) * DEPTH * heights.indices.sumOf { i ->
    heights[i].indices.sumOf { j -> heights[i][j] * (EVEN[i + 4] - EVEN[i]) / 4.0 * (ACROSS[j + 3] - ACROSS[j]) / 3.0 }
}

private fun face(name: String, surface: Surface, vararg coedges: Coedge, sameSense: Boolean = true) =
    Face(surface, sameSense, listOf(Loop(coedges.toList())), FaceName(name))

/**
 * A block [WIDTH] by [DEPTH] on the xy plane under a B-spline top, cubic along x over [knots] with their triple knot
 * and quadratic along y, of the [heights] of its control points; the top's edges are B-spline curves over the same
 * knots, the top itself [lift] above them, as a file's faces lie off its edges. [turned], the top's surface runs its
 * parameters the other way about: quadratic along y first, so its triple knot lies along v.
 */
private fun blockUnder(knots: List<Double>, heights: List<List<Double>>, lift: Double = 0.0, turned: Boolean = false): Body {
    val ys = listOf(0.0, DEPTH / 2.0, DEPTH)
    val net = STATIONS.indices.map { i -> ys.indices.map { j -> Vec3(STATIONS[i], ys[j], heights[i][j]) } }
    val low = listOf(Vec3.ZERO, Vec3(WIDTH, 0.0, 0.0), Vec3(WIDTH, DEPTH, 0.0), Vec3(0.0, DEPTH, 0.0)).map(::Vertex)
    val high = listOf(net.first().first(), net.last().first(), net.last().last(), net.first().last()).map(::Vertex)
    val line = { from: Vertex, to: Vertex ->
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
    }
    val along = { curve: BSplineCurve, from: Vertex, to: Vertex -> Edge(curve, curve.from, curve.to, from, to) }
    val (lowSouth, lowEast, lowNorth, lowWest) = listOf(
        line(low[0], low[1]),
        line(low[1], low[2]),
        line(low[3], low[2]),
        line(low[0], low[3]),
    )
    val posts = low.zip(high, line)
    val south = along(BSplineCurve(3, knots, net.map { it.first() }), high[0], high[1])
    val north = along(BSplineCurve(3, knots, net.map { it.last() }), high[3], high[2])
    val west = along(BSplineCurve(2, ACROSS, net.first()), high[0], high[3])
    val east = along(BSplineCurve(2, ACROSS, net.last()), high[1], high[2])
    val (on, back) = { edge: Edge -> Coedge(edge, true) } to { edge: Edge -> Coedge(edge, false) }
    val lifted = net.map { row -> row.map { it + Vec3.Z * lift } }
    val top = if (turned) {
        BSplineSurface(2, 3, ACROSS, knots, ys.indices.map { j -> lifted.map { it[j] } })
    } else {
        BSplineSurface(3, 2, knots, ACROSS, lifted)
    }
    return Body(
        listOf(
            face("top", top, on(south), on(east), back(north), back(west), sameSense = !turned),
            face("bottom", Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.X)), on(lowWest), on(lowNorth), back(lowEast), back(lowSouth)),
            face("south", Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), on(lowSouth), on(posts[1]), back(south), back(posts[0])),
            face("east", Plane(Frame(low[1].position, Vec3.Y, Vec3.Z)), on(lowEast), on(posts[2]), back(east), back(posts[1])),
            face("north", Plane(Frame(low[3].position, Vec3.Z, Vec3.X)), back(lowNorth), on(posts[3]), on(north), back(posts[2])),
            face("west", Plane(Frame(Vec3.ZERO, Vec3.Z, Vec3.Y)), back(lowWest), on(posts[0]), on(west), back(posts[3])),
        ),
    )
}

/** A quadratic once round over three pieces: a drop whose two ends meet at the origin in a square corner. */
private val ROUND = listOf(0.0, 0.0, 0.0, 1.0, 2.0, 3.0, 3.0, 3.0)
private val DROP = listOf(Vec2(0.0, 0.0), Vec2(8.0, -8.0), Vec2(20.0, 0.0), Vec2(8.0, 8.0), Vec2(0.0, 0.0))
private const val DROP_HEIGHT = 8.0

private fun dropOutline(z: Double) = BSplineCurve(2, ROUND, DROP.map { Vec3(it.x, it.y, z) })

/**
 * A prism over the drop: its side one face on a surface closed in u, whose seam, a line used both ways, is the drop's
 * corner. The surface turns there though no knot inside its span says so.
 */
private fun dropPrism(): Body {
    val (low, high) = dropOutline(0.0) to dropOutline(DROP_HEIGHT)
    val side = BSplineSurface(2, 1, ROUND, listOf(0.0, 0.0, 1.0, 1.0), low.points.zip(high.points) { a, b -> listOf(a, b) })
    val (foot, head) = Vertex(Vec3.ZERO) to Vertex(Vec3(0.0, 0.0, DROP_HEIGHT))
    val (lowEdge, highEdge) = Edge(low, low.from, low.to, foot, foot) to Edge(high, high.from, high.to, head, head)
    val seam = Edge(Line(Vec3.ZERO, Vec3.Z), 0.0, DROP_HEIGHT, foot, head)
    return Body(
        listOf(
            face("side", side, Coedge(lowEdge, true), Coedge(seam, true), Coedge(highEdge, false), Coedge(seam, false)),
            face("bottom", Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.X)), Coedge(lowEdge, false)),
            face("top", Plane(Frame(Vec3(0.0, 0.0, DROP_HEIGHT), Vec3.X, Vec3.Y)), Coedge(highEdge, true)),
        ),
    )
}

/**
 * B-spline faces as a file brings them. Their pieces may only meet at a knot written as often as the degree: a ridge,
 * where the surface itself turns a corner, or a smooth surface whose parameters alone change speed there. And their
 * edges lie on them only to the file's accuracy.
 */
class BSplineFileSurfacesTest {
    private val chord = 0.01

    private fun top(body: Body) = checkNotNull(body.faceNamed(FaceName("top")))

    /** Parameters on, beside and well away from the knot at [crease], across the face. */
    private fun around(crease: Double) = listOf(0.3, crease - 1e-3, crease - 1e-9, crease, crease + 1e-9, crease + 1e-3, crease + 0.6)
        .flatMap { u -> listOf(0.1, 0.5, 0.93).map { v -> Vec2(u, v) } }

    private fun assertLocatedAndFound(body: Body, crease: Double) {
        val face = top(body)
        around(crease).forEach { uv ->
            val p = face.surface.point(uv)
            assertNear(p, face.surface.point(face.surface.parameters(p)), 1e-9, "the point at $uv is found")
            assertNear(0.0, face.surface.signedDistance(p), 1e-9, "the point at $uv is on the surface")
            assertEquals(Containment.INSIDE, face.locate(p, Tolerance.DEFAULT), "the point at $uv is in the face")
        }
        assertEquals(Containment.OUTSIDE, face.locate(Vec3(WIDTH / 2.0, DEPTH + 1.0, 3.0), Tolerance.DEFAULT), "a point beyond the face")
    }

    /** The mesh closes, holds the solid's volume within its area times the chord and its area nearly, and no triangle of the top strays from it by more than twice the chord. */
    private fun assertMeshed(body: Body) {
        val exact = body.properties
        val mesh = Tessellator(chord).mesh(body).orThrow()
        mesh.edges.forEach { polyline ->
            mesh.faces.filter { polyline.edge in it.face.edges }.forEach { owner ->
                polyline.points.forEach { p ->
                    assertTrue(owner.positions.any { it.distanceTo(p) < 1e-9 }, "${owner.face.name} lacks an edge point $p")
                }
            }
        }
        val triangles = mesh.faces.flatMap { face ->
            (face.triangles.indices step 3).map { t -> face.face to (0 until 3).map { face.positions[face.triangles[t + it]] } }
        }
        val area = triangles.sumOf { (_, c) -> ((c[1] - c[0]) cross (c[2] - c[0])).length / 2 }
        val volume = triangles.sumOf { (_, c) -> (c[0] dot (c[1] cross c[2])) / 6 }
        assertTrue(abs(area - exact.area) / exact.area < 2e-3, "area $area against ${exact.area}")
        // No point of the mesh lies further than the chord from the surface, so nor does more volume lie between them
        // than the surface's area that far deep: a tenth of a percent was asked of a corner a hundredth of the prism,
        // and was met only while each edge was cut finer than its bend needs.
        assertTrue(abs(volume - exact.volume) <= exact.area * chord, "volume $volume against ${exact.volume}")
        val onTop = triangles.filter { it.first.surface is BSplineSurface }
        // A triangle laid across a ridge strays most along its sides, so their middles are measured with its centre.
        onTop.forEach { (face, corners) ->
            val measured =
                listOf((corners[0] + corners[1] + corners[2]) / 3.0) + corners.indices.map { (corners[it] + corners[(it + 1) % 3]) / 2.0 }
            val stray = measured.maxOf { abs(face.surface.signedDistance(it)) }
            assertTrue(stray <= 2 * chord, "a triangle strays $stray from ${face.name}")
        }
        onTop.groupBy {
            it.first
        }.forEach { (face, its) -> assertTrue(its.size < MOST_TRIANGLES, "${face.name} takes ${its.size} triangles") }
    }

    @Test
    fun aSquareHoleAcrossTheRidgeTakesItsKnotsVolume() {
        val body = blockUnder(UNEVEN, RIDGE)
        val surface = top(body).surface
        // The hole spans x from 1.5 to 2.5 and y from 1 to 2: u from 0.75 to the ridge at 1, at 2 mm a unit, and on to 1.5 at 1 mm a unit.
        val under = listOf(Triple(0.75, 1.0, 2.0), Triple(1.0, 1.5, 1.0)).sumOf { (from, to, speed) ->
            gauss3(from, to) { u -> gauss3(1.0 / 3.0, 2.0 / 3.0) { v -> surface.point(Vec2(u, v)).z } } * speed * DEPTH
        }
        val holed = Booleans.subtract(body, box(1.0, 1.0, 9.0, Vec3(1.5, 1.0, -0.5))).orThrow()
        assertNear(volumeUnder(RIDGE) - under, checkedProperties(holed).volume, 1e-9, "holed volume")
        assertTrue(holed.faces.any { it.surface is BSplineSurface && it.loops.size == 2 }, "the top keeps one face, the hole in it")
        assertMeshed(holed)
    }

    /** The same hole through the same roof, its surface's parameters the other way about: the crease lies along v. */
    @Test
    fun aSquareHoleAcrossARidgeAlongVTakesItsKnotsVolume() {
        val body = blockUnder(UNEVEN, RIDGE, turned = true)
        assertNear(volumeUnder(RIDGE), checkedProperties(body).volume, 1e-9, "volume")
        val surface = top(body).surface
        val under = listOf(Triple(0.75, 1.0, 2.0), Triple(1.0, 1.5, 1.0)).sumOf { (from, to, speed) ->
            gauss3(from, to) { v -> gauss3(1.0 / 3.0, 2.0 / 3.0) { u -> surface.point(Vec2(u, v)).z } } * speed * DEPTH
        }
        val holed = Booleans.subtract(body, box(1.0, 1.0, 9.0, Vec3(1.5, 1.0, -0.5))).orThrow()
        assertNear(volumeUnder(RIDGE) - under, checkedProperties(holed).volume, 1e-9, "holed volume")
        assertMeshed(holed)
    }

    /** A cutter's side lies in the plane of the ridge: the ridge is itself the cut's edge there, with no point where it crosses. */
    @Test
    fun aHoleWhoseSideLiesAlongTheRidgeTakesItsKnotsVolume() {
        val body = blockUnder(UNEVEN, RIDGE)
        val surface = top(body).surface
        // The hole spans x from 2, under the ridge, to 3 and y from 1 to 2: u from 1 to 2 at 1 mm a unit.
        val under = gauss3(1.0, 2.0) { u -> gauss3(1.0 / 3.0, 2.0 / 3.0) { v -> surface.point(Vec2(u, v)).z } } * DEPTH
        val holed = Booleans.subtract(body, box(1.0, 1.0, 9.0, Vec3(2.0, 1.0, -0.5))).orThrow()
        assertNear(volumeUnder(RIDGE) - under, valid(holed).volume, 1e-9, "holed volume")
        assertMeshed(holed)
    }

    /** Two roofs, one moved off the other: each surface's ridge crosses the other surface, and the two tops cross each other. */
    @Test
    fun twoRidgedTopsCrossEachOther() {
        val block = blockUnder(UNEVEN, RIDGE)
        val other = block.transformed(Transform.translation(Vec3(1.0, 0.7, 0.3)))
        val whole = volumeUnder(RIDGE)
        val shared = checkedProperties(Booleans.intersect(block, other).orThrow())
        val rest = checkedProperties(Booleans.subtract(block, other).orThrow())
        val both = Booleans.union(block, other).orThrow()
        assertNear(whole, shared.volume + rest.volume, 1e-7, "the shared part and the rest")
        assertNear(2 * whole, checkedProperties(both).volume + shared.volume, 1e-7, "both and the shared part")
        assertMeshed(both)
    }

    /**
     * The properties of a solid that passes the check. Its reflection is not compared: the middle of the seam lies on the
     * corner, where the surface has two normals and none to compare.
     */
    private fun valid(body: Body): MassProperties {
        assertEquals(emptyList(), BodyCheck.findings(body), "the check of the solid")
        return MassProperties.of(body)
    }

    /** A surface closed in u whose seam is a corner: a cut across the seam turns the corner with it. */
    @Test
    fun aCutAcrossASeamThatIsACornerSplitsTheSolid() {
        val body = dropPrism()
        val outline = dropOutline(0.0)
        // The drop's area is the integral of x dy round it, a cubic over each piece.
        val area = listOf(0.0, 1.0, 2.0, 3.0).zipWithNext { a, b ->
            gauss3(a, b) { u -> outline.point(u).x * outline.derivative(u).y }
        }.sum()
        assertNear(area * DROP_HEIGHT, valid(body).volume, 1e-9, "volume")
        val side = checkNotNull(body.faceNamed(FaceName("side")))
        assertTrue(
            side.surface.normal(Vec2(1e-9, 0.5)).distanceTo(side.surface.normal(Vec2(3.0 - 1e-9, 0.5))) > 0.5,
            "the seam is a corner",
        )
        assertEquals(Containment.INSIDE, side.locate(side.surface.point(Vec2(2.9, 0.4)), Tolerance.DEFAULT))
        assertMeshed(body)

        // A cutter across the seam through half the prism's height: its top and bottom cross the seam, and it holds the corner.
        val corner = Booleans.intersect(body, box(8.0, 8.0, 4.0, Vec3(-4.0, -4.0, 2.0))).orThrow()
        assertTrue(valid(corner).volume > 1.0, "the corner holds ${valid(corner).volume}")
        assertMeshed(corner)
        // What is left keeps the side's two rings, the notch a hole between them over the seam.
        val pocketed = Booleans.subtract(body, box(8.0, 8.0, 4.0, Vec3(-4.0, -4.0, 2.0))).orThrow()
        assertNear(area * DROP_HEIGHT, valid(corner).volume + valid(pocketed).volume, 1e-9, "the corner and the rest")
        assertMeshed(pocketed)
        // The same through the whole height takes twice as much, and what is left with it makes the whole.
        val through = box(8.0, 8.0, 10.0, Vec3(-4.0, -4.0, -1.0))
        val shared = valid(Booleans.intersect(body, through).orThrow())
        assertNear(2 * valid(corner).volume, shared.volume, 1e-9, "the corner through the whole height")
        val notched = Booleans.subtract(body, through).orThrow()
        assertNear(area * DROP_HEIGHT, shared.volume + valid(notched).volume, 1e-9, "the shared part and the rest")
        assertMeshed(notched)
    }

    /** A round hole across the ridge: its edge on the top crosses the ridge twice, and is parted there. */
    @Test
    fun aRoundHoleAcrossTheRidgeTakesItsKnotsVolume() {
        val body = blockUnder(UNEVEN, RIDGE)
        val surface = top(body).surface
        // Along x = 2 + 0.6 sin(a) the height is a polynomial of a's sine and cosine either side of the ridge, at a = 0:
        // many small steps of the rule in a take it to its last digits. u runs at 2 mm a unit up to the ridge, 1 mm past it.
        val under = listOf(-PI / 2, 0.0, PI / 2).zipWithNext { from, to ->
            (0 until ROUND_STEPS).sumOf { step ->
                gauss3(from + (to - from) * step / ROUND_STEPS, from + (to - from) * (step + 1) / ROUND_STEPS) { a ->
                    val (x, reach) = 2.0 + 0.6 * sin(a) to 0.6 * cos(a)
                    val u = if (x < 2.0) x / 2.0 else x - 1.0
                    gauss3(1.5 - reach, 1.5 + reach) { y -> surface.point(Vec2(u, y / DEPTH)).z } * reach
                }
            }
        }.sum()
        val drill = cylinder(0.6, 9.0, Frame(Vec3(2.0, 1.5, -0.5), Vec3.X, Vec3.Y))
        val holed = Booleans.subtract(body, drill).orThrow()
        assertNear(volumeUnder(RIDGE) - under, checkedProperties(holed).volume, 1e-9, "holed volume")
        assertMeshed(holed)
    }

    /** Three-point Gauss–Legendre: exact for a polynomial of degree five. */
    private fun gauss3(from: Double, to: Double, f: (Double) -> Double): Double {
        val (middle, half) = (from + to) / 2 to (to - from) / 2
        val reach = half * sqrt(0.6)
        return half * (5.0 * f(middle - reach) + 8.0 * f(middle) + 5.0 * f(middle + reach)) / 9.0
    }

    @Test
    fun aRidgeInsideAFaceIsLocatedIntegratedAndMeshed() {
        // Over the uneven knots no edge's middle lies on the ridge, where the surface has two normals and none to compare.
        val body = blockUnder(UNEVEN, RIDGE)
        assertNear(volumeUnder(RIDGE), checkedProperties(body).volume, 1e-9, "volume")
        assertLocatedAndFound(body, 1.0)
        val surface = top(body).surface
        // The surface turns a corner along the knot: its normals either side of it differ.
        assertTrue(surface.normal(Vec2(1.0 - 1e-9, 0.5)).distanceTo(surface.normal(Vec2(1.0 + 1e-9, 0.5))) > 0.5, "the ridge is a crease")
        // A point above the ridge is nearest the ridge itself.
        val above = surface.point(Vec2(1.0, 0.5)) + Vec3.Z * 0.2
        assertNear(1.0, surface.parameters(above).x, 1e-6, "the ridge is nearest a point above it")
        assertMeshed(body)
    }

    @Test
    fun aSmoothSurfaceInTwoPiecesIsLocatedIntegratedAndMeshed() {
        val body = blockUnder(EVEN, HUMP)
        assertNear(volumeUnder(HUMP), checkedProperties(body).volume, 1e-9, "volume")
        assertLocatedAndFound(body, 1.0)
        val surface = top(body).surface
        assertNear(surface.normal(Vec2(1.0 - 1e-9, 0.5)), surface.normal(Vec2(1.0 + 1e-9, 0.5)), 1e-7, "it is smooth across the knot")
        assertMeshed(body)
    }

    @Test
    fun aSmoothSurfaceWhoseParameterChangesSpeedIsTheSameSolid() {
        val body = blockUnder(UNEVEN, HUMP)
        assertNear(volumeUnder(HUMP), checkedProperties(body).volume, 1e-9, "volume")
        assertNear(blockUnder(EVEN, HUMP).properties.area, body.properties.area, 1e-9, "area")
        assertLocatedAndFound(body, 1.0)
        val surface = top(body).surface
        val (before, after) = surface.derivatives(Vec2(1.0 - 1e-9, 0.5)).first to surface.derivatives(Vec2(1.0 + 1e-9, 0.5)).first
        assertNear(2.0, before.length / after.length, 1e-6, "the parameter runs half as fast past the knot")
        assertMeshed(body)
    }

    /** The check takes the file's accuracy; locating, integrating and meshing go on as ever. */
    @Test
    fun edgesOffTheirFaceByAFilesAccuracyAreAcceptedAtThatAccuracy() {
        val body = blockUnder(UNEVEN, HUMP, lift = 5e-5)
        assertTrue(BodyCheck.findings(body).any { "off top" in it.message }, "the model's own accuracy finds the gap")
        assertEquals(emptyList(), BodyCheck.findings(body, Tolerance(linear = 1e-4)))
        // The gap, 5e-5 over a top of 12 mm², holds less than a thousandth of a cubic millimetre.
        assertNear(volumeUnder(HUMP), body.properties.volume, 3e-5, "volume")
        assertEquals(Containment.INSIDE, top(body).locate(top(body).surface.point(Vec2(1.9, 0.9)), Tolerance.DEFAULT))
        assertMeshed(body)
    }

    private companion object {
        /** A top 4 by 3 within a hundredth of a millimetre takes a few hundred triangles; many times that is a mesh gone astray. */
        const val MOST_TRIANGLES = 2_000
    }
}
