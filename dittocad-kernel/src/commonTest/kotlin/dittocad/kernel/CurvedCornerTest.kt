package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Ball corners where fillets on curved faces meet fillets on planes. */
class CurvedCornerTest {
    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b))

    /** A disc of radius [big] about the origin cut by the chord y = −[cut], extruded [height] high: a D. */
    private fun dShape(big: Double, cut: Double, height: Double): Body {
        val half = sqrt(big * big - cut * cut)
        val outline = listOf(Segment.LineTo(Vec2(half, -cut)), Segment.ArcTo(Vec2(-half, -cut), Vec2(0.0, 0.0), counterclockwise = true))
        return Solids.extrude(Profile(ProfileLoop.Path(Vec2(-half, -cut), outline)), Frame.WORLD, height, "d").orThrow()
    }

    /** Every edge of [patch] meets the face beyond it without a crease. */
    private fun assertSmooth(body: Body, patch: Face) {
        for (edge in patch.edges) {
            val neighbour = body.faces.single { it !== patch && edge in it.edges }
            for (t in (1..9).map { edge.start + (edge.end - edge.start) * it / 10 }) {
                val p = edge.curve.point(t)
                assertTrue(
                    (patch.normalAt(p) - neighbour.normalAt(p)).length < 1e-7,
                    "the corner meets ${neighbour.name} at an angle at $p",
                )
            }
        }
    }

    /**
     * A D with its top rim, arc and chord, and its two upright corners filleted: at each top corner the ball touching the
     * top, the flat side and the round one ends all three fillets. A convex prism rounded so is its core, the D shrunk by
     * the radius and lowered by it, grown by the ball and cut at the floor: below the top's fillets each slice is the
     * core grown by r, A + P r + π r², and across them the core grown by √(r² − w²).
     */
    @Test
    fun aDsTopRimAndUprightCornersFilletedMeetInBallsOnTheRoundSide() {
        val (big, cut, height, r) = listOf(10.0, 6.0, 10.0, 1.5)
        val body = dShape(big, cut, height)
        val all = edge(body, "d.top", "d.side0") + edge(body, "d.top", "d.side1") + edge(body, "d.side0", "d.side1")
        assertEquals(4, all.size)
        val result = Blends.fillet(body, all, r, "f").orThrow()
        val (radius, chord) = (big - r) to (cut - r)
        val turn = acos(chord / radius)
        val area = PI * radius * radius - (radius * radius * turn - chord * sqrt(radius * radius - chord * chord))
        val perimeter = 2 * sqrt(radius * radius - chord * chord) + radius * (2 * PI - 2 * turn)
        val expected = (height - r) * (area + perimeter * r + PI * r * r) + area * r + perimeter * PI * r * r / 4 + 2 * PI * r * r * r / 3
        assertNear(expected, checkedProperties(result).volume, what = "the core grown by the ball")
        val balls = result.faces.filter { it.surface is Sphere }
        assertEquals(2, balls.size)
        balls.forEach { assertSmooth(result, it) }
    }

    private fun meshVolume(body: Body, tessellator: Tessellator = Tessellator()): Double =
        tessellator.mesh(body).orThrow().faces.sumOf { face ->
            (face.triangles.indices step 3).sumOf { t ->
                val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
                (p dot (q cross w)) / 6
            }
        }

    /** The solid is valid and its meshes close on its exact volume, the finer the closer. */
    private fun assertMeshesConverge(body: Body) {
        val volume = checkedProperties(body).volume
        val coarse = abs(meshVolume(body) / volume - 1)
        val fine = abs(meshVolume(body, Tessellator(chordTolerance = 0.001)) / volume - 1)
        assertTrue(coarse < 2e-3 && fine < coarse / 4, "mesh volume off by $coarse, then $fine")
    }

    /**
     * A D's top rim arc filleted with one upright corner: both blends roll on the round side, so they meet across it, the
     * torus and the upright's cylinder touching where their contacts on the round side cross and parting along the branch
     * of their meeting from there down to the top's edge with the flat side.
     */
    @Test
    fun aRimArcAndAnUprightFilletMeetAcrossTheRoundSide() {
        val body = dShape(10.0, 6.0, 10.0)
        val corner = edge(body, "d.top", "d.side1") + edge(body, "d.side0", "d.side1").maxBy { it.midpoint.x }
        val result = Blends.fillet(body, corner, 1.5, "f").orThrow()
        assertTrue(checkedProperties(result).volume < checkedProperties(body).volume, "the fillets take material")
        assertMeshesConverge(result)
    }

    /**
     * A D whose flat side leans back, its top rim filleted, arc and chord: at each corner the arc's ball meets the round
     * side a radius down while the chord's meets the leaning side lower, so they reach the side edge unevenly; the
     * seam ends on the nearer one's contact and the leaning side cuts the farther one on.
     */
    @Test
    fun aRimArcAndAChordFilletMeetingUnevenlyAreCutOnByTheSide() {
        val leaning = Booleans.subtract(
            dShape(10.0, 6.0, 10.0),
            box(40.0, 20.0, 40.0, Vec3(-20.0, -20.0, -10.0), "lean")
                .transformed(Transform.translation(Vec3(0.0, -6.0, 0.0)) after Transform.rotation(Vec3.X, -0.3)),
        ).orThrow()
        val rim = edge(leaning, "d.top", "d.side1") + edge(leaning, "d.top", "lean.side2")
        assertEquals(2, rim.size)
        val result = Blends.fillet(leaning, rim, 1.5, "f").orThrow()
        assertTrue(checkedProperties(result).volume < checkedProperties(leaning).volume, "the fillets take material")
        assertMeshesConverge(result)
    }
}
