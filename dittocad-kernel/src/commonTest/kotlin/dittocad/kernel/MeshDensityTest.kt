package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * How many triangles a face that bends both ways is drawn in: the work every view, pick and export of it then costs,
 * counted, the same on every machine. Even triangles as large as the tolerance allows are the fewest there can be:
 * one's middle strays a third of its side squared over twice the bend's radius, so each covers √3/4 · 6 · radius ·
 * tolerance where the surface bends alike both ways, and (√3/4 · 3/4) of a chord by a chord where it does not. A mesh
 * may take up to [ALLOWANCE] times as many for its boundary's given pieces and the chart's stretch. Middles of straying
 * triangles alone, put in round after round, took more than twice the fewest for a ball.
 */
class MeshDensityTest {
    private val yAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

    private fun mesh(body: Body): BodyMesh = Tessellator(CHORD).mesh(body).orThrow()

    private fun triangles(mesh: BodyMesh): Int = mesh.faces.sumOf { it.triangles.size / 3 }

    /** How many chords of the tolerance go once round a circle of [radius]. */
    private fun chordsRound(radius: Double): Double = TWO_PI / (4 * asin(sqrt(CHORD / (2 * radius))))

    /** The fewest even triangles over a face [across] chords one way and [along] the other. */
    private fun fewest(across: Double, along: Double): Double = across * along / EVEN_SHARE

    /** No triangle strays from its surface by more than the tolerance, at its middle or at the middle of any of its sides. */
    private fun assertWithinTolerance(mesh: BodyMesh) = mesh.faces.forEach { face ->
        (face.triangles.indices step 3).forEach { t ->
            val (a, b, c) = (0 until 3).map { face.positions[face.triangles[t + it]] }
            listOf("its middle" to (a + b + c) / 3.0, "a side" to (a + b) / 2.0, "a side" to (b + c) / 2.0, "a side" to (c + a) / 2.0)
                .forEach { (where, at) ->
                    val stray = abs(face.face.surface.signedDistance(at))
                    assertTrue(stray <= CHORD * (1 + 1e-9), "a triangle of ${face.face.name} strays $stray at $where")
                }
        }
    }

