package dittocad.model.evaluation

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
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
 * intersection. A feature's volume and a composite element's act the one way (owner, 2026-11-25).
 */
internal class Targeting(
    private val bodies: Watched,
    private val maker: FeatureId,
    private val part: Part,
    private val tolerance: Tolerance,
) {
    /** [operation] applied with [tool] to the targets its scope picks. */
    fun operate(operation: Operation, tool: Body): Computed = when (operation) {
        Operation.NewBody -> error("a new body acts on no targets")
        is Operation.Cut -> cut(tool, resolve(tool, operation.targets, Acting.CUTTING))
        is Operation.Add -> add(tool, resolve(tool, operation.targets, Acting.ADDING).resolution)
        is Operation.Intersect -> intersect(tool, resolve(tool, operation.targets, Acting.INTERSECTING))
    }

    /**
     * The targets [scope] picks for [tool], and for each body found overlapping it what deciding so already made: what
     * the body shares with the tool, or for a cut what the tool leaves of it, so no body is worked through twice.
     */
    private class Resolved(val resolution: TargetResolution, val made: Map<BodyId, Body>)

    private fun resolve(tool: Body, scope: TargetScope, acting: Acting): Resolved {
        val missing = scope.include.filterNot { it in bodies }
        if (missing.isNotEmpty()) throw FeatureFailure(notThere(part, missing))
        val candidates = bodies.named.sorted().filter { it.creator != maker }
        val toolFaces = tool.faces.flatMapTo(HashSet()) { it.origins }
        val decided = candidates.map { decide(it, tool, scope, acting, toolFaces) }
        if (scope.mode == TargetMode.INFERRED) bodies.apartFrom(tool.bounds, decided.map { it.first })
        return Resolved(
            TargetResolution(decided.map { it.first }.filter { it.reason.recorded }),
            decided.mapNotNull { (decision, made) -> made?.let { decision.body to it } }.toMap(),
        )
    }

    /**
     * Whether body [id] is a target of [tool] under [scope], and what deciding so made of it: what it shares with the
     * tool, or for a cut what the tool leaves of it. A cut has taken from a body when it leaves faces of the tool's
     * on it, and what it took is the body's volume less what is left.
     */
    private fun decide(id: BodyId, tool: Body, scope: TargetScope, acting: Acting, toolFaces: Set<FaceName>): Pair<TargetDecision, Body?> =
        when {
            id in scope.exclude -> TargetDecision(id, TargetReason.EXCLUDED) to null
            scope.mode == TargetMode.LISTED ->
                TargetDecision(id, if (id in scope.include) TargetReason.LISTED else TargetReason.NOT_LISTED) to null
            id in scope.include -> TargetDecision(id, TargetReason.FORCED_IN) to null
            bodies.clearOf(id, tool.bounds) -> TargetDecision(id, TargetReason.APART) to null
            acting == Acting.CUTTING -> {
                val body = bodies.getValue(id)
                val left = kernel(Booleans.subtract(body, tool, tolerance))
                val took = left.isEmpty || left.faces.any { face -> face.origins.any(toolFaces::contains) }
                val volume = if (took) body.properties.volume - (if (left.isEmpty) 0.0 else left.properties.volume) else 0.0
                TargetDecision(id, if (volume > MIN_OVERLAP) TargetReason.OVERLAPS else TargetReason.TOUCHES_ONLY, volume) to left
            }
            else -> {
                val body = bodies.getValue(id)
                val shared = kernel(Booleans.intersect(body, tool, tolerance))
                val volume = if (shared.isEmpty) 0.0 else MassProperties.of(shared).volume
                val reason = when {
                    volume > MIN_OVERLAP -> TargetReason.OVERLAPS
                    acting == Acting.ADDING && sharesFace(body, tool) -> TargetReason.SHARES_FACE
                    else -> TargetReason.TOUCHES_ONLY
                }
                TargetDecision(id, reason, volume) to shared
            }
        }

    /** Whether two solids that share no volume share a face: their union is then one shell fewer. */
    private fun sharesFace(body: Body, tool: Body): Boolean =
        kernel(Booleans.union(body, tool, tolerance)).shells.size < body.shells.size + tool.shells.size

    private fun cut(tool: Body, targets: Resolved): Computed =
        eachTarget(tool, targets.resolution) { targets.made[it] ?: kernel(Booleans.subtract(bodies.getValue(it), tool, tolerance)) }

    /** Each target keeps what it shares with [tool], found already when the target was decided by its overlap. */
    private fun intersect(tool: Body, targets: Resolved): Computed = eachTarget(tool, targets.resolution) {
        targets.made[it] ?: kernel(Booleans.intersect(bodies.getValue(it), tool, tolerance))
    }

    /** Every target replaced by what [result] makes of it; a target left empty shows nothing there, and is still kept. */
    private fun eachTarget(tool: Body, targets: TargetResolution, result: (BodyId) -> Body): Computed {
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

    /** [tool] added to [targets], merged into the first; meeting none, it is a volume of its own, as a new body is. */
    private fun add(tool: Body, targets: TargetResolution): Computed {
        val chosen = targets.targets
        if (chosen.isEmpty()) {
            val id = BodyId.of(maker)
            return Computed(mapOf(id to tool), emptyList(), FeatureOutcome.Done(created = listOf(id), targets = targets), tool)
        }
        val merged = chosen.fold(tool) { added, target -> kernel(Booleans.union(bodies.getValue(target), added, tolerance)) }
        val (keeper, absorbed) = chosen.first() to chosen.drop(1)
        return Computed(
            mapOf(keeper to merged),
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
