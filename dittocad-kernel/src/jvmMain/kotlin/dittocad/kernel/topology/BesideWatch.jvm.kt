package dittocad.kernel.topology

private val ambient = ThreadLocal<BesideWatch?>()

internal actual fun ambientBesideWatch(): BesideWatch? = ambient.get()

internal actual fun setAmbientBesideWatch(watch: BesideWatch?) = ambient.set(watch)
