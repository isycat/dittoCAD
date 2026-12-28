package dittocad.kernel.construct

private val ambient = ThreadLocal<RoundTries?>()

internal actual fun ambientRoundTries(): RoundTries? = ambient.get()

internal actual fun setAmbientRoundTries(tries: RoundTries?) = ambient.set(tries)
