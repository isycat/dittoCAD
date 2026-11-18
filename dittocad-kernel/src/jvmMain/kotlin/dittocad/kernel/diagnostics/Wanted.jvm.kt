package dittocad.kernel.diagnostics

private val ambient = ThreadLocal<(() -> Boolean)?>()

internal actual fun ambientGoing(): (() -> Boolean)? = ambient.get()

internal actual fun setAmbientGoing(going: (() -> Boolean)?) = ambient.set(going)
