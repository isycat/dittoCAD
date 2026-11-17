package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Corners where two or three chamfers or fillets meet on cones, tori and cylinders, and where blends of both kinds meet
 * on a pocket's curved wall: each is made, and the result is a valid solid that took material at a convex corner and
 * added it at a concave one.
 */
class CurvedVertexBlendTest {
    private val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
    private val origin = Vec2(0.0, 0.0)

    /** A D: a disc of radius 10 cut by the chord y = −6. */
    private fun dProfile(): Profile {
        val half = sqrt(100.0 - 36.0)
        return Profile(
            ProfileLoop.Path(Vec2(-half, -6.0), listOf(Segment.LineTo(Vec2(half, -6.0)), Segment.ArcTo(Vec2(-half, -6.0), origin, true))),
        )
    }

    /** [body] with everything below y = [y] cut away, leaving a flat side. */
    private fun flattened(body: Body, y: Double) =
        Booleans.subtract(body, box(60.0, 30.0, 60.0, Vec3(-30.0, y - 30.0, -20.0), "flat")).orThrow()

    private fun revolved(outline: List<Segment>, name: String) =
        Solids.revolve(Profile(ProfileLoop.Path(origin, outline)), upright, Axis2(origin, Vec2(0.0, 1.0)), 2 * PI, name).orThrow()

    /** A frustum, radius 10 at its foot and 8 at its top, 10 high, with a flat side. */
    private fun cone() = flattened(
        revolved(
            listOf(
                Segment.LineTo(Vec2(10.0, 0.0)),
                Segment.LineTo(Vec2(8.0, 10.0)),
                Segment.LineTo(Vec2(0.0, 10.0)),
                Segment.LineTo(origin),
            ),
            "cone",
        ),
        -5.0,
    )

    /** A barrel whose side bulges along an arc, a torus, with a flat side. */
    private fun barrel() = flattened(
        revolved(
            listOf(
                Segment.LineTo(Vec2(8.0, 0.0)),
                Segment.ArcTo(Vec2(8.0, 10.0), Vec2(2.0, 5.0), true),
                Segment.LineTo(Vec2(0.0, 10.0)),
                Segment.LineTo(origin),
            ),
            "barrel",
        ),
        -5.0,
    )

    /** An upright cylinder topped by a lying one, with a flat side: three curved edges at each top corner. */
    private fun crossedCylinders() = flattened(
        Booleans.intersect(
            cylinder(10.0, 30.0, name = "z"),
            cylinder(15.0, 40.0, Frame.fromZ(Vec3(-20.0, 0.0, 0.0), Vec3.X), "x"),
        ).orThrow(),
        -6.0,
    )

