package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A group of bodies moved together keeps its painting order, moved with it, and is never partitioned again (moving
 * the Wabeco group partitioned its 290k triangles again); painted, it is the group as it was, moved.
 */
class MovedOrderTest {
    private val block = Solids.box(Vec3(30.0, 20.0, 10.0), "block").orThrow()
    private val pin = Solids.cylinder(4.0, 25.0, "pin").orThrow()
    private val meshes = listOf(block, pin).associateWith { Tessellator(0.05).mesh(it).orThrow() }

    // The block and a pin standing through it, so neither is kept apart from the other: one group, ordered together.
    private val placings = listOf(Transform.IDENTITY, Transform.translation(Vec3(15.0, 10.0, -5.0)))

    /** The two bodies, each placed, then all of them moved by [move]: each a body moved, its mesh its source's moved. */
    private fun scene(move: Vec3): Scene = Scene(
        listOf(block, pin).zip(placings).mapIndexed { index, (body, placing) ->
            val moved = body.transformed(Transform.translation(move) after placing)
            SceneBody("body$index", moved, meshes.getValue(body).movedTo(moved), Rgb(150, 160, 175))
        },
    )

    @Test
    fun aGroupMovedTogetherKeepsItsOrderMoved() {
        val before = DepthOrder.of(scene(Vec3.ZERO))
        val move = Vec3(40.0, -7.0, 3.0)
        val after = DepthOrder.of(scene(move), previous = before)
        assertEquals(1, after.pieces.size, "one group")
        assertSame(before.pieces.single().order.tree.items, after.pieces.single().order.tree.items, "the same partition")
        val camera = Camera.framing(block.bounds.union(pin.bounds))
        val was = Painter(before).paint(camera, WIDTH, HEIGHT, LOOK)
        val now = Painter(after).paint(camera.copy(target = camera.target + move), WIDTH, HEIGHT, LOOK)
        assertContentEquals(was.colors, now.colors)
        assertContentEquals(was.faces, now.faces)
        assertEquals(was.positions.size, now.positions.size)
        assertTrue(was.positions.indices.all { abs(was.positions[it] - now.positions[it]) < 1e-3f }, "the same picture, moved")
    }

    @Test
    fun bodiesMovedApartAreOrderedAgain() {
        val before = DepthOrder.of(scene(Vec3.ZERO))
        // The pin moved and the block not: no one motion takes the group where it is now.
        val moved = scene(Vec3.ZERO).bodies.let { (blockBody, pinBody) ->
            val further = pinBody.body.transformed(Transform.translation(Vec3(1.0, 0.0, 0.0)))
            Scene(listOf(blockBody, SceneBody(pinBody.id, further, meshes.getValue(pin).movedTo(further), pinBody.color)))
        }
        val after = DepthOrder.of(moved, previous = before)
        assertNotSame(before.pieces.single().order.tree.items, after.pieces.single().order.tree.items)
    }

    private companion object {
        const val WIDTH = 320
        const val HEIGHT = 240
        val LOOK = Look(List(16) { null }, Rgb(0, 0, 0), 1.5)
    }
}
