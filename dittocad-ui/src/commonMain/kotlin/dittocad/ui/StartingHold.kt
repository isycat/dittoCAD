package dittocad.ui

import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId

/**
 * The arrow of the extrusion [feature] held from the start of its tool, no button pressed: the distance follows the
 * pointer over the view until a click sets it, or anything else changes the document, a number typed first of all. The
 * view keeps the distance while turning, moving or zooming, until the pointer moves again.
 */
internal class StartingHold(private val session: Session, private val feature: FeatureId) {
    private var arrow: AlongArrow? = null
    private var setting: Setting? = null
    private var asked = false

    /** Whether the edit under way is the hold's own. */
    var sets = false
        private set

    /** Takes the pointer's move [step] over the handles [now], none of its buttons pressed. */
    fun on(step: PointerStep, now: Grips) {
        if (session.view.operation != feature) return letGo()
        val held = arrow ?: take(now) ?: return
        val seen = now.seen
        val here = held.at(step.position, seen) ?: return
        val snap = snapOf(step)
        val length = held.lengthAt(here, step.position, seen, snap)
        session.view.dragging = LiveDrag(held.handle, length, snap)
        sets = true
        setting?.to(if (length == held.handle.length) null else held.handle.drag(length))
        sets = false
        opensOnTheModel(length)
        session.view.handleSteps++
    }

    /** Lets go of the arrow, the distance as it is. */
    fun letGo() {
        if (session.view.startingHold !== this) return
        session.view.startingHold = null
        if (arrow == null) return
        session.view.dragging = null
        session.endGesture()
        // Making it and pulling it to its first distance are one step to undo.
        session.operationFrom?.let(session.oneStep::since)
    }

    // Made with no distance it has no size on the model to type in: it has one as soon as it is pulled.
    private fun opensOnTheModel(length: Double) {
        if (asked || length == 0.0) return
        asked = true
        session.view.opening?.let { session.view.opening = it.copy(onModel = null) }
    }

    private fun take(now: Grips): AlongArrow? {
        val grab = now.drawn.firstNotNullOfOrNull { drawn -> (drawn.grab as? Grab.Along)?.takeIf { it.handle.name == HandleName.DISTANCE } }
            ?: return null
        setting = Setting(session, now.actions.set)
        session.beginGesture()
        return AlongArrow(grab).also { arrow = it }
    }
}

/** Holds the arrow of the extrusion just opened as a tool, where its distance is a number to drag. */
internal fun Session.holdFromStart() {
    val id = view.operation ?: return
    val extrude = part.featureOrNull(id)?.definition as? ExtrudeFeature ?: return
    if (extrude.extent == Extent.Distance) view.startingHold = StartingHold(this, id)
}
