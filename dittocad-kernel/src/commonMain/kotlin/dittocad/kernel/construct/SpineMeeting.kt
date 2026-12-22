package dittocad.kernel.construct

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3

internal class SpineMeeting(private val spines: List<Curve>, private val fit: Tolerance) {
    private class Foot(val point: Vec3, val tangent: Vec3)

    private inner class Step(val centre: Vec3) {
        val feet = spines.map { spine ->
            val t = spine.parameter(centre)
            Foot(spine.point(t), spine.derivative(t))
        }
        val error = feet.sumOf { (it.point - centre).let { gap -> gap dot gap } }

        fun next(): Step? {
            stillWanted()
            if (error == 0.0) return null
            val mean = feet.map { it.point }.reduce(Vec3::plus) / feet.size.toDouble()
            val proposed = listOfNotNull(common(), mean).distinct().filter { it.isFinite && it != centre }
            return proposed.map { Step(it) }.filter { it.error < error }.minByOrNull { it.error }
        }

        // Solve for one point on all tangent lines, measuring the shallow direction along the first.
        private fun common(): Vec3? {
            val lines = feet.filter { it.tangent.length > 0.0 }
            val axis = lines.firstOrNull()?.tangent?.normalized() ?: return null
            val frame = Frame.fromZ(centre, axis)
            val directions = lines.map { line ->
                val along = line.tangent.normalized()
                Vec3(along dot frame.x, along dot frame.y, along dot axis)
            }
            if (directions.none { (it cross Vec3.Z).length > fit.angular }) return null
            val offsets = lines.map { frame.toLocal(it.point) }
            return displacement(directions, offsets)?.let(frame::toWorld)
        }

        private fun displacement(directions: List<Vec3>, offsets: List<Vec3>): Vec3? {
            val rhs = directions.mapIndexed { i, t -> t cross (offsets[i] cross t) }.reduce(Vec3::plus)
            val (a, b, c) = listOf(Vec3.X, Vec3.Y, Vec3.Z).map { v ->
                directions.map { t -> t cross (v cross t) }.reduce(Vec3::plus)
            }
            val det = a dot (b cross c)
            if (det <= 0.0) return null
            return Vec3(rhs dot (b cross c), rhs dot (c cross a), rhs dot (a cross b)) / det
        }
    }

    fun near(point: Vec3): Vec3 = advance(Step(point))

    private tailrec fun advance(step: Step): Vec3 {
        val next = step.next() ?: return step.centre
        val settled = next.centre.distanceTo(step.centre) <= fit.linear &&
            next.feet.all { it.point.distanceTo(next.centre) <= fit.linear }
        return if (settled) next.centre else advance(next)
    }
}
