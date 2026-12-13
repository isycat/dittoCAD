package dittocad.desktop

/**
 * How long the window's thread has worked, in all: each event it ran timed as it ran ([PointerPace], the window's event
 * queue), its frames among them. What the frame rate's readout divides among the frames shown, as the window's time a
 * frame. Written on the window's thread alone.
 */
internal object WindowWork {
    @Volatile var nanos = 0L
        private set

    fun worked(took: Long) {
        nanos += took
    }
}
