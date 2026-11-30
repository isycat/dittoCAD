package dittocad.ui

/**
 * Where the app keeps when each turn or pan of the view by a drag began, for its log: told as the button goes down, as
 * the drag leaves the dead zone, and as it first moves the view, once each a drag, never for a move of the pointer.
 */
interface OrbitStartLog {
    /** The primary or another button went down on the view, as a turn or a pan would begin. */
    fun pressed()

    /** The drag pressed last left the dead zone and moves the view. */
    fun leftDeadZone()

    /** The drag first moved the view: a turn ([orbit]) or a pan; [behind] names what works behind the window then. */
    fun moved(orbit: Boolean, behind: String)
}

/** The log the viewport tells its view drags' starts to; none where nothing keeps them. */
object OrbitStarts {
    var log: OrbitStartLog? = null
}

/** What works behind the window of [session] now, as a view drag starts: what its log names; "nothing" where none. */
internal fun behindOf(session: Session): String =
    listOfNotNull("evaluating".takeIf { session.evaluating }, "collisions".takeIf { session.collisionSearch != null })
        .joinToString("+").ifEmpty { "nothing" }