    /** A D whose round side is a B-spline, a cubic bulging out from its flat side y = −5, 10 high. */
    private fun splined(): Body {
        val bulge = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            listOf(Vec3(8.0, -5.0, 0.0), Vec3(12.0, 9.0, 0.0), Vec3(-12.0, 9.0, 0.0), Vec3(-8.0, -5.0, 0.0)),
        )
        val outline = listOf(Segment.LineTo(Vec2(8.0, -5.0)), Segment.CurveTo(Vec2(-8.0, -5.0), bulge))
        return Solids.extrude(Profile(ProfileLoop.Path(Vec2(-8.0, -5.0), outline)), Frame.WORLD, 10.0, "s").orThrow()
    }

    /** A block with a D-shaped pocket 9 deep: concave corners at its floor, both kinds at its rim. */
    private fun pocket() = Booleans.subtract(
        box(30.0, 30.0, 15.0, Vec3(-15.0, -15.0, 0.0), "block"),
        Solids.extrude(dProfile(), Frame(Vec3(0.0, 0.0, 6.0), Vec3.X, Vec3.Y), 20.0, "p").orThrow(),
    ).orThrow()

    private fun edgesAt(body: Body, near: Vec3): List<Edge> {
        val vertex = body.edges.flatMap { listOf(it.startVertex, it.endVertex) }.minBy { it.position.distanceTo(near) }
        return body.edges.filter { it.startVertex === vertex || it.endVertex === vertex }
    }

    private companion object {
        /** How far a default mesh's volume may lie from the solid's, as for the ball corners ([CurvedCornerTest]). */
        const val MESH_OFF = 2e-3
    }

    private fun meshVolume(body: Body, tessellator: Tessellator) = tessellator.mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
            (p dot (q cross w)) / 6
        }
    }

    /** The blend is made, valid, takes material at a convex corner or adds it at a concave one, and meshes onto its volume. */
    private fun assertMade(body: Body, outcome: Outcome<Body>, takes: Boolean, what: String) {
        val result = (outcome as? Outcome.Done)?.value ?: error("$what: ${(outcome as Outcome.Failed).failure.message}")
        val (before, after) = checkedProperties(body).volume to checkedProperties(result).volume
        assertTrue(if (takes) after < before else after > before, "$what: the volume went from $before to $after")
        val off = abs(meshVolume(result, Tessellator()) / after - 1)
        assertTrue(off < MESH_OFF, "$what: the mesh's volume is off by $off")
    }

    /** Three chamfers at a corner, and each two of them, on bodies whose faces there are curved. */
    @Test
    fun chamfersMeetAtCornersOfCurvedFaces() {
        listOf(
            Triple("cone", cone(), Vec3(7.0, -5.0, 10.0)),
            Triple("barrel", barrel(), Vec3(7.0, -5.0, 10.0)),
            Triple("crossed cylinders", crossedCylinders(), Vec3(8.0, -6.0, 13.7)),
        ).forEach { (what, body, corner) ->
            val edges = edgesAt(body, corner)
            assertMade(body, Blends.chamfer(body, edges, 1.0, "c"), takes = true, "$what, three chamfers")
            edges.indices.forEach { skip ->
                assertMade(
                    body,
                    Blends.chamfer(
                        body,
                        edges.filterIndexed { i, _ ->
                            i != skip
                        },
                        1.0,
                        "c",
                    ),
                    takes = true,
                    "$what, two chamfers",
                )
            }
        }
    }

    /** At a pocket's floor three concave chamfers meet on its round wall; at its rim a convex pair meets a concave one. */
    @Test
    fun chamfersMeetInAPocketsCorners() {
        val body = pocket()
        assertMade(body, Blends.chamfer(body, edgesAt(body, Vec3(8.0, -6.0, 6.0)), 1.0, "c"), takes = false, "floor")
        assertMade(body, Blends.chamfer(body, edgesAt(body, Vec3(8.0, -6.0, 15.0)), 1.0, "c"), takes = true, "rim")
    }

    /**
     * Fillets of both kinds at a pocket's rim, where the round and flat walls meet the top: the concave upright fillet is
     * made first and the convex rim rolls on round it, all three together, the rim's arc with the upright alone, and the
     * rim's chord with the upright alone, where the chord's fillet carried round the upright's stops square to its edge
     * where that runs on into the arc left sharp. The chord's alone stops square to it at both corners, where the round
     * wall turns away from it.
     */
    @Test
    fun filletsOfBothKindsMeetAtAPocketsRim() {
        val body = pocket()
        val edges = edgesAt(body, Vec3(8.0, -6.0, 15.0))
        assertMade(body, Blends.fillet(body, edges, 1.5, "f"), takes = true, "rim and upright")
        val upright = edges.single { abs(it.startVertex.position.z - it.endVertex.position.z) > 1.0 }
        val chord = edges.single { it !== upright && it.curve is Line }
        assertMade(body, Blends.fillet(body, edges - chord, 1.5, "f"), takes = true, "arc and upright")
        assertMade(body, Blends.fillet(body, listOf(chord, upright), 1.5, "f"), takes = true, "chord and upright")
        assertMade(body, Blends.fillet(body, listOf(chord), 1.5, "f"), takes = true, "chord")
    }

    /**
     * Fillets and chamfers on a B-spline face and along a B-spline edge: each of the three edges at a top corner alone,
     * each two, and all three. A ball rolls on the B-spline side's offset, drawn over its parameters, and a chamfer's cut
     * beside the B-spline edge runs on past the edge's end to where the flat side meets it.
     */
    @Test
    fun blendsOnABSplineSideAndEdge() {
        val body = splined()
        val edges = edgesAt(body, Vec3(8.0, -5.0, 10.0))
        val picks = edges.map { listOf(it) } + edges.indices.map { skip -> edges.filterIndexed { i, _ -> i != skip } } + listOf(edges)
        picks.forEach { pick ->
            assertMade(body, Blends.fillet(body, pick, 1.5, "f"), takes = true, "fillet of ${pick.size}")
            assertMade(body, Blends.chamfer(body, pick, 1.0, "c"), takes = true, "chamfer of ${pick.size}")
        }
    }

    /** A fillet along the traced edge where a frustum's cone meets its flat side, alone and with the top's edges. */
    @Test
    fun filletsAlongAConesEdgeWithAFlatSide() {
        val body = cone()
        val edges = edgesAt(body, Vec3(7.0, -5.0, 10.0))
        val traced = edges.single { it.curve !is Line && it.curve !is Circle }
        assertMade(body, Blends.fillet(body, listOf(traced), 1.5, "f"), takes = true, "the traced edge")
        assertMade(body, Blends.fillet(body, edges, 1.5, "f"), takes = true, "three at the corner")
    }
}
