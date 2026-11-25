package dittocad.kernel

private val ambient = ThreadLocal<Tasks?>()

internal actual fun ambientTraces(): Tasks? = ambient.get()

internal actual fun setAmbientTraces(tasks: Tasks?) = ambient.set(tasks)
