package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.topology.Body

/** Work a face preview can avoid, measured across one full edit on the engine thread. */
class FaceEditWork {
    private val cuts = Booleans.runs
    private val cells = TracingWork.cells
    private val steps = TracingWork.walkSteps
    private val neighbours = MoveWork.neighboursCarried
    private val edges = MoveWork.edgesCarried
    private val closings = MoveWork.closings
    private val splits = MoveWork.splitMeetings

    fun warrantsProof(from: Body, made: Body): Boolean = from.faces.size != made.faces.size || rebuiltOrTraced()

    fun rebuiltOrTraced(): Boolean = reconstructed() || traced()

    private fun reconstructed() = cuts != Booleans.runs || closings != MoveWork.closings || splits != MoveWork.splitMeetings

    private fun traced(): Boolean {
        val carried = neighbours != MoveWork.neighboursCarried || edges != MoveWork.edgesCarried
        return carried || cells != TracingWork.cells || steps != TracingWork.walkSteps
    }
}
