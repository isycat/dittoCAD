package dittocad.model.evaluation

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.code.Checked
import dittocad.model.code.CodeException
import dittocad.model.code.CodeMemo
import dittocad.model.code.Interpreter
import dittocad.model.code.checked
import dittocad.model.code.parseExpression
import dittocad.model.code.parseProgram
import dittocad.model.code.readNames
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Parameter
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.units.Dimension
import dittocad.model.units.Quantity
import kotlin.math.abs

/**
 * Evaluates documents. Results are cached by everything that decides them, so evaluating an edited document recomputes
 * only the features whose inputs changed: a feature's own definition and parameter values, and the bodies it reads.
 */
class Evaluator(private val tolerance: Tolerance = Tolerance.DEFAULT) {
    private val cache = HashMap<String, Computed>()
    private val memos = HashMap<FeatureId, CodeMemo>()
    private var usedLastRun = emptySet<String>()

    /** Cached feature results: never more than the last two evaluations used, so a long session stays bounded. */
    val cachedResults: Int get() = cache.size

    /** Features computed rather than taken from the cache, over this evaluator's lifetime. */
    var computations = 0
        private set

    fun evaluate(document: Document): Evaluation {
        val (parameters, parameterProblems) = parameterValues(document.parameters)
        val (order, cyclic) = evaluationOrder(document.features)
        val cycleProblems = cyclic.associateWith {
            Problem("depends on itself through ${cyclic.joinToString(" and ")}", it, remedy = "remove one of the listed targets")
        }
        val start = Model(
            outcomes = document.features.filter { it.suppressed }.associate { it.id to FeatureOutcome.Suppressed } +
                cycleProblems.mapValues { FeatureOutcome.Failed(it.value) },
            problems = parameterProblems + cycleProblems.values,
        )
        val end = order.fold(start) { model, id -> model.after(document.feature(id), parameters) }
        cache.keys.retainAll(end.used + usedLastRun)
        usedLastRun = end.used
        memos.keys.retainAll(document.features.map { it.id }.toSet())
        return Evaluation(order, end.bodies, ParameterValues(parameters, end.declared), end.outcomes, end.tools, end.problems)
    }

    /** The model with [feature] applied, its result taken from the cache when nothing that decides it changed. */
    private fun Model.after(feature: Feature, parameters: Map<String, Quantity>): Model {
        val inputs = if (feature.scope == null) emptyList() else bodies.keys.sorted()
        val read = referencedNames(feature).filter { it in parameters }.sorted().map { "$it=${parameters.getValue(it)}" }
        val key = "${feature.definition}|$read|${inputs.joinToString { "$it=${identities[it]}" }}"
        val computed = cache.getOrPut(key) {
            computations++
            Computation(feature, parameters, bodies).result()
        }
        return copy(
            bodies = bodies - computed.removed + computed.bodies,
            identities = identities - computed.removed + computed.bodies.keys.associateWith { "${key.hashCode()}:$it" },
            outcomes = outcomes + (feature.id to computed.outcome),
            tools = computed.tool?.let { tools + (feature.id to it) } ?: tools,
            declared = computed.declared?.let { declared + (feature.id to it) } ?: declared,
            problems = problems + listOfNotNull((computed.outcome as? FeatureOutcome.Failed)?.problem),
            used = used + key,
        )
    }

