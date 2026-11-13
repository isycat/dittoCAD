package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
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
import kotlin.test.Test
import kotlin.test.assertEquals

private const val LONG = 60.0
private const val WIDE = 40.0
private const val THICK = 10.0
private const val BORE = 6.0
private const val SHAFT = 8.0
private const val TALL = 25.0

/**
 * A hole's wall and a shaft's side as a file writes them, in two halves that meet along two straight seams (the
 * Wabeco assembly: 794 of 860 radius changes of its holes, shafts and bosses were refused, one half moved alone standing
 * apart from the other). Either half moved is the whole wall moved: the hole or the shaft of the radius that gives.
 */
class HalvedCylinderTest {
    private val hole = FaceName("hole.side0")

    private fun drilled(radius: Double): Body = Booleans.subtract(
        box(LONG, WIDE, THICK, name = "plate"),
        cylinder(radius, 3 * THICK, Frame.WORLD.copy(origin = Vec3(LONG / 2, WIDE / 2, -THICK)), "hole"),
    ).orThrow()

    /** One of [rim]'s two halves, from the point of it nearest [from] half way round, and the other half back. */
    private fun halves(rim: Edge, from: Vertex, to: Vertex): Pair<Edge, Edge> {
        val start = rim.curve.parameter(from.position)
        return Edge(rim.curve, start, start + PI, from, to) to Edge(rim.curve, start + PI, start + 2 * PI, to, from)
    }

    /**
     * [body] with its cylinder face [name], which two whole circles bound, in two halves named `name.a` and `name.b`:
     * each circle in two arcs, a straight seam from one circle to the other at each of their ends.
     */
    private fun halved(body: Body, name: FaceName): Body {
        val wall = body.faces.single { it.name == name }
        val axis = (wall.surface as Cylinder).frame
        val (low, high) = wall.loops.map { it.coedges.single().edge }.sortedBy { (it.curve as Circle).frame.origin dot axis.z }
        val rise = ((high.curve as Circle).frame.origin - (low.curve as Circle).frame.origin) dot axis.z
        val foot = listOf(low.startVertex.position, low.curve.point(low.start + PI)).map(::Vertex)
        val head = foot.map { Vertex(it.position + axis.z * rise) }
        val arcs = mapOf(low to halves(low, foot[0], foot[1]), high to halves(high, head[0], head[1]))
        val seams = foot.zip(head).map { (from, to) -> Edge(Line(from.position, axis.z), 0.0, rise, from, to) }
        // Each rim's one coedge becomes its two arcs, in the order the coedge runs them.
        val split = { coedge: Coedge ->
            arcs[coedge.edge]?.let { (first, second) ->
                (if (coedge.forward) listOf(first, second) else listOf(second, first)).map { Coedge(it, coedge.forward) }
            } ?: listOf(coedge)
        }
        val around = wall.loops.flatMap { it.coedges }.flatMap(split)
        // A half is an arc of one rim, the seam at its end, the arc of the other rim that starts there, and the seam back.
        val across = (foot.zip(head) + head.zip(foot)).toMap()
        val seamFrom = { from: Vertex ->
            seams.single { it.startVertex === from || it.endVertex === from }.let {
                Coedge(
                    it,
                    it.startVertex === from,
                )
            }
        }
        val half = { first: Coedge ->
            val second = around.single { it.startVertex === across.getValue(first.endVertex) }
            Loop(listOf(first, seamFrom(first.endVertex), second, seamFrom(second.endVertex)))
        }
        val firsts = around.filter { it.edge in arcs.getValue(low).toList() }
        val pieces = firsts.zip(listOf("a", "b")).map { (first, tag) ->
            Face(wall.surface, wall.forward, listOf(half(first)), FaceName("${name.value}.$tag"), setOf(name))
        }
        val others = body.faces.filter { it !== wall }.map { face ->
            Face(face.surface, face.forward, face.loops.map { loop -> Loop(loop.coedges.flatMap(split)) }, face.name, face.origins)
        }
        return Body(others + pieces).also { assertEquals(emptyList(), BodyCheck.findings(it), "the halved solid is sound") }
    }

    @Test
    fun aHolesWallInTwoHalvesIsWidenedAndNarrowedByEitherHalf() {
        val body = halved(drilled(BORE), hole)
        listOf("a", "b").forEach { tag ->
            // A hole's wall faces its axis: moved in, back into the plate, the hole widens.
            listOf(-0.5, 0.5, -0.05).forEach { by ->
                val moved = Shells.moveFace(body, FaceName("${hole.value}.$tag"), by).orThrow()
                assertMovesBack(body, FaceName("${hole.value}.$tag"), by, moved)
                assertNear(checkedProperties(drilled(BORE - by)).volume, checkedProperties(moved).volume, 1e-9, "half $tag moved $by:")
                assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "every face named as it was")
            }
        }
    }

    @Test
    fun aShaftsSideInTwoHalvesIsMadeThickerAndThinnerByEitherHalf() {
        val body = halved(cylinder(SHAFT, TALL, name = "shaft"), FaceName("shaft.side0"))
        listOf("a", "b").forEach { tag ->
            listOf(0.5, -0.5).forEach { by ->
                val moved = Shells.moveFace(body, FaceName("shaft.side0.$tag"), by).orThrow()
                assertMovesBack(body, FaceName("shaft.side0.$tag"), by, moved)
                assertNear(PI * (SHAFT + by) * (SHAFT + by) * TALL, checkedProperties(moved).volume, 1e-9, "half $tag moved $by:")
            }
        }
    }

    @Test
    fun aHoleInTwoHalvesIsCarriedAcrossItsPlateByEitherHalf() {
        val body = halved(drilled(BORE), hole)
        val moved = Shells.shiftFace(body, FaceName("${hole.value}.a"), Vec3(8.0, -5.0, 0.0)).orThrow()
        assertNear(checkedProperties(body).volume, checkedProperties(moved).volume, 1e-9, "as much plate as before:")
        moved.faces.filter { it.surface is Cylinder }.forEach { half ->
            assertNear(
                Vec3(LONG / 2 + 8.0, WIDE / 2 - 5.0, 0.0),
                (half.surface as Cylinder).frame.origin.copy(z = 0.0),
                what = "${half.name.value} went with it:",
            )
        }
    }
}
