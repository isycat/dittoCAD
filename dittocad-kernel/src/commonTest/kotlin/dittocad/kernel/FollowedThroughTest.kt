package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A face moved across a file's round, the round a B-spline: the curve where the face meets the round anew is followed
 * from the middle of the edge it stands for, not found by searching about the edge for every curve the two meet in. That
 * search was most of each trial move of a pull's range on the DC motor file's B-spline body, ten seconds a face.
 */
class FollowedThroughTest {
    /** A block 40 by 30 by 20 with one edge of its top rounded at [RADIUS], the round's surface a rational B-spline. */
    private fun block(): Body {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow()
        val top = box.faces.single { it.name == FaceName("block.top") }
        val rounded = Blends.fillet(box, listOf(top.edges.first()), RADIUS, "round").orThrow()
        return Body(rounded.faces.map { face -> if (face.surface is Cylinder) splined(face) else face })
    }

    /** [face], a quarter of a cylinder between two straight rails, on the same quarter written as a rational B-spline. */
    private fun splined(face: Face): Face {
        val cylinder = face.surface as Cylinder
        val axis = cylinder.frame.z
        val along = { p: Vec3 -> (p - cylinder.frame.origin) dot axis }
        val rails = face.edges.filter { it.curve is Line }
        val spokes = rails.map { rail -> rail.startVertex.position.let { it - cylinder.frame.origin - axis * along(it) } }
        val ends = rails.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map(along)
        val net = listOf(ends.min(), ends.max()).map { t ->
            val centre = cylinder.frame.origin + axis * t
            listOf(centre + spokes[0], centre + spokes[0] + spokes[1], centre + spokes[1])
        }
        val weights = List(2) { listOf(1.0, sqrt(0.5), 1.0) }
        val surface = BSplineSurface(1, 2, listOf(0.0, 0.0, 1.0, 1.0), listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), net, weights)
        val middle = face.edges.first().midpoint
        val outward = (surface.normal(surface.parameters(middle)) dot face.normalAt(middle)) > 0.0
        return Face(surface, outward, face.loops, face.name)
    }

    @Test
    fun anEndOfTheRoundMovedInFollowsTheCurveItMeetsTheRoundIn() {
        val body = block()
        val round = body.faces.single { it.surface is BSplineSurface }
        val axis = round.edges.first { it.curve is Line }.let { (it.endVertex.position - it.startVertex.position).normalized() }
        val end = body.faces.first { face ->
            face.surface !is BSplineSurface &&
                abs(face.normalAt(face.edges.first().midpoint) dot axis) > 0.99
        }
        val section = 30.0 * 20.0 - RADIUS * RADIUS * (1.0 - PI / 4)
        val length = if (abs(axis.x) > 0.99) 40.0 else 30.0
        val volume = checkedProperties(body).volume
        assertNear(section * length, volume, 1e-6, "the block with its round")
        val before = TracingWork.cells
        val moved = Shells.moveFace(body, end.name, -MOVE).orThrow()
        assertTrue(TracingWork.cells - before <= CELLS, "${TracingWork.cells - before} cells looked at")
        assertNear(section * (length - MOVE), checkedProperties(moved).volume, 1e-6, "the block that much shorter:")
        assertEquals(body.faces.size, moved.faces.size, "the same faces")
    }

    /**
     * A move dropped while the curve is followed stops there, within a step: the walk along it asks whether the move is
     * still wanted at every step, as the move itself asks only between its stages. A range dropped on the DC motor file
     * ran on for a minute and more in one trace.
     */
    @Test
    fun aMoveDroppedWhileItsCurveIsFollowedStopsThere() {
        val body = block()
        val round = body.faces.single { it.surface is BSplineSurface }
        val axis = round.edges.first { it.curve is Line }.let { (it.endVertex.position - it.startVertex.position).normalized() }
        val end = body.faces.first { face ->
            face.surface !is BSplineSurface &&
                abs(face.normalAt(face.edges.first().midpoint) dot axis) > 0.99
        }
        var asks = 0
        assertNotNull(Shells.moveFaceWhile(body, end.name, -MOVE) { asks++ >= 0 })
        assertTrue(asks >= WALK_ASKS, "asked $asks times")
        var dropped = 0
        assertNull(Shells.moveFaceWhile(body, end.name, -MOVE) { dropped++ < asks / 2 })
        assertEquals(asks / 2 + 1, dropped, "asked no more once dropped")
    }

    private companion object {
        const val RADIUS = 5.0

        // Asked at every step of the walk along the curve, not only between the move's stages.
        const val WALK_ASKS = 20
        const val MOVE = 3.0

        // The search of the region about the edge looked at 392.
        const val CELLS = 100L
    }
}
