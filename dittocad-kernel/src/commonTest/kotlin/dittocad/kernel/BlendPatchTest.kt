package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The fillets' radius on the block's top and upright edges. */
private const val ROUND = 3.0

/** The share of a right angle each wall is drafted by: five degrees. */
private const val DRAFT = PI / 36

/**
 * A file's patch where rounds meet at a corner, a B-spline as Plaque de base's are, made anew when a face it runs
 * into moves: the drafted block's top moved, the rounds along its top are made anew against the walls that stay, the
 * upright rounds stay, and each corner patch between them is made anew between where they then lie. The block's
 * corners are balls the fillets left, written as B-splines that are the same spheres: so the solid made anew can be
 * held to the one made from the balls themselves.
 */
class BlendPatchTest {
    private val rounded: Body = run {
        val sides = (0..3).map { FaceName("box.side$it") }.toSet()
        val drafted = Shells.draft(box(40.0, 30.0, 20.0), sides, DRAFT, Frame.WORLD).orThrow()
        val bottom = drafted.faces.single { it.name == FaceName("box.bottom") }
        Blends.fillet(drafted, drafted.edges.filter { it !in bottom.edges }, ROUND, "f").orThrow()
    }

    /** [rounded] with each ball written as a B-spline. */
    private val filed: Body = Body(
        rounded.faces.map { face ->
            val sphere = face.surface as? Sphere ?: return@map face
            val middle = (face.edges.map { it.midpoint }.reduce(Vec3::plus) / face.edges.size.toDouble() - sphere.frame.origin).normalized()
            // The sphere's seam and poles lie away from the patch: it is found at the middle of the surface's parameters.
            val written = sphereAsBSpline(sphere.frame.origin, sphere.radius, middle * -1.0)
            val at = face.edges.first().midpoint
            Face(written, (written.normal(written.parameters(at)) dot face.normalAt(at)) > 0.0, face.loops, face.name)
        },
    )

    /** Its rims circles, each patch is made anew as the ball it is ([BallPatchMoveTest]); with B-spline rims, as a patch, below. */
    @Test
    fun aCornerPatchIsMadeAnewBetweenTheRoundsAMoveMakesAnew() {
        val patches = filed.faces.filter { it.surface is BSplineSurface }.map { it.name }.toSet()
        assertEquals(4, patches.size, "the block's corner patches")
        listOf(0.005, -0.005, 0.5).forEach { distance ->
            val moved = Shells.moveFace(filed, FaceName("box.top"), distance).orThrow()
            val properties = checkedProperties(moved)
            // A patch with a circle among its rims is known for the ball it is, and made anew as that sphere.
            assertEquals(patches, moved.faces.filter { it.surface is Sphere }.map { it.name }.toSet(), "balls after $distance")
            val balls = Shells.moveFace(rounded, FaceName("box.top"), distance).orThrow().properties
            assertNear(balls.volume, properties.volume, 1e-9, "the volume moved $distance, beside the block whose corners are balls:")
        }
    }

    /** [filed] with each edge of a corner patch written as a B-spline, the same arc, as a file may give a patch's rims. */
    private val wired: Body = run {
        val arcs = filed.faces.filter { it.surface is BSplineSurface }.flatMap { it.edges }.distinct()
            .associateWith { edge -> Edge(arcAsBSpline(edge), 0.0, 1.0, edge.startVertex, edge.endVertex) }
        Body(
            filed.faces.map { face ->
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(arcs[it.edge] ?: it.edge, it.forward) }) }
                Face(face.surface, face.forward, loops, face.name)
            },
        )
    }

    @Test
    fun aCornerPatchWhoseRimsAreBSplinesIsMadeAnewBetweenTheRounds() {
        assertEquals(12, wired.edges.count { it.curve is BSplineCurve }, "the patches' rims")
        listOf(0.005, -0.005, 0.5).forEach { distance ->
            val moved = Shells.moveFace(wired, FaceName("box.top"), distance).orThrow()
            val balls = Shells.moveFace(rounded, FaceName("box.top"), distance).orThrow().properties
            assertNear(balls.volume, checkedProperties(moved).volume, 1e-9, "the volume moved $distance, beside the balls' block:")
        }
    }

    @Test
    fun aRebuiltCornerPatchStaysTangentToItsSmoothNeighbours() {
        val patchNames = wired.faces.filter { it.surface is BSplineSurface }.map { it.name }.toSet()
        for (faceName in listOf(FaceName("box.top"), FaceName("box.side0"))) {
            for (distance in listOf(0.5, -0.5)) {
                val moved = Shells.moveFace(wired, faceName, distance).orThrow()
                assertEquals(emptyList(), BodyCheck.findings(moved), "clean solid after moving $faceName by $distance")
                assertSmoothPatchRims(moved, patchNames)
            }
        }
    }

    private fun assertSmoothPatchRims(moved: Body, patchNames: Set<FaceName>) {
        for (patch in moved.faces.filter { it.name in patchNames }) {
            for (edge in patch.edges) {
                val beside = moved.facesOf[edge].orEmpty().single { it !== patch }
                for (frac in listOf(0.25, 0.5, 0.75)) {
                    val at = edge.curve.point(edge.start + (edge.end - edge.start) * frac)
                    val deg = acos((patch.normalAt(at) dot beside.normalAt(at)).coerceIn(-1.0, 1.0)) * 180.0 / PI
                    assertTrue(deg < 0.1, "expected smooth join along ${patch.name}/${beside.name}, got $deg deg")
                }
            }
        }
    }
}

/**
 * The sphere about [centre] of [radius] as a rational B-spline of degree 2 each way, its seam where [seam] points
 * from the centre and its poles square to that: a circle of nine control points revolved about a half circle of five.
 */
private fun sphereAsBSpline(centre: Vec3, radius: Double, seam: Vec3): BSplineSurface {
    val x = seam.normalized()
    val y = x.anyPerpendicular()
    val z = x cross y
    val half = sqrt(0.5)
    val round = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
    val profile = listOf(0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0)
    val roundWeights = List(round.size) { if (it % 2 == 0) 1.0 else half }
    val profileWeights = List(profile.size) { if (it % 2 == 0) 1.0 else half }
    return BSplineSurface(
        2,
        2,
        listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0),
        listOf(0.0, 0.0, 0.0, 0.5, 0.5, 1.0, 1.0, 1.0),
        round.map { (a, b) -> profile.map { (out, up) -> centre + (x * (out * a) + y * (out * b) + z * up) * radius } },
        roundWeights.map { a -> profileWeights.map { b -> a * b } },
    )
}

/** [edge]'s arc, a piece of a circle under a half turn, as a rational B-spline of degree 2 over 0 to 1. */
private fun arcAsBSpline(edge: Edge): BSplineCurve {
    val circle = edge.curve as Circle
    val half = (edge.end - edge.start) / 2.0
    val middle = circle.frame.origin + (circle.point(edge.start + half) - circle.frame.origin) / cos(half)
    val points = listOf(circle.point(edge.start), middle, circle.point(edge.end))
    return BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), points, listOf(1.0, cos(half), 1.0))
}