    /** One feature computed against the parameter values and the bodies the features before it left. */
    private inner class Computation(
        private val feature: Feature,
        private val parameters: Map<String, Quantity>,
        private val bodies: Map<BodyId, Body>,
    ) {
        fun result(): Computed = try {
            when (val definition = feature.definition) {
                is FeatureDefinition.Code -> runProgram(definition)
                is FeatureDefinition.Extrude -> extrude(definition)
            }
        } catch (failure: FeatureFailure) {
            Computed(emptyMap(), emptyList(), FeatureOutcome.Failed(failure.problem.copy(feature = feature.id)))
        }

        private fun runProgram(definition: FeatureDefinition.Code): Computed {
            val program = try {
                parseProgram(definition.source)
            } catch (failure: CodeException) {
                throw FeatureFailure(Problem(failure.diagnostic.message, source = failure.diagnostic.span), failure)
            }
            val memo = memos.getOrPut(feature.id) { CodeMemo() }
            val result = Interpreter(feature.id.value, parameters, memo, tolerance).run(program)
            result.diagnostic?.let { throw FeatureFailure(Problem(it.message, source = it.span)) }
            val made = result.bodies.mapKeys { (name, _) -> BodyId.of(feature.id, name) }
            return Computed(made, emptyList(), FeatureOutcome.Done(created = made.keys.toList()), declared = result.parameters)
        }

        private fun extrude(definition: FeatureDefinition.Extrude): Computed {
            val solid = sweep(definition)
            return when (val operation = definition.operation) {
                ExtrudeOperation.NewBody -> BodyId.of(feature.id).let { id ->
                    Computed(mapOf(id to solid), emptyList(), FeatureOutcome.Done(created = listOf(id)))
                }
                is ExtrudeOperation.Cut -> cut(solid, resolve(solid, operation.targets, joining = false))
                is ExtrudeOperation.Join -> join(solid, resolve(solid, operation.targets, joining = true))
            }
        }

        private fun sweep(definition: FeatureDefinition.Extrude): Body {
            val profile = when (val shape = definition.profile) {
                is ProfileDefinition.Rectangle -> Profile.rectangle(length(shape.width, "width"), length(shape.height, "height"))
                is ProfileDefinition.Circle -> Profile.circle(length(shape.radius, "radius"))
            }
            val (x, y, z) = definition.origin.zip(AXIS_NAMES, ::length)
            val origin = Vec3(x, y, z)
            val distance = length(definition.distance, "distance")
            val frame = when (definition.plane) {
                SketchPlane.XY -> Frame(origin, Vec3.X, Vec3.Y)
                SketchPlane.XZ -> Frame(origin, Vec3.X, Vec3.Z)
                SketchPlane.YZ -> Frame(origin, Vec3.Y, Vec3.Z)
            }
            val directed = if (distance >= 0.0) frame else Frame(origin, frame.x, -frame.y)
            return kernel(Solids.extrude(profile, directed, abs(distance), feature.id.value, tolerance))
        }

        private fun length(expression: String, what: String): Double {
            val quantity = try {
                Interpreter("", parameters).evaluate(parseExpression(expression))
            } catch (failure: CodeException) {
                throw FeatureFailure(Problem("$what '$expression': ${failure.diagnostic.message}"), failure)
            }
            if (quantity.dimension != Dimension.LENGTH) {
                throw FeatureFailure(Problem("$what '$expression' is ${quantity.dimension}, not a length"))
            }
            return quantity.value
        }

        private fun resolve(tool: Body, scope: TargetScope, joining: Boolean): TargetResolution {
            val missing = scope.include.filterNot { it in bodies }
            if (missing.isNotEmpty()) {
                throw FeatureFailure(
                    Problem(
                        "listed target(s) ${missing.joinToString()} no longer exist",
                        remedy = "remove them from the feature's targets or restore the features that made them",
                    ),
                )
            }
            val candidates = bodies.keys.sorted().filter { it.creator != feature.id }
            return TargetResolution(candidates.map { decide(it, bodies.getValue(it), tool, scope, joining) })
        }

        private fun decide(id: BodyId, body: Body, tool: Body, scope: TargetScope, joining: Boolean): TargetDecision = when {
            id in scope.exclude -> TargetDecision(id, TargetReason.EXCLUDED)
            scope.mode == TargetMode.LISTED ->
                TargetDecision(id, if (id in scope.include) TargetReason.LISTED else TargetReason.NOT_LISTED)
            id in scope.include -> TargetDecision(id, TargetReason.FORCED_IN)
            !body.bounds.overlaps(tool.bounds, tolerance.linear) -> TargetDecision(id, TargetReason.APART)
            else -> {
                val shared = kernel(Booleans.intersect(body, tool, tolerance))
                val volume = if (shared.isEmpty) 0.0 else MassProperties.of(shared).volume
                val reason = when {
                    volume > MIN_OVERLAP -> TargetReason.OVERLAPS
                    joining && sharesFace(body, tool) -> TargetReason.SHARES_FACE
                    else -> TargetReason.TOUCHES_ONLY
                }
                TargetDecision(id, reason, volume)
            }
        }

        /** Whether two solids that share no volume share a face: their union is then one shell fewer. */
        private fun sharesFace(body: Body, tool: Body): Boolean =
            kernel(Booleans.union(body, tool, tolerance)).shells.size < body.shells.size + tool.shells.size

        private fun cut(tool: Body, targets: TargetResolution): Computed {
            val results = targets.targets.associateWith { kernel(Booleans.subtract(bodies.getValue(it), tool, tolerance)) }
            val changed = results.filterValues { !it.isEmpty }
            val removed = results.keys.filterNot { it in changed }
            return Computed(
                changed,
                removed,
                FeatureOutcome.Done(modified = changed.keys.toList(), removed = removed, targets = targets),
                tool,
            )
        }

        private fun join(tool: Body, targets: TargetResolution): Computed {
            val chosen = targets.targets
            if (chosen.isEmpty()) {
                throw FeatureFailure(
                    Problem(
                        "the join meets no body to join to",
                        at = listOf(tool.bounds.center),
                        remedy = "move it onto a body or list a target",
                    ),
                )
            }
            val merged = chosen.fold(tool) { joined, target -> kernel(Booleans.union(bodies.getValue(target), joined, tolerance)) }
            val (keeper, absorbed) = chosen.first() to chosen.drop(1)
            return Computed(
                mapOf(keeper to merged),
                absorbed,
                FeatureOutcome.Done(modified = listOf(keeper), removed = absorbed, targets = targets),
                tool,
            )
        }

        private fun kernel(outcome: Outcome<Body>): Body = when (outcome) {
            is Outcome.Done -> outcome.value
            is Outcome.Failed -> throw FeatureFailure(problemOf(outcome.failure))
        }
    }

