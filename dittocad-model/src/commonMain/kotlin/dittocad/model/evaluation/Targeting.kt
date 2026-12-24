package dittocad.model.evaluation

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope

/**
 * Acting with a volume, as [maker] does, on the targets a scope picks among [bodies]: a cut, an add or an
 * intersection. A feature's volume and a composite element's act the one way (owner, 2026-11-25). The tool, made in the
 * part, is carried to where each target's solid stands and acts on it there, the target keeping its motion: the small
 * operand goes to the large one, and no placed solid is laid out for it.
 */
internal class Targeting(
    private val bodies: Watched,
    private val maker: FeatureId,
    private val part: Part,
    private val tolerance: Tolerance,
) {
    /** [operation] applied with [tool] to the targets its scope picks. */
    fun operate(operation: Operation, tool: Body): Computed = Tool(tool).let { at ->
        when (operation) {
            Operation.NewBody -> error("a new body acts on no targets")
            is Operation.Cut -> cut(at, resolve(at, operation.targets, Acting.CUTTING))
            is Operation.Add -> add(at, resolve(at, operation.targets, Acting.ADDING).resolution)
            is Operation.Intersect -> intersect(at, resolve(at, operation.targets, Acting.INTERSECTING))
        }
    }

    /** [made], the tool in the part, and carried once to where the solids of each motion stand ([carriedTo]). */
    private class Tool(val made: Body) {
        private val carried = LinkedHashMap<Transform, Body>()

        fun at(own: Transform?): Body = own?.let { carried.getOrPut(it) { made.carriedTo(it) } } ?: made

        /** The tool where [volume]'s solid stands: carried whole, so a mirror image is cut as its source would be, mirrored. */
        @OptIn(RawPlacing::class)
        fun at(volume: Volume): Body = at(volume.own)
    }

    /**
     * The targets [scope] picks for [tool], and for each body found overlapping it what deciding so already made: what
     * the body shares with the tool, or for a cut what the tool leaves of it, so no body is worked through twice.
     */
    private class Resolved(val resolution: TargetResolution, val made: Map<BodyId, Volume>)

    private fun resolve(at: Tool, scope: TargetScope, acting: Acting): Resolved {
        val tool = at.made
        val missing = scope.include.filterNot { it in bodies }
        if (missing.isNotEmpty()) throw FeatureFailure(notThere(part, missing))
        val candidates = bodies.named.sorted().filter { it.creator != maker }
        val toolFaces = tool.faces.flatMapTo(LinkedHashSet()) { it.origins }
        val decided = candidates.map { decide(it, at, scope, acting, toolFaces) }
        if (scope.mode == TargetMode.INFERRED) bodies.apartFrom(tool.bounds, decided.map { it.first })
        return Resolved(
            TargetResolution(decided.map { it.first }.filter { it.reason.recorded }),
            decided.mapNotNull { (decision, made) -> made?.let { decision.body to it } }.toMap(),
        )
    }

    /**
     * Whether body [id] is a target of [tool] under [scope], and what deciding so made of it: what it shares with the
     * tool, or for a cut what the tool leaves of it. A cut has taken from a body when it leaves faces of the tool's
     * on it, and what it took is the lumps the cut parted from it.
     */
    private fun decide(id: BodyId, at: Tool, scope: TargetScope, acting: Acting, toolFaces: Set<FaceName>): Pair<TargetDecision, Volume?> =
        when {
            id in scope.exclude -> TargetDecision(id, TargetReason.EXCLUDED) to null
            scope.mode == TargetMode.LISTED ->
                TargetDecision(id, if (id in scope.include) TargetReason.LISTED else TargetReason.NOT_LISTED) to null
            id in scope.include -> TargetDecision(id, TargetReason.FORCED_IN) to null
            bodies.clearOf(id, at.made.bounds) -> TargetDecision(id, TargetReason.APART) to null
            acting == Acting.CUTTING -> {
                val target = checkNotNull(bodies.volume(id))
                val body = target.solid
                val tool = at.at(target)
                val (left, lumps) = kernel(Booleans.subtractSeeingTaken(body, tool, tolerance))
                val took = left.isEmpty || left.faces.any { face -> face.origins.any(toolFaces::contains) }
                val volume = if (took) volumeOf(lumps, body, left, tool) else 0.0
                val reason = if (volume > MIN_OVERLAP) TargetReason.OVERLAPS else TargetReason.TOUCHES_ONLY
                TargetDecision(id, reason, volume) to target.withSolid(left)
            }
            else -> {
                val target = checkNotNull(bodies.volume(id))
                val (body, tool) = target.solid to at.at(target)
                val shared = kernel(Booleans.intersect(body, tool, tolerance))
                val volume = if (shared.isEmpty) 0.0 else MassProperties.of(shared).volume
                val reason = when {
                    volume > MIN_OVERLAP -> TargetReason.OVERLAPS
                    acting == Acting.ADDING && sharesFace(body, tool) -> TargetReason.SHARES_FACE
                    else -> TargetReason.TOUCHES_ONLY
                }
                TargetDecision(id, reason, volume) to target.withSolid(shared)
            }
        }

    /**
     * What a cut with [tool] took of [body] to leave [left]: the [lumps] it parted from it, measured alone, as each is no
     * larger than the tool, however large the faces it was cut from. Where those come to nothing, or a cut worked another
     * way tells none, the faces it changed are measured before and after ([MassProperties.taken]).
     */
    private fun volumeOf(lumps: List<Body>, body: Body, left: Body, tool: Body): Double =
        lumps.sumOf { MassProperties.of(it).volume }.takeIf { it > MIN_OVERLAP } ?: MassProperties.taken(body, left, tool.bounds)

    /** Whether two solids that share no volume share a face: their union is then one shell fewer. */
    private fun sharesFace(body: Body, tool: Body): Boolean =
        kernel(Booleans.union(body, tool, tolerance)).shells.size < body.shells.size + tool.shells.size

    private fun cut(at: Tool, targets: Resolved): Computed = eachTarget(at.made, targets.resolution) { id ->
        targets.made[id]
            ?: checkNotNull(bodies.volume(id)).let { it.withSolid(kernel(Booleans.subtract(it.solid, at.at(it), tolerance))) }
    }

    /** Each target keeps what it shares with the tool, found already when the target was decided by its overlap. */
    private fun intersect(at: Tool, targets: Resolved): Computed = eachTarget(at.made, targets.resolution) { id ->
        targets.made[id]
            ?: checkNotNull(bodies.volume(id)).let { it.withSolid(kernel(Booleans.intersect(it.solid, at.at(it), tolerance))) }
    }

    /** Every target replaced by what [result] makes of it; a target left empty shows nothing there, and is still kept. */
    private fun eachTarget(tool: Body, targets: TargetResolution, result: (BodyId) -> Volume): Computed {
        val results = targets.targets.associateWith(result)
        val changed = results.filterValues { !it.isEmpty }
        val removed = results.keys.filterNot { it in changed }
        return Computed(
            changed,
            removed,
            FeatureOutcome.Done(modified = changed.keys.toList(), removed = removed, targets = targets),
            tool,
        )
    }

    /**
     * The tool added to [targets], merged into the first; meeting none, it is a volume of its own, as a new body is. The
     * merge is worked where the target of most faces stands: a target of another motion is laid out there, counted.
     */
    private fun add(at: Tool, targets: TargetResolution): Computed {
        val tool = at.made
        val chosen = targets.targets
        if (chosen.isEmpty()) {
            val id = BodyId.of(maker)
            return Computed(mapOf(id to Volume.of(tool)), emptyList(), FeatureOutcome.Done(created = listOf(id), targets = targets), tool)
        }
        val volumes = chosen.associateWith { checkNotNull(bodies.volume(it)) }

        // The merge is worked where one target stands; the others and the tool carried there whole.
        @OptIn(RawPlacing::class)
        val frame = volumes.values.maxBy { it.solid.faces.size }.own
        val merged = chosen.fold(at.at(frame)) { added, target ->
            kernel(Booleans.union(volumes.getValue(target).inFrameOf(frame), added, tolerance))
        }
        val (keeper, absorbed) = chosen.first() to chosen.drop(1)
        return Computed(
            mapOf(keeper to Volume.of(merged, frame)),
            absorbed,
            FeatureOutcome.Done(modified = listOf(keeper), removed = absorbed, targets = targets),
            tool,
        )
    }

    private fun <T> kernel(outcome: Outcome<T>): T = when (outcome) {
        is Outcome.Done -> outcome.value
        is Outcome.Failed -> throw FeatureFailure(problemOf(outcome.failure))
    }

    private companion object {
        const val MIN_OVERLAP = 1e-9
    }
}

/** What a feature does with its volume to the bodies it acts on, which decides how each is found to be one. */
private enum class Acting { CUTTING, ADDING, INTERSECTING }
