package dittocad.kernel

import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.MovedPoints
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What moving a body and its mesh works out, counted: a part dragged in an assembly is drawn by the GPU as its source
 * mesh under the motion, so a step moves no point of the mesh until something reads one, and the moved body's edges and
 * vertices are its source's moved, never found again from its faces.
 */
class MovedBodyWorkTest {
    private val block = Solids.box(Vec3(10.0, 20.0, 30.0), "block").orThrow()
    private val step = Transform.translation(OFF)

    /** A list of [points] that counts the points read from it. */
    private class Counted(private val points: List<Vec3>) : AbstractList<Vec3>() {
        var read = 0

        override val size get() = points.size

        override fun get(index: Int): Vec3 = points[index].also { read++ }
    }

    @Test
    fun aMovedMeshMovesNoPointUntilOneIsRead() {
        val mesh = Tessellator(0.01).mesh(block).orThrow()
        val moved = mesh.movedTo(block.transformed(step), block, step)
        assertTrue(moved.faces.all { it.positions is MovedPoints && it.normals is MovedPoints }, "each face's points moved as read")
        // A face's points kept as numbers are copied as a mesh is made, so its moved points are counted moved from a list
        // that counts what is read of it.
        val counted = Counted(mesh.faces[0].positions)
        val points = MovedPoints(counted, step, points = true)
        assertEquals(0, counted.read, "moving reads no point")
        assertTrue(points[0].distanceTo(mesh.faces[0].positions[0] + OFF) < NEAR, "a point read is moved")
        assertTrue(moved.faces[0].positions[0].distanceTo(mesh.faces[0].positions[0] + OFF) < NEAR, "the mesh's too")
        assertEquals(1, counted.read, "a point read moves its own point alone")
        points.forEach { it }
        assertEquals(counted.size + 1, counted.read, "and reading them all each once, keeping none")
    }

    @Test
    fun aMeshMovedTwiceIsTheFirstMovedOnceAndReadsNoPointOfTheOneBetween() {
        val mesh = Tessellator(0.01).mesh(block).orThrow()
        val once = block.transformed(step)
        val between = mesh.movedTo(once, block, step)
        val turn = Transform.rotation(Vec3(0.0, 0.0, 1.0), 0.5)
        val twice = between.movedTo(once.transformed(turn), once, turn)
        val point = twice.faces[0].positions[0]
        assertTrue(point.distanceTo(turn.point(mesh.faces[0].positions[0] + OFF)) < NEAR, "by both motions")
        val motion = checkNotNull(twice.motion)
        assertTrue(motion.source === mesh, "moved from the first")
        assertTrue(motion.transform.point(mesh.faces[0].positions[0]).distanceTo(point) < NEAR, "which it says it is")
    }

    @Test
    fun aMovedBodysEdgesAndVerticesAreItsSourcesMovedInTheirOrder() {
        val moved = block.transformed(step)
        assertTrue(block.edges.zip(moved.edges).all { (a, b) -> b.midpoint.distanceTo(a.midpoint + OFF) < NEAR }, "each edge moved")
        assertTrue(block.vertices.zip(moved.vertices).all { (a, b) -> b.position.distanceTo(a.position + OFF) < NEAR }, "each vertex")
        assertEquals(block.edges.size, moved.edges.size)
        assertEquals(moved.faces.flatMap { it.edges }.distinct(), moved.edges, "as its faces give them")
    }

    /** A placed part's first drag step: its mesh is its source's moved, and meshing the step's body from it keeps what is unchanged. */
    @Test
    fun aMovedBodyWithAFaceMovedMeshesOnlyTheFacesTheMoveChanged() {
        val disc = Solids.cylinder(RADIUS, 1.0, "disc").orThrow()
        val mesh = Tessellator(0.01).mesh(disc).orThrow()
        val placing = Transform.translation(Vec3(5.3, 1.7, 0.2)) after Transform.rotation(Vec3(0.0, 0.0, 1.0), 0.3)
        val placed = disc.transformed(placing)
        val moved = mesh.movedTo(placed, disc, placing)
        val top = placed.faces.single { it.normalAt(it.edges.first().startVertex.position).z > UP }
        val pulled = Shells.shiftFace(placed, top.name, Vec3(0.0, 0.0, 1.0)).orThrow()
        val again = Tessellator(0.01).mesh(pulled, moved, passing = true).orThrow()
        val unchanged = placed.faces.toHashSet()
        val left = again.faces.filter { it.face in unchanged }
        assertTrue(left.isNotEmpty(), "the move left a face as it was")
        assertTrue(
            left.all { face -> moved.faces.any { it.triangles === face.triangles } },
            "each face the move left as it was keeps its mesh: ${left.count { face ->
                moved.faces.none { it.triangles === face.triangles }
            }} of ${left.size} meshed again",
        )
    }
}

private val OFF = Vec3(5.0, 0.0, 0.0)
private const val NEAR = 1e-12
private const val UP = 0.99
private const val RADIUS = 7.0
