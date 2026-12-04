package dittocad.ui

import dittocad.exchange.mesh.MeshFineness
import dittocad.exchange.mesh.MeshSolid
import dittocad.exchange.mesh.ObjExport
import dittocad.exchange.mesh.SolidMesh
import dittocad.exchange.mesh.StlExport
import dittocad.exchange.mesh.ThreeMfExport
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Meshes made ahead for Print wait in files of the app's own, out of its memory, and are read back whole when a print
 * asks: the files written from them are the same to the last byte, and the run's files go when it ends.
 */
class FileShelfTest {
    private val root: Path = Files.createTempDirectory("shelf")
    private val shelf = FileShelf(root)

    private val plate = Booleans.subtract(
        Solids.box(Vec3(60.0, 40.0, 20.0), "plate", Frame.WORLD).orThrow(),
        Solids.cylinder(6.0, 40.0, "drill", Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()

    private val fine = MeshFineness(CHORD)

    @AfterTest
    fun clear() {
        shelf.close()
        root.toFile().deleteRecursively()
    }

    @Test
    fun aMeshOnTheShelfHoldsNoNumbersAndWritesTheSameFiles() {
        val held = SolidMesh.of(MeshSolid("plate", plate), fine)
        val shelved = held.shelvedOn(shelf)
        assertTrue(shelved.onShelf && shelf.files.size == 1, "kept in a file of the shelf's")
        assertTrue(arraysHeld(held).values.sum() > 0, "the mesh made holds its numbers")
        assertEquals(0L, arraysHeld(shelved).values.sum(), "the mesh on the shelf holds none")
        val turned = Transform.rotation(Vec3.Z, QUARTER)
        for ((form, write) in writers) {
            assertContentEquals(write(listOf(held)), write(listOf(shelved)), "$form written alike")
            assertContentEquals(write(listOf(held.placed(turned))), write(listOf(shelved.placed(turned))), "$form placed, written alike")
        }
        assertEquals(held.volume, shelved.volume)
        assertEquals(held.named("again", null, null).triangleCount, shelved.named("again", null, null).triangleCount)
    }

    @Test
    fun theRunsFilesGoWhenItEndsAndAnEndedRunsWhenAnotherStarts() {
        SolidMesh.of(MeshSolid("plate", plate), fine).shelvedOn(shelf)
        // A run that ended without removing its folder, by a process number no process has.
        val ended = root.resolve(Long.MAX_VALUE.toString()).createDirectories().also { it.resolve("1.mesh").writeText("left") }
        FileShelf(root, process = ProcessHandle.current().pid() + 1).close()
        assertTrue(!ended.exists(), "an ended run's folder removed")
        assertTrue(shelf.files.isNotEmpty(), "a running one's kept")
        shelf.close()
        assertTrue(shelf.files.isEmpty(), "the run's own removed as it ends")
    }

    private val writers: List<Pair<String, (List<SolidMesh>) -> ByteArray>> = listOf(
        "STL" to { meshes -> StlExport.write("plate", meshes, fine) },
        "3MF" to { meshes -> ThreeMfExport.write("plate", meshes, fine, STAMP) },
        "OBJ" to { meshes -> ObjExport.write("plate", meshes, fine) },
    )

    private companion object {
        const val CHORD = 0.01
        const val QUARTER = Math.PI / 2
        const val STAMP = "2026-12-03T00:00:00Z"
    }
}
