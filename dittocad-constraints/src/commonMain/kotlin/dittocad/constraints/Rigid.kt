package dittocad.constraints

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3

/**
 * [whole] with every set of parts its fixed relations hold as one taken as one part, its [rootOf], each part standing
 * at its [offsetOf] from it: an assembly of many parts held fast to each other is placed without solving for any, and
 * the solver is left only the parts other relations hold, in sets of their own ([pieces]). [reduced] relates the roots
 * alone, each relation at the same place as the one of [whole] it stands for in [standsFor]; the fixed relations a set
 * of parts did not need, as they hold already, are [closing].
 */
internal class Rigid(
    val whole: Assembly,
    val rootOf: Map<PartId, PartId>,
    val offsetOf: Map<PartId, Transform>,
    val reduced: Assembly,
    val standsFor: List<Relation>,
    val closing: List<Relation>,
) {
    /** Each part placed as its root is in [roots]. */
    fun expanded(roots: Map<PartId, Transform>): Map<PartId, Transform> =
        whole.placements.mapValues { (part, _) -> roots.getValue(rootOf.getValue(part)) after offsetOf.getValue(part) }

    /** The relations of [whole] that [relations] of [reduced] stand for. */
    fun original(relations: List<Relation>): List<Relation> =
        relations.map { relation -> standsFor[reduced.relations.indexOfFirst { it === relation }] }

    /**
     * The roots in sets that hold nothing of each other, each set an assembly of its own: the roots its relations and
     * limits hold, those with none each alone.
     */
    fun pieces(): List<Assembly> {
        val sets = Sets(reduced.placements.keys)
        reduced.relations.forEach { relation -> sets.join(relation.references.map { it.part }) }
        reduced.limits.forEach { sets.join(listOf(it.a.part, it.b.part)) }
        reduced.slides.forEach { sets.join(listOf(it.a.part, it.b.part)) }
        return reduced.placements.keys.groupBy(sets::of).values.map { parts ->
            val within = parts.toSet()
            Assembly(
                reduced.placements.filterKeys { it in within },
                reduced.grounded intersect within,
                reduced.relations.filter { relation -> relation.references.first().part in within },
                reduced.limits.filter { it.a.part in within },
                reduced.slides.filter { it.a.part in within },
            )
        }
    }

    companion object {
        /**
         * [assembly] with the parts its fixed relations hold together taken as one, each set's root a part grounded in it
         * where it has one; null where a set's fixed relations, or the places of the parts grounded in it, disagree, for
         * the solver to say which collide.
         */
        fun of(assembly: Assembly, tolerance: Double): Rigid? {
            val fixed = assembly.relations.filterIsInstance<Relation.Fixed>()
            val around = LinkedHashMap<PartId, MutableList<Pair<PartId, Transform>>>()
            fixed.forEach { relation ->
                around.getOrPut(relation.a.part, ::ArrayList) += relation.b.part to relation.relative
                around.getOrPut(relation.b.part, ::ArrayList) += relation.a.part to relation.relative.inverse()
            }
            val rootOf = LinkedHashMap<PartId, PartId>()
            val offsetOf = LinkedHashMap<PartId, Transform>()
            val order = assembly.placements.keys.sortedWith(compareBy({ it !in assembly.grounded }, { it.value }))
            for (root in order) {
                if (root in rootOf) continue
                rootOf[root] = root
                offsetOf[root] = Transform.IDENTITY
                val waiting = ArrayDeque(listOf(root))
                while (waiting.isNotEmpty()) {
                    val part = waiting.removeFirst()
                    around[part].orEmpty().filter { (next, _) -> next !in rootOf }.forEach { (next, relative) ->
                        rootOf[next] = root
                        offsetOf[next] = offsetOf.getValue(part) after relative
                        waiting += next
                    }
                }
            }
            val placements = assembly.placements
            val held = fixed.all { near(offsetOf.getValue(it.b.part), offsetOf.getValue(it.a.part) after it.relative, tolerance) }
            val grounded = assembly.grounded.all { part ->
                near(placements.getValue(part), placements.getValue(rootOf.getValue(part)) after offsetOf.getValue(part), tolerance)
            }
            if (!held || !grounded) return null
            val others = assembly.relations.filter { it !is Relation.Fixed }
            fun onto(reference: Reference) = reference.onto(rootOf.getValue(reference.part), offsetOf.getValue(reference.part))
            val reduced = Assembly(
                placements.filterKeys { rootOf[it] == it },
                assembly.grounded.map(rootOf::getValue).toSet(),
                others.map { it.onto(::onto) },
                assembly.limits.map { it.copy(a = onto(it.a) as Reference.Axis, b = onto(it.b) as Reference.Axis) },
                assembly.slides.map { it.copy(a = onto(it.a) as Reference.PlaneFace, b = onto(it.b) as Reference.Point) },
            )
            val tree = treeOf(fixed, rootOf)
            return Rigid(assembly, rootOf, offsetOf, reduced, others, fixed.filterNot { it in tree })
        }

        /** The fixed relations that first reach each part from its root, as [of] walks them; the rest close a loop. */
        private fun treeOf(fixed: List<Relation.Fixed>, rootOf: Map<PartId, PartId>): Set<Relation.Fixed> {
            val sets = Sets(rootOf.keys)
            return fixed.filter { sets.join(listOf(it.a.part, it.b.part)) }.toSet()
        }

        private fun near(one: Transform, other: Transform, tolerance: Double) =
            listOf(Vec3.ZERO, Vec3.X, Vec3.Y).all { one.point(it).distanceTo(other.point(it)) <= tolerance }
    }
}

