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
import dittocad.model.code.CodeException
import dittocad.model.code.CodeMemo
import dittocad.model.code.Interpreter
import dittocad.model.code.Parse
import dittocad.model.code.parseExpression
import dittocad.model.code.parseProgram
import dittocad.model.code.readNames
import dittocad.model.code.tryParseExpression
import dittocad.model.code.tryParseProgram
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.units.Dimension
import dittocad.model.units.Quantity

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

    private class Computed(
        val bodies: Map<BodyId, Body>,
        val removed: List<BodyId>,
        val outcome: FeatureOutcome,
        val tool: Body? = null,
        val declared: Map<String, Quantity>? = null,
    )

    fun evaluate(document: Document): Evaluation {
        val run = Run(document)
        val evaluation = run.evaluate()
        cache.keys.retainAll(run.used + usedLastRun)
        usedLastRun = run.used
        memos.keys.retainAll(document.features.map { it.id }.toSet())
        return evaluation
    }

    private inner class Run(private val document: Document) {
        private val problems = ArrayList<Problem>()
        private val bodies = LinkedHashMap<BodyId, Body>()
        private val keys = HashMap<BodyId, String>()
        private val outcomes = LinkedHashMap<FeatureId, FeatureOutcome>()
        private val tools = LinkedHashMap<FeatureId, Body>()
        private val codeParameters = LinkedHashMap<FeatureId, Map<String, Quantity>>()
        private val parameters = evaluateParameters()

        /** Cache keys this evaluation read or wrote. */
        val used = HashSet<String>()

        fun evaluate(): Evaluation {
            val (order, cyclic) = evaluationOrder(document.features)
            document.features.filter { it.suppressed }.forEach { outcomes[it.id] = FeatureOutcome.Suppressed }
            for (id in cyclic) {
                fail(
                    document.feature(id),
                    Problem(
                        "depends on itself through ${cyclic.joinToString(" and ")}",
                        id,
                        remedy = "remove one of the listed targets",
                    ),
                )
            }
            for (id in order) apply(document.feature(id))
            return Evaluation(
                order,
                bodies.toMap(),
                ParameterValues(parameters, codeParameters),
                outcomes,
                tools,
                problems,
            )
        }

        private fun fail(feature: Feature, problem: Problem) {
            problems += problem
            outcomes[feature.id] = FeatureOutcome.Failed(problem)
        }

        /** Parameters in dependency order; each one that cannot be evaluated is a problem, not a stop. */
        private fun evaluateParameters(): Map<String, Quantity> {
            val values = LinkedHashMap<String, Quantity>()
            val pending = document.parameters.toMutableList()
            while (pending.isNotEmpty()) {
                val waitingNames = pending.map { it.name }.toSet()
                val blocked = waitingNames - values.keys
                val ready = pending.firstOrNull { parameter -> namesIn(parameter.expression).none(blocked::contains) }
                if (ready == null) {
                    val cycle = waitingNames.joinToString()
                    pending.forEach { problems += Problem("depends on itself through $cycle", parameter = it.name) }
                    break
                }
                pending.remove(ready)
                evaluateParameter(ready.name, ready.expression, values)
            }
            return values
        }

        private fun evaluateParameter(name: String, expression: String, values: MutableMap<String, Quantity>) {
            when (val parsed = tryParseExpression(expression)) {
                is Parse.Rejected ->
                    problems +=
                        Problem(parsed.diagnostic.message, parameter = name, source = parsed.diagnostic.span)
                is Parse.Parsed -> try {
                    values[name] = Interpreter("", values).evaluate(parsed.value)
                } catch (failure: CodeException) {
                    problems += Problem(failure.diagnostic.message, parameter = name, source = failure.diagnostic.span)
                }
            }
        }

        /** Parameter names a feature's expressions or program read. */
        private fun referencedNames(feature: Feature): Set<String> = when (val definition = feature.definition) {
            is FeatureDefinition.Extrude -> {
                val expressions = definition.origin +
                    definition.distance +
                    when (val profile = definition.profile) {
                        is ProfileDefinition.Rectangle -> listOf(profile.width, profile.height)
                        is ProfileDefinition.Circle -> listOf(profile.radius)
                    }
                expressions.flatMap(::namesIn).toSet()
            }
            is FeatureDefinition.Code -> tryParseProgram(definition.source).valueOrNull()?.readNames().orEmpty()
        }

        private fun namesIn(expression: String): Set<String> =
            tryParseExpression(expression).valueOrNull()?.readNames().orEmpty()

        private fun apply(feature: Feature) {
            val operation = (feature.definition as? FeatureDefinition.Extrude)?.operation
            val inputs = if (operation == null ||
                operation == ExtrudeOperation.NewBody
            ) {
                emptyList()
            } else {
                bodies.keys.sorted()
            }
            val read = referencedNames(feature).filter {
                it in parameters
            }.sorted().map { "$it=${parameters.getValue(it)}" }
            val key = "${feature.definition}|$read|${inputs.joinToString { "$it=${keys[it]}" }}"
            used += key
            val computed = cache.getOrPut(key) {
                computations++
                compute(feature)
            }
            (computed.outcome as? FeatureOutcome.Failed)?.let { problems += it.problem }
            outcomes[feature.id] = computed.outcome
            computed.tool?.let { tools[feature.id] = it }
            computed.declared?.let { codeParameters[feature.id] = it }
            for (removed in computed.removed) {
                bodies.remove(removed)
                keys.remove(removed)
            }
            for ((id, body) in computed.bodies) {
                bodies[id] = body
                keys[id] = "${key.hashCode()}:$id"
            }
        }

        private fun compute(feature: Feature): Computed = try {
            when (val definition = feature.definition) {
                is FeatureDefinition.Code -> runProgram(feature, definition)
                is FeatureDefinition.Extrude -> extrude(feature, definition)
            }
        } catch (failure: FeatureFailure) {
            Computed(emptyMap(), emptyList(), FeatureOutcome.Failed(failure.problem.copy(feature = feature.id)))
        }

        private fun runProgram(feature: Feature, definition: FeatureDefinition.Code): Computed {
            val program = try {
                parseProgram(definition.source)
            } catch (failure: CodeException) {
                throw FeatureFailure(Problem(failure.diagnostic.message, source = failure.diagnostic.span), failure)
            }
            val memo = memos.getOrPut(feature.id) { CodeMemo() }
            val result = Interpreter(feature.id.value, parameters, memo, tolerance).run(program)
            result.diagnostic?.let { throw FeatureFailure(Problem(it.message, source = it.span)) }
            val made = result.bodies.mapKeys { (name, _) -> BodyId.of(feature.id, name) }
            return Computed(
                made,
                emptyList(),
                FeatureOutcome.Done(created = made.keys.toList()),
                declared = result.parameters,
            )
        }

        private fun extrude(feature: Feature, definition: FeatureDefinition.Extrude): Computed {
            val solid = sweep(feature, definition)
            return when (val operation = definition.operation) {
                ExtrudeOperation.NewBody -> Computed(
                    mapOf(BodyId.of(feature.id) to solid),
                    emptyList(),
                    FeatureOutcome.Done(created = listOf(BodyId.of(feature.id))),
                )
                is ExtrudeOperation.Cut -> cut(solid, resolve(feature, solid, operation.targets, joining = false))
                is ExtrudeOperation.Join -> join(solid, resolve(feature, solid, operation.targets, joining = true))
            }
        }

        private fun sweep(feature: Feature, definition: FeatureDefinition.Extrude): Body {
            val profile = when (val shape = definition.profile) {
                is ProfileDefinition.Rectangle -> Profile.rectangle(
                    length(shape.width, "width"),
                    length(shape.height, "height"),
                )
                is ProfileDefinition.Circle -> Profile.circle(length(shape.radius, "radius"))
            }
            val origin =
                Vec3(
                    length(definition.origin[0], "x"),
                    length(definition.origin[1], "y"),
                    length(definition.origin[2], "z"),
                )
            val distance = length(definition.distance, "distance")
            val frame = when (definition.plane) {
                SketchPlane.XY -> Frame(origin, Vec3.X, Vec3.Y)
                SketchPlane.XZ -> Frame(origin, Vec3.X, Vec3.Z)
                SketchPlane.YZ -> Frame(origin, Vec3.Y, Vec3.Z)
            }
            val directed = if (distance >= 0.0) frame else Frame(origin, frame.x, -frame.y)
            return kernel(Solids.extrude(profile, directed, kotlin.math.abs(distance), feature.id.value, tolerance))
        }

        private fun length(expression: String, what: String): Double {
            val quantity = try {
                Interpreter("", parameters).evaluate(parseExpression(expression))
            } catch (failure: CodeException) {
                throw FeatureFailure(Problem("$what '$expression': ${failure.diagnostic.message}"), failure)
            }
            if (quantity.dimension !=
                Dimension.LENGTH
            ) {
                throw FeatureFailure(Problem("$what '$expression' is ${quantity.dimension}, not a length"))
            }
            return quantity.value
        }

        private fun resolve(feature: Feature, tool: Body, scope: TargetScope, joining: Boolean): TargetResolution {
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

        private fun decide(id: BodyId, body: Body, tool: Body, scope: TargetScope, joining: Boolean): TargetDecision =
            when {
                id in scope.exclude -> TargetDecision(id, TargetReason.EXCLUDED)
                scope.mode == TargetMode.LISTED -> TargetDecision(
                    id,
                    if (id in
                        scope.include
                    ) {
                        TargetReason.LISTED
                    } else {
                        TargetReason.NOT_LISTED
                    },
                )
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
            val changed = LinkedHashMap<BodyId, Body>()
            val removed = ArrayList<BodyId>()
            for (target in targets.targets) {
                val result = kernel(Booleans.subtract(bodies.getValue(target), tool, tolerance))
                if (result.isEmpty) removed += target else changed[target] = result
            }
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
            val merged = chosen.fold(tool) { joined, target ->
                kernel(Booleans.union(bodies.getValue(target), joined, tolerance))
            }
            val keeper = chosen.first()
            return Computed(
                mapOf(keeper to merged),
                chosen.drop(1),
                FeatureOutcome.Done(modified = listOf(keeper), removed = chosen.drop(1), targets = targets),
                tool,
            )
        }

        private fun kernel(outcome: Outcome<Body>): Body = when (outcome) {
            is Outcome.Done -> outcome.value
            is Outcome.Failed -> throw FeatureFailure(problemOf(outcome.failure))
        }
    }

    private class FeatureFailure(val problem: Problem, cause: Throwable? = null) :
        RuntimeException(problem.message, cause)

    private companion object {
        const val MIN_OVERLAP = 1e-9

        fun problemOf(failure: Failure) =
            Problem(failure.message, at = failure.at, faces = failure.faces, remedy = failure.remedy)
    }
}
