package dittocad.desktop

/**
 * What dittoCAD was started with: the files named to open, in order, and, with `--snapshot <png>`, the off-screen
 * pictures to draw instead of opening a window; with `--gpu-check <png>`, one frame drawn on the GPU to check it starts
 * ([gpuCheck]); with `--gpu-surface`, the model shown on a GPU surface in the window rather than read back into it
 * ([surfaceDrawing]). The app opens on the start page; a file opens only when named.
 */
data class Launch(val files: List<String>, val snapshot: Snapshot?, val gpuCheck: String? = null, val gpuSurface: Boolean = false) {
    /** Pictures drawn off-screen: the window's content to [picture], the opening card's face to [card] where named. */
    data class Snapshot(val picture: String, val card: String?, val selectHole: Boolean, val palette: Boolean)

    companion object {
        /** [args] read as `[--gpu-check <png>] [--snapshot <png> [--card <png>] [--select-hole] [--palette]] [file ...]`. */
        fun of(args: Array<String>): Launch {
            val valued = args.withIndex().filter { (_, arg) -> arg in VALUED }
            valued.forEach { (at, arg) -> require(at + 1 < args.size) { "$arg needs a file after it" } }
            val taken = valued.flatMap { (at, _) -> listOf(at, at + 1) }.toSet()
            fun valueOf(option: String) = valued.firstOrNull { it.value == option }?.let { args[it.index + 1] }
            val snapshot = valueOf(SNAPSHOT)?.let { Snapshot(it, valueOf(CARD), SELECT_HOLE in args, PALETTE in args) }
            val files = args.filterIndexed { at, arg -> at !in taken && !arg.startsWith(OPTION) }
            return Launch(files, snapshot, valueOf(GPU_CHECK), GPU_SURFACE in args)
        }

        private const val OPTION = "--"
        private const val SNAPSHOT = "--snapshot"
        private const val CARD = "--card"
        private const val SELECT_HOLE = "--select-hole"
        private const val PALETTE = "--palette"
        private const val GPU_CHECK = "--gpu-check"

        /** Shows the model on a GPU surface inside the window, presented by the GPU itself: a trial, off unless asked for. */
        private const val GPU_SURFACE = "--gpu-surface"
        private val VALUED = setOf(SNAPSHOT, CARD, GPU_CHECK)
    }
}
