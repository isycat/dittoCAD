package dittocad.ui

import dittocad.kernel.construct.Shells
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName

/**
 * How far each face picked can be pressed or pulled, as distances of the press-pull that moves it: worked out once for
 * the bodies as they are, kept while a handle is held so the drag stops where it would have at the press, and let go of
 * when the bodies change. It holds the faces of one set of bodies at a time.
 */
class FaceReach {
    private var of: List<Body> = emptyList()
    private val reaches = HashMap<Pair<Body, FaceName>, ClosedFloatingPointRange<Double>>()

    /**
     * The distances [face] of [body] can be moved to, its press-pull at [distance] now, among [bodies]: as [Shells.moveRange]
     * finds from where it is; while [held], as they were.
     */
    fun of(bodies: List<Body>, held: Boolean, body: Body, face: FaceName, distance: Double): ClosedFloatingPointRange<Double> {
        if (!held && bodies != of) {
            reaches.clear()
            of = bodies
        }
        return reaches.getOrPut(body to face) { Shells.moveRange(body, face).let { (distance + it.start)..(distance + it.endInclusive) } }
    }
}
