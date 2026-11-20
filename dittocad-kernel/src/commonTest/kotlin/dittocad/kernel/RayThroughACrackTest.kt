package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.test.Test
import kotlin.test.assertEquals

/** The far block's corner the first test ray passes through, along its lower near edge. */
private val CORNER = Vec3(12.0, 3.0, 6.0)

/** The first direction a point is located along, as [dittocad.kernel.topology.locate] tries them. */
private val FIRST_RAY = Vec3(0.5773, 0.2113, 0.7887)

/** How far short of the far block's lower near edge the patches of its two faces there stop: a micron. */
private const val STRAY = 1e-3

/**
 * A ray that passes through the crack a file leaves between two faces whose shared edge it writes off them passes
 * through neither face. Leaving one block of a solid and passing into the next through such a crack, it was seen to
 * leave twice and enter nothing, and a point of the first block was taken to lie outside: a coupler's core was located
 * outside the coupler by a ray through its thread, and the grab ring seated in it was refused as unclassifiable. A ray
 * whose crossings do not alternate between leaving and entering proves nothing, and the next is asked.
 */
class RayThroughACrackTest {
    @Test
    fun aRayThroughACrackBetweenTwoFacesProvesNothing() {
        val near = box(10.0, 6.0, 4.0)
        val far = cracked(box(10.0, 6.0, 4.0, Vec3(CORNER.x, 0.0, CORNER.z)))
        val solid = Body(near.faces + far.faces)
        val inside = CORNER - FIRST_RAY * 5.0
        assertEquals(Containment.INSIDE, solid.locate(inside, Tolerance.DEFAULT), "a point of the near block, $inside")
    }

    /**
     * A ray from a point between the blocks that passes into the far one through the crack and out through its top
     * crosses one face, and its crossings alternate: it seems to start inside. Only the line it lies on shows the miss,
     * leaving the near block and then the far one with no entry between. A point beside a coupler was taken to lie inside
     * it so, and a fifth of the points sampled in the coupler's overlap with a cowling's thread were taken to lie in it.
     */
    @Test
    fun aRayIntoASolidThroughACrackProvesNothing() {
        val near = box(10.0, 6.0, 4.0)
        val far = cracked(box(10.0, 6.0, 4.0, Vec3(CORNER.x, 0.0, CORNER.z)))
        val solid = Body(near.faces + far.faces)
        val between = CORNER - FIRST_RAY * 1.5
        assertEquals(Containment.OUTSIDE, solid.locate(between, Tolerance.DEFAULT), "a point between the blocks, $between")
    }

    /**
     * [block] with its two faces either side of its lower edge along y at its least x drawn on patches that stop [STRAY]
     * short of the edge, as a file's patches stop short of the edges it writes between them.
     */
    private fun cracked(block: Body): Body = Body(
        block.faces.map { face ->
            val outward = face.normalAt(face.edges.first().midpoint)
            val (low, high) = face.bounds.min to face.bounds.max
            val corners = when {
                outward.x < -0.5 -> listOf(
                    Vec3(low.x, low.y, low.z + STRAY),
                    Vec3(low.x, high.y, low.z + STRAY),
                    Vec3(low.x, low.y, high.z),
                    Vec3(low.x, high.y, high.z),
                )
                outward.z < -0.5 -> listOf(
                    Vec3(low.x + STRAY, low.y, low.z),
                    Vec3(low.x + STRAY, high.y, low.z),
                    Vec3(high.x, low.y, low.z),
                    Vec3(high.x, high.y, low.z),
                )
                else -> return@map face
            }
            val patch = BSplineSurface(1, 1, STRAIGHT, STRAIGHT, listOf(listOf(corners[0], corners[1]), listOf(corners[2], corners[3])))
            val forward = (patch.normal(patch.parameters(corners[0])) dot outward) > 0.0
            Face(patch, forward, face.loops, face.name, face.origins)
        },
    )
}

private val STRAIGHT = listOf(0.0, 0.0, 1.0, 1.0)
