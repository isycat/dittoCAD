package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** How modelling goes, as the user chose, kept in [preferences]: whether a sweep of separate regions goes on as a volume each. */
class Modelling(private val preferences: Preferences) {
    /** Whether a sweep of a sketch's regions apart from each other goes on as a derived volume each; off at first. */
    var splitsRegions: Boolean by mutableStateOf(preferences[SPLIT_REGIONS] == "on")
        private set

    /** Has sweeps of regions apart from each other go on as a derived volume each, or not, in every one of [parts] and those opened after. */
    fun splitsRegions(split: Boolean, parts: List<Session>) {
        splitsRegions = split
        preferences[SPLIT_REGIONS] = if (split) "on" else "off"
        parts.forEach(::applyTo)
    }

    /** Has [session] model as chosen. */
    fun applyTo(session: Session) {
        session.splitsRegions = splitsRegions
    }

    private companion object {
        const val SPLIT_REGIONS = "model.split-regions"
    }
}