    private class FeatureFailure(val problem: Problem, cause: Throwable? = null) : RuntimeException(problem.message, cause)

    private companion object {
        const val MIN_OVERLAP = 1e-9
        val AXIS_NAMES = listOf("x", "y", "z")

        fun problemOf(failure: Failure) = Problem(failure.message, at = failure.at, faces = failure.faces, remedy = failure.remedy)
    }
}

/** What one feature does to the model, kept in the cache. */
private class Computed(
    val bodies: Map<BodyId, Body>,
    val removed: List<BodyId>,
    val outcome: FeatureOutcome,
    val tool: Body? = null,
    val declared: Map<String, Quantity>? = null,
)

/** What the features applied so far have made, with each body's cache identity and the cache keys read. */
private data class Model(
    val bodies: Map<BodyId, Body> = emptyMap(),
    val identities: Map<BodyId, String> = emptyMap(),
    val outcomes: Map<FeatureId, FeatureOutcome> = emptyMap(),
    val tools: Map<FeatureId, Body> = emptyMap(),
    val declared: Map<FeatureId, Map<String, Quantity>> = emptyMap(),
    val problems: List<Problem> = emptyList(),
    val used: Set<String> = emptySet(),
)

/** Parameter values in dependency order; each one that cannot be evaluated is a problem, not a stop. */
private tailrec fun parameterValues(
    pending: List<Parameter>,
    values: Map<String, Quantity> = emptyMap(),
    problems: List<Problem> = emptyList(),
): Pair<Map<String, Quantity>, List<Problem>> {
    val waiting = pending.map { it.name }.toSet()
    val blocked = waiting - values.keys
    val ready = pending.firstOrNull { parameter -> namesIn(parameter.expression).none { it in blocked } }
    val cycle = "depends on itself through ${waiting.joinToString()}"
    return when {
        pending.isEmpty() -> values to problems
        ready == null -> values to problems + pending.map { Problem(cycle, parameter = it.name) }
        else -> when (val value = checked { Interpreter("", values).evaluate(parseExpression(ready.expression)) }) {
            is Checked.Accepted -> parameterValues(pending - ready, values + (ready.name to value.value), problems)
            is Checked.Rejected -> parameterValues(
                pending - ready,
                values,
                problems + Problem(value.diagnostic.message, parameter = ready.name, source = value.diagnostic.span),
            )
        }
    }
}

/** Parameter names a feature's expressions or program read. */
private fun referencedNames(feature: Feature): Set<String> = when (val definition = feature.definition) {
    is FeatureDefinition.Extrude -> {
        val profile = when (val shape = definition.profile) {
            is ProfileDefinition.Rectangle -> listOf(shape.width, shape.height)
            is ProfileDefinition.Circle -> listOf(shape.radius)
        }
        (definition.origin + definition.distance + profile).flatMap(::namesIn).toSet()
    }
    is FeatureDefinition.Code -> checked { parseProgram(definition.source) }.valueOrNull()?.readNames().orEmpty()
}

private fun namesIn(expression: String): Set<String> = checked { parseExpression(expression) }.valueOrNull()?.readNames().orEmpty()
