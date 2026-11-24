package dittocad.kernel.construct

import dittocad.kernel.boolean.runOnFurtherPast
import dittocad.kernel.boolean.runOnReach
import dittocad.kernel.boolean.withWallsRunOnBeside
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName

/**
 * What the moves of [face] of this body a drag asks for next keep from one to the next, the walls run on beside it and
 * the faces round it made ready to be carried, worked out now, each by one move let go ([Shells.moveFaceWhile]). From
 * where the face stands, [from] nothing, the least moves either way, for the drag's first step; from further, a move
 * past where the walls beside it run on further than for [from] ([runOnFurtherPast]), the way it goes, for the step that
 * passes there, none where no wall beside it runs on or they run on no further. A move up to the same reach then takes
 * what the one made ready kept, and comes to what it would have alone. False where it was dropped, as [going] said.
 */
fun Body.readyToMove(face: FaceName, from: Double, tolerance: Tolerance = Tolerance.DEFAULT, going: () -> Boolean): Boolean {
    val past = runOnFurtherPast(from)
    val runsOn = { withWallsRunOnBeside(face, tolerance, runOnReach(from)) !== this }
    val ahead = when {
        from == 0.0 -> listOf(past, -past)
        past.isInfinite() || !runsOn() -> emptyList()
        else -> listOf(past * INTO_NEXT)
    }
    return ahead.all { Shells.moveFaceWhile(this, face, it, tolerance, going) != null }
}

// A move made ready past where the walls run on further goes half as far again: within the next reach, which ends at twice.
private const val INTO_NEXT = 1.5
