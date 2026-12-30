package dittocad.kernel.topology

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3

// The first face's first outward normal ray leaves the single shell without crossing any other face.
internal class FirstExit(
    private val face: Face,
    private val at: Vec3,
    private val direction: Vec3,
    private val box: Aabb,
    private val fit: Tolerance,
) {
    private val reach = box.size.length + at.distanceTo(box.center) + 1.0

    fun remember(body: Body) {
        body.answers.kept = body.answers.kept + (Key to KeptAnswer(this, arrayOf(face)))
    }

    private fun away(wall: Face): Boolean {
        val bounds = wall.holding
        val low = bounds.minX > box.minX && bounds.minY > box.minY && bounds.minZ > box.minZ
        val high = bounds.maxX < box.maxX && bounds.maxY < box.maxY && bounds.maxZ < box.maxZ
        return low && high && !bounds.meetsSegment(at, direction, reach, fit.linear)
    }

    private fun keepsOrder(old: Face, now: Face): Boolean {
        val same = old.edges.size == now.edges.size && old.surface.isSearched == now.surface.isSearched
        val curves = old.edges.count { it.curve is BSplineCurve } == now.edges.count { it.curve is BSplineCurve }
        return same && curves && old !== face && away(old) && away(now)
    }

    private fun follows(before: Body, after: Body, changed: Map<Face, List<Face>>): Boolean = changed.all { (was, made) ->
        val now = made.singleOrNull() ?: return@all false
        if (now !== was && before.holds(now)) return@all false
        val sameRank = before.ranksHeld.value.rankOf(was) === after.ranksHeld.value.rankOf(now)
        sameRank && keepsOrder(was, now) && was.edges.indices.all { i ->
            before.keepsAcross(was.edges[i], after, now.edges[i], changed)
        }
    }

    private fun Body.keepsAcross(old: Edge, after: Body, now: Edge, changed: Map<Face, List<Face>>): Boolean {
        val beside = facesOn(old)
        if (old !== now && beside.any { it !in changed }) return false
        return beside.map { changed[it]?.singleOrNull() ?: it } == after.facesOn(now)
    }

    companion object {
        private object Key

        private fun of(body: Body): FirstExit? = body.answers.kept[Key]?.value as? FirstExit

        fun proves(body: Body, tolerance: Tolerance): Boolean = of(body)?.fit == tolerance.apartFromEdit

        // Each replacement occupies its old rank. The order across each edge preserves the shell walk and ties.
        fun carry(before: Body, after: Body, changed: Map<Face, List<Face>>) {
            val ray = of(before) ?: return
            val delta = after.descent ?: return
            val original = delta.from === before.answers && delta.gone == changed.keys
            val exact = original && delta.added == changed.values.flatten().toSet()
            if (exact && before.faces.size == after.faces.size && ray.follows(before, after, changed)) ray.remember(after)
        }
    }
}
