package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.transformed
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CornerFitTest {
    private val pyramid = listOf(
        Transform.rotation(Vec3.X, PI / 4),
        Transform.rotation(Vec3.Y, -PI / 4),
        Transform.translation(Vec3(0.0, 20.0, 0.0)) after Transform.rotation(Vec3.X, -PI / 4),
        Transform.translation(Vec3(20.0, 0.0, 0.0)) after Transform.rotation(Vec3.Y, PI / 4),
    ).mapIndexed { index, placement ->
        box(100.0, 100.0, 100.0, Vec3(-50.0, -50.0, 0.0), "cut$index").transformed(placement)
    }.fold(box(20.0, 20.0, 15.0)) { body, cut -> Booleans.subtract(body, cut).orThrow() }

    private val side = pyramid.faces.single { it.name.value.startsWith("cut0") }.name

    private fun looseBox(): Body {
        val block = box(2.0, 2.0, 2.0, Vec3(50.0, 0.0, 0.0), "loose")
        val edge = block.edges.first()
        val line = edge.curve as Line
        val shifted = line.copy(origin = line.origin + Vec3.Z * 0.0007)
        val off = Edge(shifted, edge.start, edge.end, edge.startVertex, edge.endVertex)
        return Body(
            block.faces.map { face ->
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(loop.coedges.map { if (it.edge === edge) Coedge(off, it.forward) else it })
                    },
                )
            },
        )
    }

    private fun move(distance: Double, count: Int): Long {
        val expected = Shells.moveFace(pyramid, side, distance).orThrow()
        val others = List(count) { box(1.0, 1.0, 1.0, Vec3(60.0 + it * 2.0, 0.0, 0.0), "other$it") }
        val stock = Body(pyramid.faces + looseBox().faces + others.flatMap { it.faces })
        val before = FaceMoves.splitCorners
        val made = Shells.moveFace(stock, side, distance).orThrow()
        val work = FaceMoves.splitCorners - before
        assertTrue(BodyCheck.findingsSince(made, listOf(stock), Tolerance.DEFAULT).isEmpty())
        assertNear(expected.properties.volume - pyramid.properties.volume, made.properties.volume - stock.properties.volume)
        assertEquals(expected.vertices.size - pyramid.vertices.size, made.vertices.size - stock.vertices.size)
        return work
    }

    @Test
    fun aLooseEdgeElsewhereCannotHideTheSplit() {
        move(0.001, 0)
        move(-0.001, 0)
    }

    @Test
    fun onlyTheMovingSidesCornersNeedTheirFit() {
        val small = move(0.001, 10)
        assertEquals(1L, small)
        assertEquals(small, move(0.001, 1000))
    }
}
