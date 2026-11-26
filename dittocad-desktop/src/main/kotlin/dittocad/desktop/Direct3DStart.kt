package dittocad.desktop

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import kotlin.concurrent.thread

/**
 * The first Direct3D 12 device made in a process sets the driver up, 172 to 181 ms on the owner's PC, where each one
 * after it takes 0.4 ms (measured, 2026-11-26); the window's first frame made its first, on the window's thread, about
 * half its hold. So one is made as the app starts, on a thread of its own, long before the window is made, and let go
 * once the window has drawn with its own: the driver is set up by then. Elsewhere than on Windows, or where it cannot
 * be made, nothing is done.
 */
internal object Direct3DStart {
    // The device made, as Direct3D gives it; null till made, and once let go.
    @Volatile private var device: MemorySegment? = null

    @Volatile private var started: Thread? = null

    /** Makes the first device on a thread of its own. */
    fun start() {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
        started = thread(name = "dittoCAD Direct3D start", isDaemon = true) {
            runCatching { device = made() }.onFailure { System.err.println("Direct3D was not set up ahead: $it") }
        }
    }

    /** Lets the device go, once it is made: the window's own holds the driver set up. */
    fun release() {
        val maker = started ?: return
        thread(name = "dittoCAD Direct3D let go", isDaemon = true) {
            maker.join()
            device?.let { made -> runCatching { released(made) } }
            device = null
        }
    }

    private fun made(): MemorySegment? {
        val arena = Arena.global()
        val create = Linker.nativeLinker().downcallHandle(
            SymbolLookup.libraryLookup("d3d12.dll", arena).find("D3D12CreateDevice").orElseThrow(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, POINTER, ValueLayout.JAVA_INT, POINTER, POINTER),
        )
        val iid = arena.allocate(GUID_BYTES.toLong())
        DEVICE_IID.forEachIndexed { at, byte -> iid.set(ValueLayout.JAVA_BYTE, at.toLong(), byte) }
        val out = arena.allocate(ValueLayout.ADDRESS)
        // The default adapter, as Direct3D chooses it.
        val result = create.invokeWithArguments(MemorySegment.NULL, FEATURE_LEVEL_11_0, iid, out) as Int
        return out.get(ValueLayout.ADDRESS, 0).takeIf { result == 0 && it != MemorySegment.NULL }
    }

    // IUnknown::Release, through the device's table of methods.
    private fun released(made: MemorySegment) {
        val address = ValueLayout.ADDRESS.byteSize()
        val table = made.reinterpret(address).get(ValueLayout.ADDRESS, 0).reinterpret(address * (RELEASE_SLOT + 1))
        val release = Linker.nativeLinker().downcallHandle(
            table.get(ValueLayout.ADDRESS, address * RELEASE_SLOT),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS),
        )
        release.invokeWithArguments(made)
    }

    private val POINTER = ValueLayout.ADDRESS

    /** D3D_FEATURE_LEVEL_11_0, the least a Direct3D 12 device is made for. */
    private const val FEATURE_LEVEL_11_0 = 0xb000

    /** Release's place in IUnknown's table: after QueryInterface and AddRef. */
    private const val RELEASE_SLOT = 2L

    private const val GUID_BYTES = 16

    /** IID_ID3D12Device, {189819f1-1db6-4b57-be54-1821339b85f7}, as its bytes lie in memory. */
    private val DEVICE_IID = byteArrayOf(
        0xf1.toByte(), 0x19, 0x98.toByte(), 0x18, 0xb6.toByte(), 0x1d, 0x57, 0x4b,
        0xbe.toByte(), 0x54, 0x18, 0x21, 0x33, 0x9b.toByte(), 0x85.toByte(), 0xf7.toByte(),
    )
}
