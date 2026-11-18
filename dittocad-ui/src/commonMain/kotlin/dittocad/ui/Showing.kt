package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.partsWithin

/**
 * What something shows in the view, to hide or show together: [bodies], and construction geometry by the [datums]
 * placing it; and the cuts and other operations it is, by their [tools], drawn see-through while it is picked.
 */
data class Showing(val bodies: Set<BodyId> = emptySet(), val datums: Set<FeatureId> = emptySet(), val tools: Set<FeatureId> = emptySet()) {
    /** Whether it holds nothing to hide: a tool is drawn only while picked, and is never hidden. */
    fun isEmpty(): Boolean = bodies.isEmpty() && datums.isEmpty()

    /** Whether it shows anything at all to isolate: a cut that cuts nothing shows its tool, never an empty view. */
    val isolates: Boolean get() = !isEmpty() || tools.isNotEmpty()
}

/** Whether all [shown] holds is hidden; nothing, where it holds nothing. */
fun PartView.isHidden(shown: Showing): Boolean =
    !shown.isEmpty() && hidden.containsAll(shown.bodies) && hiddenDatums.containsAll(shown.datums)

/** What [picked] shows in the view, hidden or not: its bodies ([PartView.holds]) and its construction geometry ([datumsOf]). */
fun PartView.shownBy(picked: Selection): Showing = Showing(holds(picked), datumsOf(picked), toolsOf(picked))

/** The cuts and other operations [picked] is or holds, whose tools the view draws while it is picked. */
fun PartView.toolsOf(picked: Selection): Set<FeatureId> {
    val part = session.part
    val features = when (picked) {
        is Selection.Feature -> listOf(picked.id)
        is Selection.Element -> part.within(picked.id).let { inside -> part.features.filter { it.element in inside }.map { it.id } }
        else -> emptyList()
    }
    return features.filterTo(LinkedHashSet()) { it in session.evaluation.tools }
}

/**
 * Hides all [shown] holds, or shows it all where all of it is hidden: one press always leaves it alike, a selection
 * partly shown hidden whole (owner report 264). What the hide key and every row's hide button do.
 */
fun PartView.toggleHidden(shown: Showing) = setHidden(shown, !isHidden(shown))

/** The construction geometry [picked] is or holds: a picked feature's, or that of every feature in a picked element or part. */
fun PartView.datumsOf(picked: Selection): Set<FeatureId> {
    val part = session.part
    val datums = session.evaluation.datums.keys
    val placed = when (picked) {
        is Selection.Feature -> setOf(picked.id)
        is Selection.Element -> part.within(picked.id).let { inside -> part.features.filter { it.element in inside }.map { it.id } }
        is Selection.Part -> if (picked.id == session.seenAs || picked.id == session.active) part.features.map { it.id } else emptyList()
        is Selection.Rows -> picked.rows.flatMap { datumsOf(it) }
        else -> emptyList()
    }
    return placed.filter { it in datums }.toSet()
}

/**
 * The bodies [picked] holds, hidden or not: those of its picked faces, the bodies picked, those a picked feature
 * made or changed, those the features of a picked element and the elements in it made or changed, or a part's.
 * What hiding and showing act on, so a selection wholly hidden is shown again by the same means.
 */
fun PartView.holds(picked: Selection): Set<BodyId> = when (picked) {
    Selection.Empty, is Selection.Edges, is Selection.Vertices -> emptySet()
    is Selection.Faces -> picked.faces.mapTo(HashSet()) { BodyId(it.body) }
    is Selection.Mixed -> picked.faces.mapTo(HashSet()) { BodyId(it.body) }
    is Selection.Body -> setOf(picked.id)
    is Selection.Bodies -> picked.ids.toSet()
    is Selection.Feature -> actedOnBy(picked.id)
    is Selection.Regions -> actedOnBy(picked.sketch)
    is Selection.Element -> session.part.within(picked.id).let { inside ->
        session.part.features.filter { it.element in inside }.flatMapTo(HashSet()) { actedOnBy(it.id) }
    }
    is Selection.Part -> drawing.bodiesOf(picked.id)
    is Selection.Assembly -> session.document.partsWithin(picked.id).flatMapTo(HashSet()) { drawing.bodiesOf(it.id) }
    is Selection.Rows -> picked.rows.flatMapTo(HashSet()) { holds(it) }
}

/**
 * The bodies drawn that [feature] made or changed: those with faces it made, and those it changed though it named none of
 * their faces, as a cut whose walls are named for the volume it cut, a fillet, a face move or a pattern acting on a
 * volume. Isolating a cut shows the volumes it cut, never an empty view (owner).
 */
private fun PartView.actedOnBy(feature: FeatureId): Set<BodyId> {
    val made = bodiesByMaker[feature].orEmpty()
    val changed = session.evaluation.featureBodies[feature]?.keys.orEmpty()
    if (changed.isEmpty()) return made
    val drawn = drawnBodies
    return made + changed.filter { it in drawn }
}

/**
 * What the user has hidden: [bodies], construction geometry by the [datums] placing it, and while isolating, what was
 * hidden before, to go back to.
 */
data class Hiding(val bodies: Set<BodyId> = emptySet(), val datums: Set<FeatureId> = emptySet(), val beforeIsolating: Hiding? = null) {
    /** What of this is still there among [bodies] and [datums]. */
    fun within(bodies: Set<BodyId>, datums: Set<FeatureId>): Hiding = Hiding(
        this.bodies.filterTo(HashSet()) {
            it in bodies
        },
        this.datums.filterTo(HashSet()) { it in datums },
        beforeIsolating?.within(bodies, datums),
    )
}

/** What changing what is hidden from [before] to [after] does, in a few words, as undo names it. */
fun hidingChange(before: Hiding, after: Hiding): String = when {
    before.beforeIsolating == null && after.beforeIsolating != null -> ISOLATE_TITLE
    before.beforeIsolating != null && after == before.beforeIsolating -> STOP_ISOLATING
    after.bodies.isEmpty() && after.datums.isEmpty() -> "Show all"
    after.bodies.containsAll(before.bodies) && after.datums.containsAll(before.datums) -> "Hide"
    before.bodies.containsAll(after.bodies) && before.datums.containsAll(after.datums) -> "Show"
    else -> ISOLATE_TITLE
}

/** Whether [shown] is what is isolated now, all else hidden; nothing, where nothing is isolated. */
fun PartView.isIsolated(shown: Showing): Boolean = isolated && othersThan(shown).let { it.bodies == hidden && it.datums == hiddenDatums }

/** Every body and construction geometry [shown] does not hold. */
internal fun PartView.othersThan(shown: Showing) = Showing(
    drawing.every.map { BodyId(it.id) }.filterNot { it in shown.bodies }.toSet(),
    session.evaluation.datums.keys.filterNot { it in shown.datums }.toSet(),
)

/** Shows again what isolating hid, and hides again what was hidden before it. */
fun PartView.stopIsolating() {
    hiding.beforeIsolating?.let { session.hiding = it }
}
