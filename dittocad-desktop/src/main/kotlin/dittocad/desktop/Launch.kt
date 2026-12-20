package dittocad.desktop

/**
 * What dittoCAD was started with: the files named to open, in order, and, with `--snapshot <png>`, the off-screen
 * pictures to draw instead of opening a window; with `--gpu-check <png>`, one frame drawn on the GPU to check it starts
 * ([gpuCheck]); with `--gpu-readback`, the model read back into the window rather than presented on its own
 * GPU surface ([gpuDrawing]); with `--ui-check <png>`, the app driven off-screen by pointer events ([uiCheck]). The app opens on the start page; a file opens only when named.
 */
data class Launch(
    val files: List<String>,
    val snapshot: Snapshot?,
    val gpuCheck: String? = null,
    val gpuReadback: Boolean = false,
    val uiCheck: String? = null,
    val orbitCheck: Int? = null,
    val windowCheck: Boolean = false,
    val uiEdits: List<String> = emptyList(),
    val recover: String? = null,
    val mcpCheck: Boolean = false,
    val afterWarmUp: Boolean = false,
    val thumbnail: Thumbnail? = null,
) {
    /**
     * Pictures drawn off-screen: the window's content to [picture], the opening card's face to [card] where named, and a
     * new drawing of the part in front, in its tab, to [drawing] where named.
     */
    data class Snapshot(val picture: String, val card: String?, val selectHole: Boolean, val palette: Boolean, val drawing: String? = null)

    /** Off-screen preview thumbnail request (`--thumbnail <input> <output.png> [size]`). */
    data class Thumbnail(val input: String, val output: String, val size: Int = DEFAULT_THUMBNAIL_SIZE)

    companion object {
        /** Default square pixel size for `--thumbnail`. */
        const val DEFAULT_THUMBNAIL_SIZE = 256

        /** [args] read as `[--thumbnail <in> <out.png> [size]] [--gpu-check <png>] [--ui-check <png> [--ui-edit <edit> ...]] [--snapshot <png> [--card <png>] [--drawing <png>] [--select-hole] [--palette]] [file ...]`. */
        fun of(args: Array<String>): Launch {
            val thumbAt = args.indexOf(THUMBNAIL)
            if (thumbAt >= 0) {
                require(thumbAt + 2 < args.size) { "$THUMBNAIL needs <input> <output.png> [size]" }
                val size = args.getOrNull(thumbAt + 3)?.toIntOrNull() ?: DEFAULT_THUMBNAIL_SIZE
                return Launch(
                    files = emptyList(),
                    snapshot = null,
                    thumbnail = Thumbnail(args[thumbAt + 1], args[thumbAt + 2], size),
                )
            }
            val valued = args.withIndex().filter { (_, arg) -> arg in VALUED }
            valued.forEach { (at, arg) -> require(at + 1 < args.size) { "$arg needs a file after it" } }
            val taken = valued.flatMap { (at, _) -> listOf(at, at + 1) }.toSet()
            fun valueOf(option: String) = valued.firstOrNull { it.value == option }?.let { args[it.index + 1] }
            val snapshot = valueOf(SNAPSHOT)?.let { Snapshot(it, valueOf(CARD), SELECT_HOLE in args, PALETTE in args, valueOf(DRAWING)) }
            val files = args.filterIndexed { at, arg -> at !in taken && !arg.startsWith(OPTION) }
            return Launch(
                files,
                snapshot,
                valueOf(GPU_CHECK),
                GPU_READBACK in args,
                valueOf(UI_CHECK),
                valueOf(ORBIT_CHECK)?.toInt(),
                WINDOW_CHECK in args,
                valued.filter { it.value == UI_EDIT }.map { args[it.index + 1] },
                valueOf(RECOVER),
                MCP_CHECK in args,
                AFTER_WARM_UP in args,
            )
        }

        private const val OPTION = "--"
        private const val THUMBNAIL = "--thumbnail"
        private const val SNAPSHOT = "--snapshot"
        private const val CARD = "--card"
        private const val DRAWING = "--drawing"
        private const val SELECT_HOLE = "--select-hole"
        private const val PALETTE = "--palette"
        private const val GPU_CHECK = "--gpu-check"

        /**
         * Turns the view of the file opened by itself for the seconds given, a step every window frame, prints how
         * many frames the window and the GPU showed, and exits: a measure of frame pacing with no pointer in it.
         */
        private const val ORBIT_CHECK = "--orbit-check"

        /**
         * Draws the model off-screen and reads it back into the window, as the app did before the GPU presented it on
         * the window's own surface: slower, and kept for a machine where the surface does not show.
         */
        private const val GPU_READBACK = "--gpu-readback"

        /** Drives the app off-screen by pointer events and checks it answers, file by file. */
        private const val UI_CHECK = "--ui-check"

        /** With --ui-check, an edit made on each file in place of the check's own steps, as UiEdits.kt reads it; repeatable. */
        private const val UI_EDIT = "--ui-edit"

        /** Opens the app in a real window off every screen, never focused, driven by events posted inside it. */
        private const val WINDOW_CHECK = "--window-check"

        /** Serves the file opened over MCP on this runtime and asks it as a client does ([mcpCheck]). */
        private const val MCP_CHECK = "--mcp-check"

        /**
         * Opens the files named once the interface warm-up has ended, as a user who opens them from the start page a
         * little after the app starts finds it, rather than at once.
         */
        private const val AFTER_WARM_UP = "--after-warm-up"

        /** Reopens the documents a window that failed wrote ([Recovery]), as they were. */
        const val RECOVER = "--recover"
        private val VALUED = setOf(SNAPSHOT, CARD, DRAWING, GPU_CHECK, UI_CHECK, ORBIT_CHECK, UI_EDIT, RECOVER)
    }
}
