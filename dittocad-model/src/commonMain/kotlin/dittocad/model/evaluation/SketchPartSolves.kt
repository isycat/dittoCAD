package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.kernel.construct.RegionMemory
import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId

/**
 * A sketch solved shape by shape: its points split into the parts no curve or constraint ties together, each part
 * solved as a sketch of its own and kept while its points and the parameters are as they were. A drag step that moves
 * one shape of a sketch of hundreds sets up and solves that one alone (owner, performance). The parts are worked out
 * again only when the sketch's curves or constraints change, which a drag step never does.
 *
 * Only a sketch drawn of lines, circles and arcs, with no text, no edge of the model and no offset, is solved so; and
 * only where every part solves: a conflict, a part that does not settle or a line solved down to nothing is the whole
 * sketch's to say, as it always said it ([solve] answers null).
 */
class SketchPartSolves {
    /** How many parts were solved rather than kept, over this one's life. */
    var solved = 0L
        private set

    private class Part(val points: IntArray, val curves: IntArray, val constraints: IntArray)

    private class Structure(
        val curves: List<SketchCurve>,
        val constraints: List<SketchConstraint>,
        val pointIds: List<SketchPointId>,
        val parts: List<Part>?,
    )

    private class Kept(val points: List<SketchPoint>, val parameters: Map<String, Quantity>, val solve: SketchSolve)

    private var structure: Structure? = null
    private var kept: Array<Kept?> = emptyArray()

    /** [sketch] solved part by part with [parameters], its regions found with [memory]; null where it is not solved so. */
    fun solve(sketch: SketchDefinition, parameters: Map<String, Quantity>, memory: RegionMemory?): SketchSolve? {
        if (sketch.texts.isNotEmpty()) return null
        val parts = structureOf(sketch).parts ?: return null
        // A part that cannot be set up is the whole sketch's to say, each constraint by its number in the whole.
        val solves = try {
            parts.mapIndexed { index, part -> partSolve(sketch, parameters, index, part) }
        } catch (_: SketchSetupFailure) {
            return null
        }
        if (solves.any { it.conflicting.isNotEmpty() || it.unsettled }) return null
        return merged(sketch, parts, solves, memory)
    }

    private fun partSolve(sketch: SketchDefinition, parameters: Map<String, Quantity>, index: Int, part: Part): SketchSolve {
        val points = part.points.map { sketch.points[it] }
        kept[index]?.takeIf { it.points == points && it.parameters == parameters }?.let { return it.solve }
        val alone = sketch.copy(
            points = points,
            curves = part.curves.map { sketch.curves[it] },
            constraints = part.constraints.map { sketch.constraints[it] },
            measuredAt = emptyList(),
        )
        return solveSketch(alone, parameters).also {
            solved++
            kept[index] = Kept(points, parameters, it)
        }
    }

    private fun merged(sketch: SketchDefinition, parts: List<Part>, solves: List<SketchSolve>, memory: RegionMemory?): SketchSolve {
        val partOf = IntArray(sketch.points.size)
        parts.forEachIndexed { index, part -> part.points.forEach { partOf[it] = index } }
        val points = LinkedHashMap<SketchPointId, Vec2>(sketch.points.size * 2)
        points[SketchPointId.ORIGIN] = solves.first().geometry.points.getValue(SketchPointId.ORIGIN)
        sketch.points.forEachIndexed { index, point -> points[point.id] = solves[partOf[index]].geometry.points.getValue(point.id) }
        val radii = LinkedHashMap<SketchCurveId, Double>()
        solves.forEach { radii += it.geometry.radii }
        val freedom = SketchFreedom(
            solves.sumOf { it.freedom.count },
            solves.flatMapTo(LinkedHashSet()) { it.freedom.points },
            solves.flatMapTo(LinkedHashSet()) { it.freedom.curves },
            LinkedHashMap<SketchPointId, List<Vec2>>().also { all -> solves.forEach { all += it.freedom.motions } },
        )
        val redundant = parts.indices.flatMapTo(LinkedHashSet()) { index -> solves[index].redundant.map { parts[index].constraints[it] } }
        // Radii in the order the sketch has its rounds, as solving it whole gives them.
        val ordered = sketch.curves.filterIsInstance<SketchCurve.Round>().associate { it.id to radii.getValue(it.id) }
        // Each free point's height as its shape solved it: a point off the plane stays off it, as solving it whole keeps it.
        val heights = LinkedHashMap<SketchPointId, Double>().also { all -> solves.forEach { all += it.geometry.heights } }
        return SketchSolve(sketch, SketchGeometry(points, ordered, heights = heights), freedom, redundant, emptySet(), memory)
    }

    private fun structureOf(sketch: SketchDefinition): Structure {
        structure?.takeIf { it.of(sketch) }?.let { return it }
        return Structure(sketch.curves, sketch.constraints, sketch.points.map { it.id }, partsOf(sketch)).also {
            structure = it
            kept = arrayOfNulls(it.parts?.size ?: 0)
        }
    }

    /** Whether this structure is [sketch]'s: its curves and constraints the very lists, its points the same, in order. */
    private fun Structure.of(sketch: SketchDefinition): Boolean = curves === sketch.curves && constraints === sketch.constraints &&
        pointIds.size == sketch.points.size && pointIds.indices.all { pointIds[it] == sketch.points[it].id }

