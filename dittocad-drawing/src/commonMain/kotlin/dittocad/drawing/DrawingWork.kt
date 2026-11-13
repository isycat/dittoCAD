package dittocad.drawing

/**
 * The work making drawings cost, counted rather than timed: bodies [meshed], views [projected], bodies a section's cut
 * crosses and so [cut] by a Boolean, bodies whose lines in a view were made rather than kept ([redone]), points asked whether
 * they are hidden ([looks]) and faces asked whether they hide one ([tests]), pairs of pieces of lines asked whether they
 * cross ([asked]), and points of outlines left where the mesh had them ([unsettled]).
 */
data class DrawingWork(
    val meshed: Int = 0,
    val projected: Int = 0,
    val cut: Int = 0,
    val redone: Int = 0,
    val looks: Long = 0,
    val tests: Long = 0,
    val asked: Long = 0,
    val unsettled: Int = 0,
) {
    /** The work done since [before]. */
    operator fun minus(before: DrawingWork) = DrawingWork(
        meshed - before.meshed,
        projected - before.projected,
        cut - before.cut,
        redone - before.redone,
        looks - before.looks,
        tests - before.tests,
        asked - before.asked,
        unsettled - before.unsettled,
    )

    internal operator fun plus(projection: Projection) = copy(
        projected = projected + 1,
        redone = redone + projection.redone,
        looks = looks + projection.looks,
        tests = tests + projection.tests,
        asked = asked + projection.asked,
        unsettled = unsettled + projection.unsettled,
    )
}
