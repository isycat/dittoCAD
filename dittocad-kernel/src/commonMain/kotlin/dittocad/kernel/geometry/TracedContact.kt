package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3

internal class TracedContact private constructor(
    private val path: TouchingBranch,
    private val from: Double,
    private val to: Double,
    private val offset: Surface,
    private val wall: Surface,
    val speed: Double?,
) {
    fun along(axis: Vec3): List<Double>? = mapped(axis)?.let { path.outermost(listOf(it), from, to) }

    fun turns(axis: Vec3): List<Double>? = mapped(axis)?.let { path.extremes(it, from, to) }

    private fun mapped(axis: Vec3): Vec3? {
        val mapped = when {
            wall is Cylinder && offset is Cylinder -> {
                val axial = wall.frame.z * (axis dot wall.frame.z)
                axial * offset.radius + (axis - axial) * wall.radius
            }
            wall is Pipe && normalToGuide(wall, axis) -> axis
            else -> return null
        }
        return mapped.takeIf { it.length > 0.0 }?.normalized()
    }

    // Lifting off a planar guide scales the height above its plane by the ratio of the radii.
    private fun normalToGuide(pipe: Pipe, axis: Vec3): Boolean {
        val guide = pipe.spine as? IntersectionCurve ?: return false
        return listOf(guide.first, guide.second).any { it is Plane && (axis cross it.frame.z).length == 0.0 }
    }

    companion object {
        fun of(path: TouchingBranch, wall: Surface, from: Double, to: Double): TracedContact? {
            val trace = path.tail.trace
            if (from < path.start.length || to - path.start.length > trace.lengths.last() || !trace.regularChords) return null
            return listOf(path.first, path.second).firstNotNullOfOrNull { offset ->
                when {
                    offset is Cylinder && wall is Cylinder && offset.frame == wall.frame ->
                        TracedContact(path, from, to, offset, wall, null)
                    offset is Pipe && wall is Pipe ->
                        offset.speedOn(wall)?.let { TracedContact(path, from, to, offset, wall, it) }
                    else -> null
                }
            }
        }

        // Along a tube the guide stretches by 1 - rκₙ and each ring by r, in perpendicular directions.
        private fun Pipe.speedOn(wall: Pipe): Double? {
            if (spine !== wall.spine || varies || wall.varies) return null
            val bend = spine.curvatureBound()
            if (maxOf(radius, wall.radius) * bend >= 1.0) return null
            val along = (1.0 + wall.radius * bend) / (1.0 - radius * bend)
            return maxOf(wall.radius / radius, along) * ARC_PER_CHORD
        }
    }
}
