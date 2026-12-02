package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A low wall whose top edge is rounded, built on against a taller block whose upright corner is rounded, the two flush
 * on one side: the wall's round and the block's both touch that side, along lines that meet at one point, so there the
 * two rounds touch too. The crease where the wall's top meets the block, filleted, narrows to nothing at that point,
 * the ball touching both rounds there at once (magnet door stop, face5, refused as "a blend ending where its edge runs
 * on smoothly into an edge not blended is not built yet").
 */
class BlendClosingAtTouchTest {
    @Test
    fun aFilletBetweenTwoRoundsClosesToThePointWhereTheyTouch() {
        val body = wallAgainstBlock()
        val creases = creases(body)
        listOf(FILLET, FILLET * SMALLER).forEach { radius ->
            val filleted = Blends.fillet(body, creases, radius, "f").orThrow()
            checkedProperties(filleted)
            val point = Vec3(SIDE, CORNER + BLOCK_ROUND, WALL - WALL_ROUND)
            val closing = filleted.faces.filter { face -> face.name.value.startsWith("f[") && face.touches(point) }
            assertTrue(closing.size == 1, "one fillet face comes to the point where the rounds touch, not ${closing.size}")
            val atPoint = closing.single().edges.filter { edge ->
                listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(point) <= NEAR }
            }
            assertTrue(atPoint.size == 2, "the fillet's contacts both end at that point: ${atPoint.size}")
        }
    }

    /**
     * The same with the wall's round as a file writes it, a rational B-spline, and tilted at its sides by as little as a
     * file's fit lets faces that run on into each other part, one way and the other: the two rounds touch at the point
     * only as nearly as that, and the fillet still closes to it, its contacts ending on it, the volume the round's.
     */
    @Test
    fun aFilletClosesToWhereAFilesRoundTouchesAnotherAsNearlyAsItFits() {
        val exact = wallAgainstBlock()
        // The spline round shares the exact one's edges: the creases are the same edges on both.
        val creases = creases(exact)
        val point = Vec3(SIDE, CORNER + BLOCK_ROUND, WALL - WALL_ROUND)
        for (radius in listOf(FILLET, FILLET * SMALLER)) {
            val expected = checkedProperties(Blends.fillet(exact, creases, radius, "f").orThrow()).volume
            for (tilt in listOf(0.0, TILT, -TILT)) {
                val filleted = Blends.fillet(written(exact, tilt), creases, radius, "f").orThrow()
                val volume = checkedProperties(filleted).volume
                assertEquals(expected, volume, VOLUME * expected, "the fillet at $radius, the round tilted $tilt")
                val closing = filleted.faces.single { face -> face.name.value.startsWith("f[") && face.touches(point) }
                val atPoint = closing.edges.filter { edge ->
                    listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(point) <= NEAR }
                }
                assertEquals(2, atPoint.size, "the fillet's contacts both end at that point, the round tilted $tilt")
            }
        }
    }

    private fun Face.touches(p: Vec3) = edges.any { edge ->
        listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(p) <= NEAR }
    }

    /** The block, its corner at x = [SIDE], y = [CORNER] rounded upright, and the wall in front of it, its top's edge on that side rounded. */
    private fun wallAgainstBlock(): Body {
        val block = box(SIDE - BACK, DEPTH, HEIGHT, Vec3(BACK, CORNER, 0.0), "block")
        val upright = block.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.x == SIDE && it.position.y == CORNER }
        }
        val rounded = Blends.fillet(block, listOf(upright), BLOCK_ROUND, "r").orThrow()
        val wall = box(SIDE - BACK, LENGTH, WALL, Vec3(BACK, CORNER - LENGTH + INTO, 0.0), "wall")
        val top = wall.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.x == SIDE && it.position.z == WALL }
        }
        val topped = Blends.fillet(wall, listOf(top), WALL_ROUND, "t").orThrow()
        return Booleans.union(rounded, topped).orThrow()
    }

    /**
     * [body] with the wall's top's round written as a rational quadratic B-spline across the round, its middle control point
     * moved [tilt] times its distance from the ends out from the axis: the round's sides tilted by that from the faces
     * either side, the round no more than that far off the circle.
     */
    private fun written(body: Body, tilt: Double): Body {
        val round = body.faces.single { (it.surface as? Cylinder)?.radius == WALL_ROUND }
        val axis = (round.surface as Cylinder).frame
        val ys = round.edges.flatMap { listOf(it.startVertex.position.y, it.endVertex.position.y) }
        val along = listOf(ys.min() - 1.0, ys.max() + 1.0)
        val corner = Vec3(SIDE, 0.0, WALL)
        val out = Vec3(1.0, 0.0, 1.0).normalized()
        val arc = listOf(
            Vec3(SIDE - WALL_ROUND, 0.0, WALL),
            corner + out * (tilt * WALL_ROUND),
            Vec3(SIDE, 0.0, WALL - WALL_ROUND),
        )
        val spline = BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            arc.map { p -> along.map { y -> Vec3(p.x, y, p.z) } },
            arc.indices.map { i -> along.map { if (i == 1) sqrt(0.5) else 1.0 } },
        )
        // Facing out as the round does: its normal at the middle of the arc away from the axis.
        val middle = spline.point(Vec2(0.5, 0.5))
        val away = (middle - axis.origin).let { it - axis.z * (it dot axis.z) }
        val forward = round.forward == ((spline.normal(Vec2(0.5, 0.5)) dot away) > 0.0)
        return Body(body.faces.map { if (it === round) Face(spline, forward, it.loops, it.name) else it })
    }

    /** The edges where the wall's top and its round meet the block. */
    private fun creases(body: Body): List<Edge> {
        val wallTop = body.faces.filter { face ->
            (face.surface as? Plane)?.let { it.frame.z.z != 0.0 && face.bounds.max.z <= WALL + 1e-9 && face.bounds.min.z >= WALL - 1e-9 } ==
                true ||
                (face.surface as? Cylinder)?.radius == WALL_ROUND
        }
        val blockFaces = body.faces.filter { it.bounds.max.z >= HEIGHT - 1e-9 && it.bounds.min.y >= CORNER - 1e-9 }
        return body.edges.filter { edge ->
            body.faces.count { edge in it.edges && it in wallTop } == 1 && body.faces.count { edge in it.edges && it in blockFaces } == 1
        }
    }

    private companion object {
        const val BACK = 30.0
        const val SIDE = 45.0
        const val CORNER = 0.0
        const val DEPTH = 10.0
        const val HEIGHT = 30.0
        const val LENGTH = 22.0
        const val INTO = 6.0
        const val WALL = 15.0
        const val WALL_ROUND = 1.0
        const val BLOCK_ROUND = 4.0
        const val FILLET = 1.5
        const val SMALLER = 0.8
        const val NEAR = 1e-7
        const val TILT = 1e-8
        const val VOLUME = 1e-6
    }
}