/** [this] reference, on a part standing at [offset] from [root], as it stands on the root. */
private fun Reference.onto(root: PartId, offset: Transform): Reference = when (this) {
    is Reference.Point -> Reference.Point(root, offset.point(position))
    is Reference.Axis -> Reference.Axis(root, offset.point(origin), offset.direction(direction))
    is Reference.PlaneFace -> Reference.PlaneFace(root, offset.point(origin), offset.direction(normal))
}

/** [this] relation with each of its references taken [onto] another part. */
private fun Relation.onto(onto: (Reference) -> Reference): Relation {
    fun plane(reference: Reference.PlaneFace) = onto(reference) as Reference.PlaneFace
    fun axis(reference: Reference.Axis) = onto(reference) as Reference.Axis
    fun point(reference: Reference.Point) = onto(reference) as Reference.Point
    return when (this) {
        is Relation.Mate -> copy(a = plane(a), b = plane(b))
        is Relation.Concentric -> copy(a = axis(a), b = axis(b))
        is Relation.Parallel -> copy(a = axis(a), b = axis(b))
        is Relation.Distance -> copy(a = point(a), b = point(b))
        is Relation.Coincident -> copy(a = point(a), b = point(b))
        is Relation.Tangent -> copy(a = plane(a), b = axis(b))
        is Relation.Fixed -> copy(a = point(a), b = point(b))
        is Relation.Offset -> copy(a = plane(a), b = point(b))
        is Relation.Angle -> copy(a = axis(a), b = axis(b))
    }
}

/** Parts in sets, joined as relations hold them: each set known by one of its parts. */
private class Sets(parts: Collection<PartId>) {
    private val up = parts.associateWith { it }.toMutableMap()

    fun of(part: PartId): PartId {
        var at = part
        while (up.getValue(at) != at) at = up.getValue(at).also { up[at] = up.getValue(it) }
        return at
    }

    /** Joins the sets of [parts]; whether any two were apart. */
    fun join(parts: List<PartId>): Boolean = parts.drop(1).fold(false) { joined, part ->
        val (one, other) = of(parts.first()) to of(part)
        if (one == other) joined else true.also { up[other] = one }
    }
}
