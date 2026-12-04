package dittocad.ui

import dittocad.exchange.mesh.MeshShelf
import java.io.IOException
import java.lang.ref.Cleaner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.deleteIfExists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * Meshes' numbers kept in files in [root], a folder of this run's own named for its process, read back whole at each
 * ask and never mapped, so they take none of the app's memory, private or shared, between asks. A mesh's file goes
 * once nothing holds the mesh, the run's folder once the app ends, and folders left by runs that ended without
 * removing theirs once another starts.
 */
class FileShelf(private val root: Path, process: Long = ProcessHandle.current().pid()) :
    MeshShelf,
    AutoCloseable {
    private val folder: Path = root.resolve(process.toString())
    private val made = AtomicLong()

    init {
        clearEnded()
        Files.createDirectories(folder)
        Runtime.getRuntime().addShutdownHook(Thread(::close, "dittoCAD shelf cleared"))
    }

    /** The files on the shelf now. */
    val files: List<Path> get() = if (folder.isDirectory()) folder.listDirectoryEntries() else emptyList()

    override fun keep(points: DoubleArray, corners: ByteArray): MeshShelf.Shelved? = try {
        val file = folder.resolve("${made.incrementAndGet()}$EXTENSION")
        val bytes = ByteBuffer.allocate(points.size * Double.SIZE_BYTES + corners.size).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asDoubleBuffer().put(points)
        bytes.position(points.size * Double.SIZE_BYTES).put(corners).flip()
        FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { channel ->
            while (bytes.hasRemaining()) channel.write(bytes)
        }
        Kept(file, points.size, corners.size).also { kept -> cleaner.register(kept, Removal(file)) }
    } catch (unwritable: IOException) {
        // A disk full or a folder gone: the mesh holds its numbers itself, as on a platform with no shelf.
        System.err.println("A mesh could not be kept in $folder: ${unwritable.message}")
        null
    }

    /** Removes this run's folder, and every file on the shelf with it. */
    override fun close() = remove(folder)

    // A file whose mesh nothing holds any more: removed by the cleaner's thread, which holds nothing of the mesh.
    private class Removal(private val file: Path) : Runnable {
        override fun run() {
            runCatching { file.deleteIfExists() }
        }
    }

    private class Kept(private val file: Path, private val count: Int, private val cornerBytes: Int) : MeshShelf.Shelved {
        override fun points(): DoubleArray = DoubleArray(count).also { read(0, count * Double.SIZE_BYTES).asDoubleBuffer().get(it) }

        override fun corners(): ByteArray = ByteArray(cornerBytes).also { read(count.toLong() * Double.SIZE_BYTES, cornerBytes).get(it) }

        private fun read(from: Long, size: Int): ByteBuffer {
            val bytes = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
            FileChannel.open(file, StandardOpenOption.READ).use { channel ->
                while (bytes.hasRemaining()) {
                    if (channel.read(bytes, from + bytes.position()) < 0) throw IOException("$file ends early")
                }
            }
            return bytes.flip()
        }
    }

    // Folders of runs no longer going, left where a run was stopped before it could remove its own.
    private fun clearEnded() {
        if (!root.isDirectory()) return
        for (other in root.listDirectoryEntries()) {
            val running = other.name.toLongOrNull()?.let { ProcessHandle.of(it).map(ProcessHandle::isAlive).orElse(false) } ?: false
            if (!running) remove(other)
        }
    }

    private fun remove(at: Path) {
        if (!at.isDirectory()) return
        runCatching {
            at.listDirectoryEntries().forEach { it.deleteIfExists() }
            at.deleteIfExists()
        }
    }

    private companion object {
        const val EXTENSION = ".mesh"
        val cleaner: Cleaner = Cleaner.create()
    }
}