    @Test
    fun aBallIsDrawnInNearTheFewestTriangles() {
        val radius = 24.6
        val half = ProfileLoop.Path(
            Vec2(0.0, -radius),
            listOf(Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -radius))),
        )
        val mesh = mesh(Solids.revolve(Profile(half), Frame.WORLD, yAxis, TWO_PI, "ball").orThrow())
        // The ball's area over an even triangle's: 4π r² / (√3/4 · 6 r · tolerance).
        val fewest = 4 * PI * radius * radius / (sqrt(3.0) / 4 * 6 * radius * CHORD)
        assertTrue(triangles(mesh) <= ALLOWANCE * fewest, "a ball in ${triangles(mesh)} triangles, the fewest ${fewest.toInt()}")
        assertWithinTolerance(mesh)
    }

    @Test
    fun aRingIsDrawnInNearTheFewestTriangles() {
        listOf(5.0, 1.0).forEach { tube ->
            val round = Profile(ProfileLoop.Round(Vec2(20.0, 0.0), tube))
            val mesh = mesh(Solids.revolve(round, Frame.WORLD, yAxis, TWO_PI, "ring").orThrow())
            val fewest = fewest(chordsRound(20.0 + tube), chordsRound(tube))
            assertTrue(triangles(mesh) <= ALLOWANCE * fewest, "tube $tube: ${triangles(mesh)} triangles, the fewest ${fewest.toInt()}")
            assertWithinTolerance(mesh)
        }
    }

    /**
     * A barrel as a file brings a turned face: a rational quadratic once round in four pieces, a cubic of [pieces] along
     * its axis, bounded by its two end circles and its seam, an edge used both ways. With a [bump], one point of its
     * profile a third of the way along stands out by that: a bead round it a few pieces wide, far tighter than the rest.
     */
    private fun barrel(pieces: Int, bump: Double = 0.0): Body {
        val diagonal = sqrt(0.5)
        val round = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        val knots = cubicKnots(pieces)
        val profile = (0 until pieces + 3).map { j ->
            val beaded = if (j == pieces / 3) bump else 0.0
            (2.0 * j / (pieces + 2) - 1).let { t -> BARREL_LENGTH * (t + 1) / 2 to BARREL_RADIUS - BARREL_WAIST * t * t + beaded }
        }
        val net = round.map { (y, z) -> profile.map { (x, r) -> Vec3(x, r * y, r * z) } }
        val weights = round.indices.map { i -> profile.map { if (i % 2 == 0) 1.0 else diagonal } }
        val surface = BSplineSurface(2, 3, listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0), knots, net, weights)
        val (foot, head) = Vertex(net.first().first()) to Vertex(net.first().last())
        val circle = { x: Double, at: Vertex -> Edge(Circle(Frame(Vec3(x, 0.0, 0.0), Vec3.Y, Vec3.Z), at.position.y), 0.0, TWO_PI, at, at) }
        val seam = BSplineCurve(3, knots, net.first()).let { Edge(it, it.from, it.to, foot, head) }
        val ends = Coedge(circle(0.0, foot), true) to Coedge(circle(BARREL_LENGTH, head), false)
        val uses = listOf(ends.first, Coedge(seam, true), ends.second, Coedge(seam, false))
        return Body(listOf(Face(surface, true, listOf(Loop(uses)), FaceName("side"))))
    }

    @Test
    fun aTurnedBSplineFaceIsDrawnInNearTheFewestTrianglesHoweverManyPiecesItHas() {
        listOf(12, 192).forEach { pieces ->
            val mesh = mesh(barrel(pieces))
            // The chords the mesh itself cuts its seam and its wider end circle in say how the face bends each way.
            val along = mesh.edges.first { it.edge.curve is BSplineCurve }.points.size - 1
            val round = mesh.edges.filter { it.edge.curve is Circle }.maxOf { it.points.size - 1 }
            val fewest = fewest(round.toDouble(), along.toDouble())
            assertTrue(triangles(mesh) <= ALLOWANCE * fewest, "$pieces pieces: ${triangles(mesh)} triangles, the fewest ${fewest.toInt()}")
        }
    }

    /**
     * What a mesh asks of its surface is counted too: each point of it once, for its place and its normal together, each
     * triangle's middle once, and the middle of each side once for the two triangles it parts, and no more of a
     * triangle once it is found to stray.
     */
    @Test
    fun aTurnedBSplineFaceIsMeasuredAFewTimesToEachTriangle() {
        val body = barrel(12)
        val surface = body.faces.single().surface as BSplineSurface
        val mesh = mesh(body)
        assertTrue(
            surface.evaluations <= EVALUATIONS_EACH * triangles(mesh),
            "${surface.evaluations} evaluations of the surface for ${triangles(mesh)} triangles",
        )
    }

    /**
     * A face that bends far more sharply in one place than elsewhere is cut finely there alone: its seam's chords, which
     * follow the profile's bend along it, say how many rows it needs. Cut everywhere as finely as at its bead, the
     * barrel takes forty times as many triangles.
     */
    @Test
    fun aTurnedFaceWithATightBeadIsCutFinelyAtTheBeadAlone() {
        val beaded = mesh(barrel(BEADED_PIECES, BEAD))
        val along = beaded.edges.first { it.edge.curve is BSplineCurve }.points.size - 1
        val round = beaded.edges.filter { it.edge.curve is Circle }.maxOf { it.points.size - 1 }
        val fewest = fewest(round.toDouble(), along.toDouble())
        assertTrue(
            triangles(beaded) <= ALLOWANCE * fewest,
            "the beaded barrel: ${triangles(beaded)} triangles, the fewest ${fewest.toInt()}",
        )
    }

    private companion object {
        const val CHORD = 0.02
        const val BEADED_PIECES = 192

        /** How far the bead stands out of the barrel. */
        const val BEAD = 0.5

        /** The share of a chord by a chord that one even triangle covers: √3/4 · 3/4. */
        const val EVEN_SHARE = 0.32475952641916445

        /** How many evaluations of its surface a mesh may take to each of its triangles. */
        const val EVALUATIONS_EACH = 4.1

        /** How many times the fewest triangles a mesh may take. */
        const val ALLOWANCE = 1.75
        const val BARREL_LENGTH = 55.0
        const val BARREL_RADIUS = 24.6
        const val BARREL_WAIST = 6.0
    }
}
