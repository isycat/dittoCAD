package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One face moved along its normal, its neighbours stretching to meet it (owner report 272): no face added, none cut,
 * as far as the faces round it allow.
 */
class FaceMoveTest {
    /** A 70 by 40 by 20 plate with a hole of radius 8 cut down through it at (70, 20), splitting its end face in two. */
    private fun notched(): Body {
        val plate = box(70.0, 40.0, 20.0)
        val hole = cylinder(8.0, 40.0, Frame.WORLD.copy(origin = Vec3(70.0, 20.0, -10.0)))
        return Booleans.subtract(plate, hole).orThrow()
    }

    @Test
    fun aBlocksTopMovesUpItsSidesStretchingAndNoFaceAdded() {
        val block = box(30.0, 20.0, 10.0)
        val top = block.faces.first { it.normalAt(it.edges.first().startVertex.position).z > 0.99 }.name
        // Up without limit, the body's size none (report 311); down until the block would close up at its height.
        val range = Shells.moveRange(block, top)
        assertEquals(Double.POSITIVE_INFINITY, range.endInclusive, "up without end")
        assertTrue(abs(range.start + 10.0) <= 1e-3, "down to a micrometre short of its height: $range")
        val moved = Shells.moveFace(block, top, 5.0).orThrow()
        assertNear(30.0 * 20.0 * 15.0, checkedProperties(moved).volume, what = "taller by 5")
        assertEquals(block.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "the same faces, no new one")
    }

    @Test
    fun aPieceOfTheEndFacePressedInGoesAsFarAsTangentWithTheHole() {
        val plate = notched()
        val piece = plate.faces.first { face ->
            val at = face.edges.first().startVertex.position
            abs(face.normalAt(at).x - 1.0) < 1e-9 && face.bounds.max.y < 20.0
        }
        val range = Shells.moveRange(plate, piece.name)
        // To tangency itself: at 8 mm exactly the
        // piece meets the hole's wall along the line they touch on, and the range says 8, not a float just short of it.
        assertEquals(-8.0, range.start, "in as far as tangency with the hole")
        val touching = Shells.moveFace(plate, piece.name, -8.0).orThrow()
        assertEquals(plate.faces.map { it.name }.toSet(), touching.faces.map { it.name }.toSet(), "no face added, none cut")
        val quarter = (8.0 * 20.0 - 16.0 * PI) * 20.0
        assertNear(checkedProperties(plate).volume - quarter, checkedProperties(touching).volume, 1e-9, "the strip up to the hole's side")
        assertTrue(abs(range.endInclusive - 8.0) <= 1e-3, "and out as far, the hole's wall stretching to meet it: $range")
        // Pressed in 5: the piece's corner on the hole slides round it, the volume going by the strip between.
        val pressed = Shells.moveFace(plate, piece.name, -5.0).orThrow()
        assertEquals(plate.faces.map { it.name }.toSet(), pressed.faces.map { it.name }.toSet(), "no face added, none cut")
        // The strip x in [65, 70], y from 0 to the hole's wall, through the plate's 20: what the press took. With u the
        // way in from x = 70, the wall stands at y = 20 - sqrt(64 - u^2).
        val under = 2.5 * sqrt(64.0 - 25.0) + 32.0 * asin(5.0 / 8.0)
        val area = 5.0 * 20.0 - under
        assertNear(checkedProperties(plate).volume - area * 20.0, checkedProperties(pressed).volume, 1e-9, "the strip taken")
    }
}
