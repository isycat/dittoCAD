package dittocad.kernel.diagnostics

// Wasm runs the kernel on one thread.
private var ambient: (() -> Boolean)? = null

internal actual fun ambientGoing(): (() -> Boolean)? = ambient

internal actual fun setAmbientGoing(going: (() -> Boolean)?) {
    ambient = going
}
