package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/** A chamfer's face pushed in past the end of the face beside it cuts on into what stands there, and leaves no step. */
class ChamferPushedPastItsSideTest {
    private val upright = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val front = Frame(Vec3.ZERO, Vec3(1.0, 0.0, 0.0), Vec3(0.0, -1.0, 0.0))

    private fun turned(vararg points: Vec2): Body =
        Solids.revolve(Profile.polygon(points.toList()), front, upright, 2 * PI, "part").orThrow()

    private fun drawn(vararg points: Vec2): Body = Solids.extrude(Profile.polygon(points.toList()), front, LENGTH, "part").orThrow()

    private fun pushed(body: Body, side: Int, by: Double, faces: Int, expected: Body) {
        val moved = Shells.moveFace(body, FaceName("part.side$side"), -by / sqrt(2.0)).orThrow()
        assertNear(checkedProperties(expected).volume, checkedProperties(moved).volume, relative = 1e-9, what = "cut on past the side")
        assertEquals(faces, moved.faces.size, "no step: ${moved.faces.map { it.name.value }}")
        assertEquals(emptyList(), BodyCheck.findingsSince(moved, listOf(body), Tolerance.DEFAULT), "sound")
    }

    /** A washer's section, its rim 0.7 high between two chamfers of 0.1. */
    private val rim = arrayOf(
        Vec2(3.0, 0.0),
        Vec2(4.9, 0.0),
        Vec2(5.0, 0.1),
        Vec2(5.0, 0.8),
        Vec2(4.9, 0.9),
        Vec2(3.0, 0.9),
    )

    /** The same with its upper chamfer cut 0.85: past the rim, it meets the lower one 0.075 up. */
    private val cutOn = arrayOf(Vec2(3.0, 0.0), Vec2(4.9, 0.0), Vec2(4.975, 0.075), Vec2(4.15, 0.9), Vec2(3.0, 0.9))

    @Test
    fun aWashersChamferCutsOnIntoTheOneAcrossItsRim() = pushed(turned(*rim), side = 3, by = 0.75, faces = 5, expected = turned(*cutOn))

    @Test
    fun aStraightChamferCutsOnIntoTheOneAcrossItsNarrowSide() =
        pushed(drawn(*rim), side = 3, by = 0.75, faces = 7, expected = drawn(*cutOn))

    @Test
    fun aShaftsChamferEndsAtTheBossOnItsEnd() {
        val shaft = turned(
            Vec2(0.0, 0.0),
            Vec2(5.0, 0.0),
            Vec2(5.0, 9.7),
            Vec2(4.7, 10.0),
            Vec2(4.0, 10.0),
            Vec2(4.0, 12.0),
            Vec2(0.0, 12.0),
        )
        val cut = turned(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(5.0, 8.5), Vec2(4.0, 9.5), Vec2(4.0, 12.0), Vec2(0.0, 12.0))
        pushed(shaft, side = 2, by = 1.2, faces = 5, expected = cut)
    }

    /** A block with a slot of a sloping floor through it, its front's edges along the top and the slot's walls cut 0.5, all but [sharp]. */
    private fun slotted(sharp: String? = null): Body {
        val slot = Solids.extrude(
            Profile.polygon(listOf(Vec2(-1.0, 4.0), Vec2(11.0, 16.0), Vec2(11.0, 21.0), Vec2(-1.0, 21.0))),
            Frame(Vec3(10.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0)),
            10.0,
            "slot",
        ).orThrow()
        val block = Booleans.subtract(box(30.0, 10.0, 20.0), slot).orThrow()
        val front = block.faces.single { it.bounds.maxY < THIN }.name
        val edges = (
            listOf(FaceName("slot.bottom"), FaceName("slot.top")) +
                block.faces.filter { it.bounds.minZ > 20.0 - THIN }.map { it.name }
            )
            .filter { it.value != sharp }
            .flatMap { Blends.edgesBetween(block, front, it) }
        return Blends.chamfer(block, edges, 0.5, "cut").orThrow()
    }

    /** [body] with its sloping floor in two faces, as a file writes it, parted where the walls' chamfers end. */
    private fun floorInTwo(body: Body): Body {
        val floor = body.faces.single { it.name.value.startsWith("slot.side0") }
        val around = floor.loops.single().coedges
        val (one, other) = around.map { it.startVertex }.filter { abs(it.position.y - 0.5) < 1e-9 }
        val way = other.position - one.position
        val seam = Edge(Line(one.position, way.normalized()), 0.0, way.length, one, other)
        val from = around.indexOfFirst { it.startVertex === one }
        val turned = around.drop(from) + around.take(from)
        val until = turned.indexOfFirst { it.startVertex === other }
        val halves = listOf(turned.take(until) + Coedge(seam, false), turned.drop(until) + Coedge(seam, true))
        val parts = halves.mapIndexed { at, loop -> Face(floor.surface, floor.forward, listOf(Loop(loop)), FaceName("floor$at")) }
        return Body(body.faces - floor + parts)
    }

    /** Four chamfers meeting in mitres, each pulled out past its sharp edge: the edge is back, and stays (KB-30). */
    @Test
    fun aMitredChamferPulledPastItsSharpEdgeIsGone() {
        val body = floorInTwo(slotted())
        val cuts = body.faces.map { it.name }.filter { it.value.startsWith("cut") }
        assertEquals(4, cuts.size)
        for (cut in cuts) {
            val expected = checkedProperties(slotted(sharp = cut.value.removeSurrounding("cut[box.side0|", "]"))).volume
            for (by in listOf(0.36, 0.5)) {
                val moved = Shells.moveFace(body, cut, by).orThrow()
                assertNear(expected, checkedProperties(moved).volume, relative = 1e-9, what = "$cut gone, pulled $by")
                assertEquals(emptyList(), moved.faces.map { it.name }.filter { "step" in it.value || it == cut }, "no step")
            }
        }
    }

    @Test
    fun aStretchMovedWithoutTheRestEndsSquareWhereItEnds() {
        val block = box(30.0, 20.0, 10.0)
        val sides = listOf("box.side0", "box.side1").map(::FaceName)
        val rounded = Blends.fillet(
            block,
            Blends.edgesBetween(block, sides[0], sides[1]),
            4.0,
            "round",
        ).orThrow()
        val edge = Blends.edgesBetween(rounded, FaceName("box.bottom"), sides[0])
        val body = Blends.chamfer(rounded, edge, 1.0, "cut", chain = true).orThrow()
        val before = checkedProperties(body).volume
        val stretches = body.faces.filter { it.name.value.startsWith("cut") }
        assertEquals(1, stretches.count { it.surface is Cone })
        for (stretch in stretches) {
            val moved = ChamferMoves.movedAlone(body, stretch.name, -0.5 / sqrt(2.0), Tolerance.DEFAULT)!!
            // The triangle cut off grows from 1 by 1 to 1.5 by 1.5, a third of its size in from the wall.
            val cut = if (stretch.surface is Plane) {
                val along = stretch.edges.maxOf { (it.endVertex.position - it.startVertex.position).length }
                (1.125 - 0.5) * along
            } else {
                PI / 2 * (1.125 * (4.0 - 1.5 / 3) - 0.5 * (4.0 - 1.0 / 3))
            }
            assertNear(before - cut, checkedProperties(moved).volume, relative = 1e-9, what = "${stretch.name} alone")
            assertEquals(emptyList(), BodyCheck.findingsSince(moved, listOf(body), Tolerance.DEFAULT), "sound")
        }
    }

    private companion object {
        const val LENGTH = 20.0
        const val THIN = 0.1
    }
}
