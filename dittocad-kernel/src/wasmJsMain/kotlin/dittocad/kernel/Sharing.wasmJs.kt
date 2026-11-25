package dittocad.kernel

// Wasm runs the kernel on one thread.
private var ambient: Tasks? = null

internal actual fun ambientTraces(): Tasks? = ambient

internal actual fun setAmbientTraces(tasks: Tasks?) {
    ambient = tasks
}
