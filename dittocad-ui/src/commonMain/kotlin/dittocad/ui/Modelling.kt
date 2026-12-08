package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * How modelling goes, as the user chose, kept in [preferences]: whether a sweep of separate regions goes on as a volume
 * each, and whether a snap asks to link what it moved to what it was snapped to.
 */
class Modelling(private val preferences: Preferences) : SnapLinkChoice {
    /** Whether a sweep of a sketch's regions apart from each other goes on as a sweep each in a composed element; off at first. */
    var splitsRegions: Boolean by mutableStateOf(preferences[SPLIT_REGIONS] == "on")
        private set

    /** Has sweeps of regions apart from each other go on as a sweep each in a composed element, or not, in every one of [parts] and those opened after. */
    fun splitsRegions(split: Boolean, parts: List<Session>) {
        splitsRegions = split
        preferences[SPLIT_REGIONS] = if (split) "on" else "off"
        parts.forEach(::applyTo)
    }

    /** Whether a line tool tapped for one use keeps drawing joined lines (docs/ux-standards.md §2); on at first. */
    var lineRepeats: Boolean by mutableStateOf(preferences[LINE_REPEATS] != "off")
        private set

    /** Has a tapped line tool repeat, or not, in every one of [parts] and those opened after. */
    fun lineRepeats(repeats: Boolean, parts: List<Session>) {
        lineRepeats = repeats
        preferences[LINE_REPEATS] = if (repeats) "on" else "off"
        parts.forEach(::applyTo)
    }

    /**
     * Whether rows that build on nothing listed, as a sketch on a base plane, stand at the top of their level rather than
     * where they were made; off at first (owner, 2026-11-20).
     */
    var freeRowsFirst: Boolean by mutableStateOf(preferences[FREE_ROWS_FIRST] == "on")
        private set

    /** Lists rows that build on nothing at the top, or where they were made, in every one of [parts] and those opened after. */
    fun freeRowsFirst(first: Boolean, parts: List<Session>) {
        freeRowsFirst = first
        preferences[FREE_ROWS_FIRST] = if (first) "on" else "off"
        parts.forEach(::applyTo)
    }

    /** Whether a snap asks to make a link, or makes one, or never does, in every part; it asks at first. */
    override var linking: SnapLinking by mutableStateOf(
        SnapLinking.entries.firstOrNull { it.name.lowercase() == preferences[SNAP_LINKS] } ?: SnapLinking.ASK,
    )
        private set

    override fun choose(linking: SnapLinking) {
        this.linking = linking
        preferences[SNAP_LINKS] = linking.name.lowercase()
    }

    /**
     * Whether the parts' overlaps are looked for, behind everything else, at all; on at first. Off, no part is boxed,
     * meshed or intersected for it, and nothing is warned of (owner, 2026-12-01: a minor feature, run cheaply).
     */
    var checksCollisions: Boolean by mutableStateOf(preferences[COLLISIONS] != "off")
        private set

    /** Has the parts' overlaps looked for or not, in every one of [parts] and those opened after. */
    fun checksCollisions(checked: Boolean, parts: List<Session>) {
        checksCollisions = checked
        preferences[COLLISIONS] = if (checked) "on" else "off"
        parts.forEach(::applyTo)
    }

    /** Has [session] model as chosen. */
    fun applyTo(session: Session) {
        session.checksCollisions = checksCollisions
        session.splitsRegions = splitsRegions
        session.snapLinkChoice = this
        session.view.sketch.lineRepeats = lineRepeats
        session.listings.freeFirst = freeRowsFirst
    }

    private companion object {
        const val SPLIT_REGIONS = "model.split-regions"
        const val SNAP_LINKS = "model.snap-links"
        const val LINE_REPEATS = "model.line-repeats"
        const val FREE_ROWS_FIRST = "model.free-rows-first"
        const val COLLISIONS = "model.collisions"
    }
}

/** Whether a snap links what it moved to what it was snapped to: it asks each time, always does, or never does. */
enum class SnapLinking(private val labelSaid: () -> String) {
    ASK({ Language.spoken.ask() }),
    ALWAYS({ Language.spoken.always() }),
    NEVER({ Language.spoken.never() }),
    ;

    /** The words, in the language spoken now. */
    val label: String get() = labelSaid()
}

/** How snaps link, and where a choice of it is kept. */
interface SnapLinkChoice {
    val linking: SnapLinking

    fun choose(linking: SnapLinking)
}

/** A choice of how snaps link kept by one part's window alone, asking at first: for a part opened outside the workspace. */
class OwnSnapLinkChoice : SnapLinkChoice {
    override var linking: SnapLinking by mutableStateOf(SnapLinking.ASK)
        private set

    override fun choose(linking: SnapLinking) {
        this.linking = linking
    }
}
