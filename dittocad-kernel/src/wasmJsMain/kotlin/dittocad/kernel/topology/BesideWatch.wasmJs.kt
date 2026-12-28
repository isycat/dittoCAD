package dittocad.kernel.topology

// Wasm runs the kernel on one thread.
private var ambient: BesideWatch? = null

internal actual fun ambientBesideWatch(): BesideWatch? = ambient

internal actual fun setAmbientBesideWatch(watch: BesideWatch?) {
    ambient = watch
}
