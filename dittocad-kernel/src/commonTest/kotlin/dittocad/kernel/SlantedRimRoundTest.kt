package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A slanted hole through a block's top, its rim rounded: the round's middle line, where the top and the hole's wall
 * offset by its radius meet, is an ellipse, and the round is the pipe a ball rolled along it sweeps. Moving the top
 * makes the round anew between the moved top and the wall that stays, as a file's round between a flat face and a
 * slanted bore is made anew (Wabeco "21 - Pièce tournante", Chanfrein1.face30, refused as "a round whose middle line
 * becomes a Ellipse of another kind or axis is not made anew yet").
 */
class SlantedRimRoundTest {
    @Test
    fun aTopMovedRemakesTheRoundOfASlantedHolesRimAsTheBlockMadeAfresh() {
        val rimmed = rimmed(TOP)
        listOf(0.5, -0.5, 0.05, -0.05, 0.005).forEach { distance ->
            val moved = Shells.moveFace(rimmed, top(rimmed).name, distance).orThrow()
            assertTrue(moved.faces.single { it.name == ROUND }.surface is Pipe, "the round made anew is a pipe, moved $distance")
            assertNear(checkedProperties(rimmed(TOP + distance)).volume, checkedProperties(moved).volume, 1e-9, "moved $distance:")
            val back = Shells.moveFace(moved, top(moved).name, -distance).orThrow()
            assertNear(checkedProperties(rimmed).volume, checkedProperties(back).volume, 1e-9, "moved $distance and back:")
        }
    }

    private fun top(body: Body): Face = body.faces.filter { it.surface is Plane }.maxBy { it.bounds.max.z }

    /**
     * A block whose top lies at [height], a hole through it slanted [SLANT] from upright along a fixed axis, the rim
     * where the hole meets the top rounded at [RADIUS].
     */
    private fun rimmed(height: Double): Body {
        val axis = Vec3(sin(SLANT), 0.0, cos(SLANT))
        val frame = Frame(Vec3(0.0, 0.0, TOP) - axis * LENGTH / 2.0, Vec3(cos(SLANT), 0.0, -sin(SLANT)), Vec3.Y)
        val block = box(SIZE, SIZE, height, Vec3(-SIZE / 2, -SIZE / 2, 0.0), "block")
        val holed = Booleans.subtract(block, cylinder(BORE, LENGTH, frame, "hole")).orThrow()
        val (top, wall) = top(holed) to holed.faces.single { it.surface is Cylinder }
        val rim = top.edges.single { it in wall.edges }
        // The ball's centre runs where the top lowered and the wall widened by the radius meet: an ellipse round the axis.
        val centre = Vec3(0.0, 0.0, TOP) + axis * ((height - RADIUS - TOP) / cos(SLANT))
        val spine = Ellipse(Frame(centre, Vec3.X, Vec3.Y), (BORE + RADIUS) / cos(SLANT), BORE + RADIUS)
        val onTop = Ellipse(Frame(centre + Vec3.Z * RADIUS, Vec3.X, Vec3.Y), spine.major, spine.minor)
        val onWall = ContactCurve(spine, wall.surface)
        val (topEdge, wallEdge) = listOf<Curve>(onTop, onWall).map { curve ->
            Vertex(curve.point(0.0)).let { Edge(curve, 0.0, 2.0 * PI, it, it) }
        }
        val runsAsRim = { edge: Edge ->
            val at = edge.midpoint
            (edge.curve.derivative(edge.curve.parameter(at)) dot rim.curve.derivative(rim.curve.parameter(at))) > 0.0
        }
        val replaced = { face: Face, edge: Edge ->
            Face(
                face.surface,
                face.forward,
                face.loops.map { loop ->
                    loop.coedges.singleOrNull { it.edge === rim }?.let { Loop(listOf(Coedge(edge, it.forward == runsAsRim(edge)))) } ?: loop
                },
                face.name,
            )
        }
        val sense = { face: Face -> face.loops.flatMap { it.coedges }.single { it.edge === rim }.forward }
        val round = Face(
            Pipe(spine, RADIUS, top.surface, -PI),
            true,
            listOf(
                Loop(listOf(Coedge(topEdge, sense(top) != runsAsRim(topEdge)))),
                Loop(listOf(Coedge(wallEdge, sense(wall) != runsAsRim(wallEdge)))),
            ),
            ROUND,
        )
        return Body(
            holed.faces.map {
                when {
                    it === top -> replaced(it, topEdge)
                    it === wall -> replaced(it, wallEdge)
                    else -> it
                }
            } + round,
        )
    }

    private companion object {
        const val TOP = 20.0
        const val SIZE = 40.0
        const val BORE = 4.0
        const val RADIUS = 1.5
        const val LENGTH = 80.0
        val SLANT = PI / 6.0
        val ROUND = FaceName("round")
    }
}
