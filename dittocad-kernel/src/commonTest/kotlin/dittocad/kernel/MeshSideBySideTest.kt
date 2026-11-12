package dittocad.kernel

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A body's faces are meshed as pieces of work that share nothing but its edges' divisions, handed to the tasks together,
 * so a platform with threads meshes them side by side: a solid of one great face and many small ones waits on the great
 * one alone. The mesh is the same however the work was run, and each edge is still divided once.
 */
class MeshSideBySideTest {
    /** Runs the work last first, counting the pieces it is given. */
    private class Backwards : Tasks {
        val pieces = mutableListOf<Int>()

        override fun <T> all(work: List<() -> T>): List<T> {
            pieces += work.size
            return work.indices.reversed().map { it to work[it]() }.sortedBy { it.first }.map { it.second }
        }
    }

    /** Each face's points and triangles, and each edge's line. */
    private fun shape(mesh: BodyMesh) =
        mesh.faces.map { Triple(it.face.name, it.positions, it.triangles.toList()) } to mesh.edges.map { it.points }

    private fun curveEvaluations(body: Body): Long = body.edges.map {
        it.curve
    }.filterIsInstance<BSplineCurve>().distinct().sumOf { it.evaluations }

    @Test
    fun eachFaceIsOnePieceOfWorkAndTheMeshComesBackTheSame() {
        val (plain, turned) = longWallPrism(PIECES) to longWallPrism(PIECES)
        val tasks = Backwards()
        val mesh = Tessellator(CHORD, tasks = tasks).mesh(turned).orThrow()
        assertEquals(listOf(turned.faces.size), tasks.pieces, "one piece of work for each face, in one go")
        assertEquals(shape(Tessellator(CHORD).mesh(plain).orThrow()), shape(mesh))
        assertEquals(curveEvaluations(plain), curveEvaluations(turned), "the edges' curves are asked no more whichever face comes first")
    }

    @Test
    fun theFirstFaceThatCannotBeMeshedIsNamedHoweverTheWorkIsRun() {
        val far = cylinder(10.0, 30.0, Frame(Vec3(1e15, 0.0, 0.0), Vec3.X, Vec3.Y))
        val (plain, turned) = listOf(Tessellator(CHORD), Tessellator(CHORD, tasks = Backwards())).map { it.mesh(far) as Outcome.Failed }
        assertEquals(listOf(FaceName("cylinder.side0")), turned.failure.faces)
        assertEquals(plain.failure, turned.failure)
    }

    private companion object {
        const val CHORD = 0.02
        const val PIECES = 40
    }
}
