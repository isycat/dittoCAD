package dittocad.kernel.topology

import dittocad.kernel.geometry.Tolerance

internal expect fun ambientBesideWatch(): BesideWatch?

internal expect fun setAmbientBesideWatch(watch: BesideWatch?)

/**
 * Records the loosest body fit read through [Tolerance.over] or [Tolerance.meeting] while an edit runs on a solid
 * as written ([AS_WRITTEN]), so [Body.editedOn] skips a second try when tightening [Tolerance.beside] alone cannot
 * change any accuracy the first try actually read.
 */
internal class BesideWatch {
    var maxHeld: Double = 0.0
        private set

    fun note(held: Double) {
        if (held > maxHeld) maxHeld = held
    }
}

internal inline fun <T> watchingBeside(watch: BesideWatch, block: () -> T): T {
    val previous = ambientBesideWatch()
    setAmbientBesideWatch(watch)
    return try {
        block()
    } finally {
        setAmbientBesideWatch(previous)
    }
}

internal fun noteBesideHeld(tolerance: Tolerance, held: Double) {
    if (tolerance.beside == AS_WRITTEN) ambientBesideWatch()?.note(held)
}
