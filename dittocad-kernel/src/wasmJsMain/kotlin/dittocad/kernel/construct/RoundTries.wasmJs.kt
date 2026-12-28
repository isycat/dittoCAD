package dittocad.kernel.construct

// Wasm runs the kernel on one thread.
private var ambient: RoundTries? = null

internal actual fun ambientRoundTries(): RoundTries? = ambient

internal actual fun setAmbientRoundTries(tries: RoundTries?) {
    ambient = tries
}