    /** The parts of [sketch] no curve or constraint ties together, by index; null where it is not solved part by part. */
    private fun partsOf(sketch: SketchDefinition): List<Part>? {
        if (sketch.curves.any { it !is SketchCurve.Line && it !is SketchCurve.Round }) return null
        val tying = Tying(sketch)
        val curveAt = sketch.curves.map { tying.tie(it.points) }
        val constraintAt = sketch.constraints.map { constraint ->
            referencesOf(constraint)?.let { (points, curves) -> tying.tie(points + curves.flatMap(tying::pointsOf)) }
        }
        val parts = sketch.points.indices.groupBy(tying::root)
        if (null in curveAt || null in constraintAt || parts.size < 2) return null
        val partOfRoot = parts.keys.withIndex().associate { (index, root) -> root to index }
        val curvesOf = curveAt.indices.groupBy { partOfRoot.getValue(tying.root(checkNotNull(curveAt[it]))) }
        val constraintsOf = constraintAt.indices.groupBy { partOfRoot.getValue(tying.root(checkNotNull(constraintAt[it]))) }
        return parts.values.mapIndexed { index, points ->
            Part(points.toIntArray(), curvesOf[index].orEmpty().toIntArray(), constraintsOf[index].orEmpty().toIntArray())
        }
    }

    /** [sketch]'s points tied together by what holds several, by index. */
    private class Tying(private val sketch: SketchDefinition) {
        private val pointIndex = LinkedHashMap<SketchPointId, Int>(sketch.points.size * 2).also { index ->
            sketch.points.forEachIndexed { at, point -> index[point.id] = at }
        }
        private val curveIndex = LinkedHashMap<SketchCurveId, Int>(sketch.curves.size * 2).also { index ->
            sketch.curves.forEachIndexed { at, curve -> index[curve.id] = at }
        }
        private val joined = Joined(sketch.points.size)

        /** The points curve [id] is drawn through; one the sketch does not have where it has no such curve. */
        fun pointsOf(id: SketchCurveId): List<SketchPointId> = curveIndex[id]?.let { sketch.curves[it].points } ?: listOf(MISSING)

        /**
         * Ties [ids] together and gives the first of them, by index: the origin, which is fixed, ties nothing; null where
         * they are the origin alone or name a point the sketch does not have.
         */
        fun tie(ids: List<SketchPointId>): Int? {
            val indices = ids.filter { it != SketchPointId.ORIGIN }.map { pointIndex[it] ?: return null }
            if (indices.isEmpty()) return null
            joined.join(indices)
            return indices.first()
        }

        fun root(of: Int): Int = joined.root(of)

        private companion object {
            val MISSING = SketchPointId("")
        }
    }

    private class Joined(size: Int) {
        private val up = IntArray(size) { it }

        fun root(of: Int): Int {
            var at = of
            while (up[at] != at) at = up[at].also { up[at] = up[up[at]] }
            return at
        }

        fun join(indices: List<Int>) {
            indices.forEach { other ->
                val (a, b) = root(indices.first()) to root(other)
                if (a != b) up[maxOf(a, b)] = minOf(a, b)
            }
        }
    }
}

/**
 * The points and curves [constraint] holds; null for one that holds what lies outside the sketch, an edge of the model,
 * or a shape drawn off another, which only the whole sketch sets up.
 */
private fun referencesOf(constraint: SketchConstraint): Pair<List<SketchPointId>, List<SketchCurveId>>? = when (constraint) {
    is SketchConstraint.Coincident -> listOf(constraint.a, constraint.b) to emptyList()
    is SketchConstraint.Horizontal -> emptyList<SketchPointId>() to listOf(constraint.line)
    is SketchConstraint.Vertical -> emptyList<SketchPointId>() to listOf(constraint.line)
    is SketchConstraint.Parallel -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.Symmetric -> listOf(constraint.a, constraint.b) to listOf(constraint.line)
    is SketchConstraint.LinearPattern -> (constraint.points + constraint.copies.flatten()) to listOfNotNull(constraint.along)
    is SketchConstraint.CircularPattern -> (constraint.points + constraint.copies.flatten() + constraint.centre) to emptyList()
    is SketchConstraint.Collinear -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.Perpendicular -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.Equal -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.OnCurve -> listOf(constraint.point) to listOf(constraint.curve)
    is SketchConstraint.Midpoint -> listOf(constraint.point) to listOf(constraint.line)
    is SketchConstraint.Tangent -> listOfNotNull(constraint.at) to listOf(constraint.line, constraint.curve)
    is SketchConstraint.RoundsTouching -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.Concentric -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.PointGap -> listOf(constraint.point) to listOf(constraint.curve)
    is SketchConstraint.CurveGap -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.Fixed -> listOf(constraint.point) to emptyList()
    is SketchConstraint.Distance -> listOf(constraint.a, constraint.b) to emptyList()
    is SketchConstraint.HorizontalDistance -> listOf(constraint.a, constraint.b) to emptyList()
    is SketchConstraint.VerticalDistance -> listOf(constraint.a, constraint.b) to emptyList()
    is SketchConstraint.Radius -> emptyList<SketchPointId>() to listOf(constraint.curve)
    is SketchConstraint.Angle -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.Offset, is SketchConstraint.UsesEdge -> null
}
