package dittocad.kernel

import dittocad.kernel.mesh.Tessellator
import kotlin.test.Test
import kotlin.test.assertEquals

/** A body's faces meshed on several threads at once give the mesh they give one after another, time after time. */
class MeshThreadsJvmTest {
    private object Threads : Tasks {
        override fun <T> all(work: List<() -> T>): List<T> = work.parallelStream().map { it() }.toList()
    }

    @Test
    fun facesMeshedOnSeveralThreadsGiveTheSameMesh() {
        val plain = Tessellator(CHORD).mesh(longWallPrism(PIECES)).orThrow()
        val expected = plain.faces.map { it.positions to it.triangles.toList() } to plain.edges.map { it.points }
        repeat(ROUNDS) {
            val mesh = Tessellator(CHORD, tasks = Threads).mesh(longWallPrism(PIECES)).orThrow()
            assertEquals(expected, mesh.faces.map { it.positions to it.triangles.toList() } to mesh.edges.map { it.points })
        }
    }

    private companion object {
        const val CHORD = 0.02
        const val PIECES = 40
        const val ROUNDS = 50
    }
}
