package dittocad.ui

import dittocad.kernel.topology.letGoOfReads

/**
 * One pair behind after another while [asked] is the search wanted, each collision shown as soon as it is found.
 * While an edit is worked out or a drag is under way it steps aside: the search that edit or drag ends with takes
 * over from it, what it answered kept ([Colliding.Search]).
 */
private fun Session.searchOn(asked: Colliding.Search, told: CollisionSearchTold) {
    if (behindOut === asked) behindOut = null
    if (collisionSearch !== asked) return
    asked.toShow(colliding)?.let { colliding = it }
    // What was read of the shapes of the parts no pair being asked or next reads is let go now, not when the document
    // comes to rest: the open part's stays, as dragging its faces reads it.
    asked.partsResting().forEach { part ->
        if (part !=
            active
        ) {
            resultOf(part).evaluation.bodies.values.forEach { it.solid.letGoOfReads() }
        }
    }
    told.after(asked, colliding?.collisions?.size ?: 0)
    if (asked.done) {
        collisionSearch = null
        collisionPairsAsked += asked.uncounted()
        collisionPartsHeld += asked.partsHeld
        collisionPartsTallied += asked.partsTallied
        if (!evaluating) restAfterSearch()
        if (asked.unmeasured > 0) {
            collisionMeasuring = asked
            asked.measuringAll = true
            measureOn(asked)
        }
    } else if (freeBehind) {
        searchBehind(asked, told)
    }
}

/**
 * The collisions [measuring] left unmeasured, measured one after another behind the engine while nothing else runs,
 * each shown as it is measured: an edit, a drag or a search started stops it, and the search after takes over what
 * it measured ([Colliding.Search]).
 */
private fun Session.measureOn(measuring: Colliding.Search) {
    if (behindOut === measuring) behindOut = null
    if (collisionMeasuring !== measuring) return
    measuring.toShow(colliding)?.let { colliding = it }
    measuring.partsResting().forEach { part ->
        if (part !=
            active
        ) {
            resultOf(part).evaluation.bodies.values.forEach { it.solid.letGoOfReads() }
        }
    }
    if (measuring.done) {
        collisionMeasuring = null
        collisionPairsAsked += measuring.uncounted()
        println("collision search: every collision measured, ${colliding?.collisions?.size ?: 0} collisions")
        if (!evaluating) restAfterSearch()
    } else if (freeBehind && collisionSearch == null) {
        measureBehind(measuring)
    }
}

/** Whether the next piece of the search or measuring may go behind the engine: no edit worked out, no drag, not held. */
private val Session.freeBehind: Boolean get() = !evaluating && !gesturing && !behindHeld

/** Hands the next piece of [search] behind the engine, [told] its progress. */
internal fun Session.searchBehind(search: Colliding.Search, told: CollisionSearchTold) {
    behindOut = search
    evaluations.runBehind(search::step) { searchOn(it, told) }
}

/** Hands the next collision [measuring] measures behind the engine. */
private fun Session.measureBehind(measuring: Colliding.Search) {
    behindOut = measuring
    evaluations.runBehind(measuring::step) { measureOn(it) }
}

/**
 * Hands on the search for collisions, or the measuring of what it found, where its last piece came back while an edit
 * was worked out or a drag was under way and none is behind now: a drag or a tool ended with nothing changed starts no
 * evaluation, whose end would search again, and the search stood still till the next edit.
 */
internal fun Session.resumeBehind() {
    if (!freeBehind || !evaluations.hasBesides || behindOut != null) return
    val search = collisionSearch
    val told = searchTold
    when {
        search != null && told != null -> searchBehind(search, told)
        search == null -> collisionMeasuring?.let(::measureBehind)
    }
}
