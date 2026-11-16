package dittocad.desktop

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.Wincon
import dittocad.ui.ReportFolders
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant

/** The file what fails is written to, in the app's folder, and the one before it. */
internal const val LOG = "errors.log"
private const val LOG_BEFORE = "errors.previous.log"

/** A log grown past this many bytes becomes the one before it as the app starts, so the two never grow without bound. */
private const val LOG_MOST = 1_000_000L

/** Has the GPU's library say where it was when it gives up. */
private const val RUST_BACKTRACE = "RUST_BACKTRACE"

/**
 * Keeps what the app writes to its error stream in a file in [folder], and what the native libraries under it write to
 * the process's own: the exe has no console, so until now a frame that failed, and the GPU library's last words before
 * it ended the process, went nowhere (five crashes of 2026-11-14 and -16 left nothing to read). Each start adds a line
 * saying when; a console the app was started from still gets all of it too. Returns the file.
 */
internal fun keepErrors(folder: Path): Path {
    Files.createDirectories(folder)
    val log = folder.resolve(LOG)
    if (Files.exists(log) && Files.size(log) > LOG_MOST) Files.move(log, folder.resolve(LOG_BEFORE), StandardCopyOption.REPLACE_EXISTING)
    val file = PrintStream(FileOutputStream(log.toFile(), true), true)
    file.println("${ReportFolders.RUN_STARTED} ${Instant.now()}")
    System.setErr(PrintStream(Both(System.err, file), true))
    if (System.getProperty("os.name").startsWith("Windows")) keepNativeErrors(log)
    return log
}

/**
 * Points the process's own error stream at [log] where it has none, as a windowed exe has none: what native code
 * writes there, the GPU library's reason for ending the process above all, is appended to the file.
 */
private fun keepNativeErrors(log: Path) {
    val kernel = Kernel32.INSTANCE
    kernel.SetEnvironmentVariable(RUST_BACKTRACE, "1")
    val now = kernel.GetStdHandle(Wincon.STD_ERROR_HANDLE)
    if (now != null && now != WinBase.INVALID_HANDLE_VALUE) return
    val appended = kernel.CreateFile(
        log.toString(),
        WinNT.FILE_APPEND_DATA or WinNT.SYNCHRONIZE,
        WinNT.FILE_SHARE_READ or WinNT.FILE_SHARE_WRITE,
        null,
        WinNT.OPEN_ALWAYS,
        WinNT.FILE_ATTRIBUTE_NORMAL,
        null,
    )
    if (appended != WinBase.INVALID_HANDLE_VALUE) kernel.SetStdHandle(Wincon.STD_ERROR_HANDLE, appended)
}

/** Writes to [first] and [second]. */
private class Both(private val first: OutputStream, private val second: OutputStream) : OutputStream() {
    override fun write(byte: Int) {
        first.write(byte)
        second.write(byte)
    }

    override fun write(bytes: ByteArray, from: Int, count: Int) {
        first.write(bytes, from, count)
        second.write(bytes, from, count)
    }

    override fun flush() {
        first.flush()
        second.flush()
    }
}
