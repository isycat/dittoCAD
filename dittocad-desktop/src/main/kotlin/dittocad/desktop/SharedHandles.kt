package dittocad.desktop

import toolkit.pictures.SharedPictures
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle

/** When the handles a view was given to import are closed ([SharedHandles]). */
internal enum class HandleClosing {
    /** Left to the driver, which on some versions closes them itself; one still open is closed once its view is done with it. */
    WHEN_DONE,

    /** As the next picture is shown: the import is over by then. */
    NEXT_PICTURE,
    ;

    companion object {
        /** The variable that chooses: `next-picture`, else [WHEN_DONE]. */
        const val VARIABLE = "DITTOCAD_SHARED_HANDLES"

        fun of(said: String?) = if (said == "next-picture") NEXT_PICTURE else WHEN_DONE
    }
}

/**
 * The Windows handles of the pictures shared with the interface. Vulkan gives those of a picture's memory and semaphores
 * once (VUID-VkMemoryGetWin32HandleInfoKHR-handleType-00663), and each view that shows the picture imports it anew: so
 * they are exported once and kept, and each view gets copies of its own.
 *
 * OpenGL on NVIDIA's driver still reads a memory handle after the call that imports it, as it makes the texture, while
 * the host's view closes each handle straight after that call, and then stays blank. A copy given is therefore kept from
 * being closed until the next picture is shown, then closed as [closing] says; one closed by the driver meanwhile, its
 * number perhaps another handle's since, is left alone. On the window's thread.
 */
internal class SharedHandles(private val calls: HandleCalls, private val closing: HandleClosing) {
    /** The copies one view was given of one picture's handles. */
    private class Copies(val exported: List<Long>, val handles: List<Long>, val givenAt: Long) {
        var kept = true

        /** The picture shown as its view was done with them; null while it is not. */
        var doneAt: Long? = null
    }

    /** One picture's handles, [export]ed as a view first asks for them. */
    inner class OfPicture(export: () -> LongArray) {
        private val exported = lazy { export().toList() }
        private var last: Copies? = null

        /** Copies for a view to import; the view given some before is done with them. */
        fun take(): SharedPictures.Handles {
            last?.doneAt = shown
            val copies = exported.value.map(calls::copy)
            copies.forEach { calls.keepOpen(it, true) }
            last = Copies(exported.value, copies, shown).also { given += it }
            val (memory, ready, done) = copies
            return SharedPictures.Handles(memory, ready, done)
        }

        /** The picture never comes again. */
        fun retire() {
            last?.doneAt = shown
            if (exported.isInitialized()) retired += Copies(exported.value, emptyList(), shown)
        }
    }

    private val given = ArrayList<Copies>()
    private val retired = ArrayList<Copies>()
    private var shown = 0L
    private var closedHere = 0
    private var closedElsewhere = 0

    /** The next picture is about to be shown: what the views before it imported is imported, and what they let go of is gone. */
    fun next() {
        shown++
        given.removeAll { copies ->
            if (copies.kept && copies.givenAt < shown) {
                copies.handles.forEach { calls.keepOpen(it, false) }
                copies.kept = false
            }
            val over = closing == HandleClosing.NEXT_PICTURE || copies.doneAt.let { it != null && it + LET_GO < shown }
            (over && !copies.kept).also { if (it) close(copies) }
        }
        retired.removeAll { picture ->
            val over = picture.givenAt + LET_GO < shown && given.none { it.exported === picture.exported }
            over.also { if (it) picture.exported.forEach(calls::close) }
        }
    }

    private fun close(copies: Copies) = copies.handles.forEachIndexed { at, handle ->
        if (calls.same(handle, copies.exported[at])) {
            calls.close(handle)
            closedHere++
        } else {
            closedElsewhere++
        }
    }

    fun describe() = "${given.sumOf { it.handles.size }} handles open, $closedHere closed here ($closing), $closedElsewhere by the driver"

    private companion object {
        /** Pictures shown after a view is done with one until it has let it go: it does as that frame ends. */
        const val LET_GO = 1L
    }
}

/** What Windows does with a handle. */
internal interface HandleCalls {
    /** Another handle to what [handle] names. */
    fun copy(handle: Long): Long

    /** Has [handle] stay open when anyone closes it, or no longer. */
    fun keepOpen(handle: Long, kept: Boolean)

    /** Whether both are open and name the same thing. */
    fun same(one: Long, other: Long): Boolean

    fun close(handle: Long)
}

/** Windows' own calls (kernel32, and kernelbase since Windows 10). */
internal object WindowsHandles : HandleCalls {
    private val library by lazy { SymbolLookup.libraryLookup("kernel32", Arena.global()) }
    private val process: MemorySegment by lazy {
        call("GetCurrentProcess", FunctionDescriptor.of(ValueLayout.ADDRESS)).invokeWithArguments() as MemorySegment
    }
    private val duplicate by lazy {
        val address = ValueLayout.ADDRESS
        val int = ValueLayout.JAVA_INT
        call("DuplicateHandle", FunctionDescriptor.of(int, address, ValueLayout.JAVA_LONG, address, address, int, int, int))
    }
    private val setInformation by lazy {
        val int = ValueLayout.JAVA_INT
        call("SetHandleInformation", FunctionDescriptor.of(int, ValueLayout.JAVA_LONG, int, int))
    }
    private val closeHandle by lazy { call("CloseHandle", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG)) }

    private val compare by lazy {
        val long = ValueLayout.JAVA_LONG
        val base = SymbolLookup.libraryLookup("kernelbase", Arena.global())
        val descriptor = FunctionDescriptor.of(ValueLayout.JAVA_INT, long, long)
        Linker.nativeLinker().downcallHandle(base.find("CompareObjectHandles").orElseThrow(), descriptor)
    }

    private fun call(name: String, descriptor: FunctionDescriptor): MethodHandle =
        Linker.nativeLinker().downcallHandle(library.find(name).orElseThrow(), descriptor)

    override fun copy(handle: Long): Long = Arena.ofConfined().use { arena ->
        val out = arena.allocate(ValueLayout.JAVA_LONG)
        val made = duplicate.invokeWithArguments(process, handle, process, out, 0, 0, SAME_ACCESS) as Int
        check(made != 0) { "Windows copied no handle of a shared picture" }
        out.get(ValueLayout.JAVA_LONG, 0)
    }

    override fun keepOpen(handle: Long, kept: Boolean) {
        setInformation.invokeWithArguments(handle, PROTECT_FROM_CLOSE, if (kept) PROTECT_FROM_CLOSE else 0)
    }

    override fun same(one: Long, other: Long): Boolean = compare.invokeWithArguments(one, other) as Int != 0

    override fun close(handle: Long) {
        closeHandle.invokeWithArguments(handle)
    }

    /** DUPLICATE_SAME_ACCESS. */
    private const val SAME_ACCESS = 2

    /** HANDLE_FLAG_PROTECT_FROM_CLOSE. */
    private const val PROTECT_FROM_CLOSE = 2
}
