package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.Evaluated
import dittocad.code.Expression
import dittocad.code.Frontend
import dittocad.code.Script
import dittocad.code.Solid
import dittocad.code.Span
import dittocad.code.evaluate
import dittocad.code.parseMaths
import dittocad.code.readNames
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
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
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Parameter
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.document.expressions
import dittocad.model.document.instruction
import kotlin.math.abs

/**
 * Evaluates documents. Results are cached by everything that decides them, so evaluating an edited document recomputes
 * only the features whose inputs changed: a feature's own definition and parameter values, and the bodies it reads.
 * An element's result is cached whole, by what it is composed of and the parameter values its features read, so an edit
 * elsewhere does not even walk it. Within a feature, every instruction's solid is cached too, so an edited script
 * rebuilds only the bodies it changed. Code features run through [scripts], the front end of the language their source
 * is written in; an evaluator without one reports each code feature as a problem.
 */
class Evaluator(private val tolerance: Tolerance = Tolerance.DEFAULT, private val scripts: Frontend? = null) {
    private val cache = HashMap<String, Computed>()
    private val elementResults = HashMap<String, Model>()
    private val sketchResults = HashMap<String, SketchComputed>()
    private val instructions = InstructionCache(tolerance)
    private var usedLastRun = emptySet<String>()

    /** Cached feature and element results: never more than the last two evaluations used, so a long session stays bounded. */
    val cachedResults: Int get() = cache.size + elementResults.size

    /** Features computed rather than taken from the cache, over this evaluator's lifetime. */
    var computations = 0
        private set

    /** Instructions built into solids rather than taken from the cache, over this evaluator's lifetime. */
    val instructionsBuilt: Int get() = instructions.builds

    fun evaluate(document: Document): Evaluation = checkNotNull(evaluate(document) { false })

    /**
     * Evaluates [document] unless [superseded], asked before each feature applies, says the result is no longer wanted:
     * then it stops there and answers null. What it computed before stopping stays cached for the request that took its
     * place, and nothing else beyond what the last finished evaluation used.
     */
    fun evaluate(document: Document, superseded: () -> Boolean): Evaluation? {
        val (parameters, parameterProblems) = parameterValues(document.parameters)
        val run = Run(document, parameters, sketchesOf(document, parameters), superseded)
        return try {
            evaluated(run, parameterProblems)
        } catch (expected: Superseded) {
            keepOnly(run.consulted + usedLastRun)
            instructions.stopRun()
            null
        }
    }

    private fun evaluated(run: Run, parameterProblems: List<Problem>): Evaluation {
        val document = run.document
        val parameters = run.parameters
        val sketchOutcomes = run.sketches.mapValues { (id, sketch) ->
            sketch.problem?.let { FeatureOutcome.Failed(it.copy(feature = id)) } ?: FeatureOutcome.Done()
        }
        val start = Model(
            outcomes = document.features.filter { it.suppressed }.associate { it.id to FeatureOutcome.Suppressed } + sketchOutcomes,
            problems = parameterProblems + sketchOutcomes.values.mapNotNull { (it as? FeatureOutcome.Failed)?.problem },
            used = run.sketches.values.map { it.key }.toSet(),
        )
        val scoped = start.scope(null, run)
        // A sketch on a face is shown where its face ended up; one whose face is gone says so.
        val placed = run.sketches.mapNotNull { (id, sketch) ->
            sketch.solve?.let { solve ->
                run.frameOf(id, scoped.bodies)?.let {
                    id to
                        solve.on(it)
                }
            }
        }.toMap()
        val faceless = run.sketches.filter { (id, sketch) -> sketch.solve != null && id !in placed }.mapValues { (id, sketch) ->
            Problem(
                "the face ${sketch.face} it is drawn on is not there, or is not flat",
                id,
                remedy = "draw it on another face, or on a plane",
            )
        }
        val end = scoped.copy(
            outcomes = scoped.outcomes + faceless.mapValues { FeatureOutcome.Failed(it.value) },
            problems = scoped.problems + faceless.values,
        )
        keepOnly(end.used + usedLastRun)
        usedLastRun = end.used
        instructions.endRun()
        return Evaluation(
            end.order,
            end.bodies,
            ParameterValues(parameters, end.declared),
            end.outcomes,
            end.tools,
            end.problems,
            end.elementBodies,
            placed,
            end.scripts,
        )
    }

    private fun keepOnly(keys: Set<String>) {
        cache.keys.retainAll(keys)
        elementResults.keys.retainAll(keys)
        sketchResults.keys.retainAll(keys)
    }

    /** Raised before a feature applies when the evaluation's request has been superseded. */
    private class Superseded : RuntimeException("the evaluation was superseded")

    /**
     * One evaluation's document, its parameter values and its sketches, solved before any feature applies, and whether
     * its request has been superseded. [consulted] collects the cache keys it has read, for when it stops early.
     */
    private class Run(
        val document: Document,
        val parameters: Map<String, Quantity>,
        val sketches: Map<FeatureId, SketchComputed>,
        val superseded: () -> Boolean,
    ) {
        val consulted: MutableSet<String> = sketches.values.mapTo(HashSet()) { it.key }

        /** Stops the evaluation here if its request has been superseded. */
        fun checkWanted() {
            if (superseded()) throw Superseded()
        }

        /** The sketch [feature] sweeps, if it sweeps one. */
        fun sketchOf(feature: Feature): FeatureId? =
            ((feature.definition as? FeatureDefinition.Extrude)?.profile as? ProfileDefinition.Sketched)?.sketch

        /** The plane sketch [sketch] lies in: its own, or its face's among [bodies]. */
        fun frameOf(sketch: FeatureId, bodies: Map<BodyId, Body>): Frame? = sketches[sketch]?.let { computed ->
            computed.plane ?: computed.face?.let { planeOf(it, bodies.values) }
        }

        /** The feature that made the face sketch [feature] sweeps is drawn on: it applies first. */
        fun faceMakerOf(feature: Feature): FeatureId? = sketchOf(feature)?.let { sketches[it]?.face }?.let { makerOf(FaceName(it.value)) }

        /** The cache key of the sketch [feature] sweeps and of the plane it lies in, so a change to either recomputes the feature. */
        fun sketchKeyOf(feature: Feature, bodies: Map<BodyId, Body>): String? =
            sketchOf(feature)?.let { sketch -> "${sketches[sketch]?.key}@${frameOf(sketch, bodies)}" }
    }

    /** A sketch as solved, or why it could not be set up, with its plane or face and the cache key it was kept under. */
    private class SketchComputed(
        val solve: SketchSolve?,
        val problem: Problem?,
        val key: String,
        val plane: Frame?,
        val face: FaceReference?,
    )

    /** Every sketch that is not suppressed, solved, or taken from the cache when nothing that decides it changed. */
    private fun sketchesOf(document: Document, parameters: Map<String, Quantity>): Map<FeatureId, SketchComputed> =
        document.features.filterNot { it.suppressed }.mapNotNull { feature ->
            val sketch = (feature.definition as? FeatureDefinition.Sketch)?.sketch ?: return@mapNotNull null
            val read = namesIn(sketch).filter { it in parameters }.sorted().map { "$it=${parameters.getValue(it).key}" }
            val key = "sketch|$sketch|$read"
            feature.id to sketchResults.getOrPut(key) {
                computations++
                try {
                    val plane = planeOf(sketch, parameters)
                    solveSketch(sketch, parameters).let { solve ->
                        SketchComputed(
                            solve,
                            plane?.let { solve.on(it).problem } ?: conflict(solve),
                            key,
                            plane,
                            sketch.face,
                        )
                    }
                } catch (failure: SketchSetupFailure) {
                    SketchComputed(null, failure.problem, key, null, sketch.face)
                }
            }
        }.toMap()

    /**
     * The model with the scope of [element], or of the part when that is null, applied: each of its elements first, each
     * on its own bodies alone, then its own features in their order, acting on the bodies made in this scope so far.
     */
    private fun Model.scope(element: ElementId?, run: Run): Model {
        val withElements = run.document.elements.filter { it.parent == element }.sortedBy { it.id }
            .fold(this) { model, child -> model.including(child.id, elementResult(child.id, run)) }
        // Sketches make no bodies; they are solved before any feature applies.
        val (order, cyclic) = evaluationOrder(
            run::faceMakerOf,
            run.document.features.filter {
                it.element == element &&
                    it.definition !is FeatureDefinition.Sketch
            },
        )
        val cycles = cyclic.associateWith {
            Problem("depends on itself through ${cyclic.joinToString(" and ")}", it, remedy = "remove one of the listed targets")
        }
        val ready = withElements.copy(
            outcomes = withElements.outcomes + cycles.mapValues { FeatureOutcome.Failed(it.value) },
            problems = withElements.problems + cycles.values,
        )
        val end = order.fold(ready) { model, id -> model.after(run.document.feature(id), run) }
        return end.copy(order = end.order + order)
    }

    /** What [element] makes on its own, from the cache when nothing it is composed of, nor any value its features read, changed. */
    private fun elementResult(element: ElementId, run: Run): Model {
        val inside = run.document.within(element)
        val features = run.document.features.filter { it.element in inside }
        val read = features.flatMap(::referencedNames).filter {
            it in run.parameters
        }.distinct().sorted().map { "$it=${run.parameters.getValue(it).key}" }
        val swept = features.mapNotNull { run.sketchOf(it)?.let { sketch -> run.sketches[sketch]?.key } }
        val key = "element $element|${run.document.elements.filter { it.id in inside }}|$features|$read|$swept"
        run.consulted += key
        val result = elementResults.getOrPut(key) { Model().scope(element, run) }
        return result.copy(used = result.used + key)
    }

    /** The model with what [element] made on its own added to it. */
    private fun Model.including(element: ElementId, made: Model) = copy(
        bodies = bodies + made.bodies,
        identities = identities + made.identities,
        outcomes = outcomes + made.outcomes,
        tools = tools + made.tools,
        declared = declared + made.declared,
        scripts = scripts + made.scripts,
        problems = problems + made.problems,
        used = used + made.used,
        order = order + made.order,
        elementBodies = elementBodies + made.elementBodies + (element to made.bodies),
    )

    /** The model with [feature] applied, its result taken from the cache when nothing that decides it changed. */
    private fun Model.after(feature: Feature, run: Run): Model {
        val inputs = if (feature.scope == null) emptyList() else bodies.keys.sorted()
        val read = referencedNames(feature).filter { it in run.parameters }.sorted().map { "$it=${run.parameters.getValue(it).key}" }
        val key = "${feature.definition}|$read|${inputs.joinToString {
            "$it=${identities[it]}"
        }}|${run.sketchKeyOf(feature, bodies).orEmpty()}"
        run.checkWanted()
        run.consulted += key
        val computed = cache.getOrPut(key) {
            computations++
            Computation(feature, run, bodies).result()
        }
        return copy(
            bodies = bodies - computed.removed + computed.bodies,
            identities = identities - computed.removed + computed.bodies.keys.associateWith { "${key.hashCode()}:$it" },
            outcomes = outcomes + (feature.id to computed.outcome),
            tools = computed.tool?.let { tools + (feature.id to it) } ?: tools,
            declared = computed.declared?.let { declared + (feature.id to it) } ?: declared,
            scripts = computed.script?.let { scripts + (feature.id to it) } ?: scripts,
            problems = problems + listOfNotNull((computed.outcome as? FeatureOutcome.Failed)?.problem),
            used = used + key,
        )
    }

    /** Parameter names a feature's expressions or script read; a sketch a feature sweeps reads its own. */
    private fun referencedNames(feature: Feature): Set<String> = when (val definition = feature.definition) {
        is FeatureDefinition.Extrude -> definition.expressions.flatMap(::namesIn).toSet()
        is FeatureDefinition.Code -> scripts?.readNames(definition.source).orEmpty()
        is FeatureDefinition.Sketch -> namesIn(definition.sketch)
    }

    /** One feature computed against the parameter values and the bodies the features before it left. */
    private inner class Computation(private val feature: Feature, private val run: Run, private val bodies: Map<BodyId, Body>) {
        private val parameters = run.parameters

        fun result(): Computed = try {
            when (val definition = feature.definition) {
                is FeatureDefinition.Code -> runScript(definition)
                is FeatureDefinition.Extrude -> extrude(definition)
                is FeatureDefinition.Sketch -> error("a sketch is solved before features apply, never as one")
            }
        } catch (failure: FeatureFailure) {
            Computed(emptyMap(), emptyList(), FeatureOutcome.Failed(failure.problem.copy(feature = feature.id)))
        }

        private fun runScript(definition: FeatureDefinition.Code): Computed {
            val language = scripts ?: throw FeatureFailure(Problem("this evaluator has no script language to run code with"))
            val script = when (val run = language.run(definition.source, parameters)) {
                is Checked.Accepted -> run.value
                is Checked.Rejected -> run.diagnostics.first().let { throw FeatureFailure(Problem(it.message, source = it.span)) }
            }
            val declared = script.declarations.parameters.fold(emptyMap<String, Quantity>()) { values, parameter ->
                values + (parameter.name to value(parameter.value, parameter.span) { values[it] ?: parameters[it] })
            }
            val made = script.declarations.bodies.associate { body ->
                BodyId.of(feature.id, body.name) to build("${feature.id.value}/", body.solid, body.span) { declared[it] ?: parameters[it] }
            }
            return Computed(made, emptyList(), FeatureOutcome.Done(created = made.keys.toList()), declared = declared, script = script)
        }

        private fun value(expression: Expression, span: Span, values: (String) -> Quantity?): Quantity =
            when (val evaluated = expression.evaluate(values)) {
                is Evaluated.Value -> evaluated.quantity
                is Evaluated.Failed -> throw FeatureFailure(Problem(evaluated.reason, source = span))
            }

        private fun build(scope: String, solid: Solid, span: Span?, values: (String) -> Quantity?): Body = try {
            instructions.build(scope, solid, values)
        } catch (failure: InstructionFailure) {
            val kernel = failure.failure
            throw FeatureFailure(
                Problem(failure.reason, at = kernel?.at.orEmpty(), faces = kernel?.faces.orEmpty(), source = span, remedy = kernel?.remedy),
                failure,
            )
        }

        private fun extrude(definition: FeatureDefinition.Extrude): Computed {
            val solid = sweep(definition)
            return when (val operation = definition.operation) {
                ExtrudeOperation.NewBody -> BodyId.of(feature.id).let { id ->
                    Computed(mapOf(id to solid), emptyList(), FeatureOutcome.Done(created = listOf(id)))
                }
                is ExtrudeOperation.Cut -> cut(solid, resolve(solid, operation.targets, joining = false))
                is ExtrudeOperation.Join -> join(solid, resolve(solid, operation.targets, joining = true).resolution)
                is ExtrudeOperation.Intersect -> intersect(solid, resolve(solid, operation.targets, joining = false))
            }
        }

        /** The solid the extrusion sweeps: its instruction, built as a script's would be, or the regions of its sketch. */
        private fun sweep(definition: FeatureDefinition.Extrude): Body = when (val read = definition.instruction(feature.id.value)) {
            is Checked.Accepted -> build("", read.value, null) { parameters[it] }
            is Checked.Rejected -> throw FeatureFailure(Problem(read.diagnostics.first().message))
            null -> sketched((definition.profile as ProfileDefinition.Sketched).sketch, length(definition.distance, "distance"))
        }

        /** The regions sketch [sketch] bounds, swept [distance] along its plane's normal. */
        private fun sketched(sketch: FeatureId, distance: Double): Body {
            val (regions, frame) = regionsOf(sketch)
            return swept(regions, frame, distance)
        }

        /** The regions sketch [sketch] bounds and its plane, or the problem that keeps it from being swept. */
        private fun regionsOf(sketch: FeatureId): Pair<List<Profile>, Frame> {
            val computed = run.sketches[sketch]
            val frame = run.frameOf(sketch, bodies)
            val solved = computed?.solve?.takeIf { frame != null }?.on(checkNotNull(frame)) ?: throw FeatureFailure(
                computed?.problem?.let { Problem("the sketch $sketch it sweeps could not be solved: ${it.message}", remedy = it.remedy) }
                    ?: computed?.face?.let {
                        Problem(
                            "the face $it the sketch $sketch is drawn on is not there, or is not flat",
                            remedy = "draw it on another face",
                        )
                    }
                    ?: Problem("the sketch $sketch it sweeps is not there, or is suppressed", remedy = "restore the sketch"),
            )
            val found = solved.regions
            val problem = when {
                solved.conflicting.isNotEmpty() ->
                    Problem("the sketch $sketch it sweeps has constraints that cannot all hold", remedy = "fix the sketch's conflict first")
                found is Outcome.Failed -> problemOf(found.failure)
                found is Outcome.Done && found.value.isEmpty() -> Problem(
                    "the sketch bounds no region",
                    remedy = "close a loop of its curves",
                )
                else -> null
            }
            problem?.let { throw FeatureFailure(it) }
            return (found as Outcome.Done).value to solved.frame
        }

        /** [profiles] drawn in [frame] swept [distance] along its normal, one solid of them all. */
        private fun swept(profiles: List<Profile>, frame: Frame, distance: Double): Body {
            // A negative distance sweeps the profile, where it is drawn, the other way along the normal.
            val start = if (distance >= 0.0) frame else frame.copy(origin = frame.origin + frame.z * distance)
            val solids = profiles.mapIndexed { index, profile ->
                val name = if (profiles.size == 1) feature.id.value else "${feature.id.value}.r$index"
                kernel(Solids.extrude(profile, start, abs(distance), name, tolerance))
            }
            return solids.reduce { joined, next -> kernel(Booleans.union(joined, next, tolerance)) }
        }

        private fun length(expression: String, what: String): Double {
            val quantity = when (val value = evaluateExpression(expression, parameters)) {
                is Checked.Accepted -> value.value
                is Checked.Rejected -> throw FeatureFailure(Problem("$what '$expression': ${value.diagnostics.first().message}"))
            }
            val problem = when {
                quantity.dimension != Dimension.LENGTH -> Problem("$what '$expression' is ${quantity.dimension}, not a length")
                !quantity.value.isFinite() -> Problem(notFinite(what, expression), remedy = NOT_FINITE_REMEDY)
                else -> return quantity.value
            }
            throw FeatureFailure(problem)
        }

        /** The targets [scope] picks for [tool], and the volume each body found overlapping it shares with it. */
        private inner class Resolved(val resolution: TargetResolution, val shared: Map<BodyId, Body>)

        private fun resolve(tool: Body, scope: TargetScope, joining: Boolean): Resolved {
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
            val decided = candidates.map { decide(it, bodies.getValue(it), tool, scope, joining) }
            return Resolved(
                TargetResolution(decided.map { it.first }),
                decided.mapNotNull { (decision, shared) -> shared?.let { decision.body to it } }.toMap(),
            )
        }

        /** Whether body [id] is a target of [tool] under [scope], and what it shares with [tool] where that was found. */
        private fun decide(id: BodyId, body: Body, tool: Body, scope: TargetScope, joining: Boolean): Pair<TargetDecision, Body?> = when {
            id in scope.exclude -> TargetDecision(id, TargetReason.EXCLUDED) to null
            scope.mode == TargetMode.LISTED ->
                TargetDecision(id, if (id in scope.include) TargetReason.LISTED else TargetReason.NOT_LISTED) to null
            id in scope.include -> TargetDecision(id, TargetReason.FORCED_IN) to null
            !body.bounds.overlaps(tool.bounds, tolerance.linear) -> TargetDecision(id, TargetReason.APART) to null
            else -> {
                val shared = kernel(Booleans.intersect(body, tool, tolerance))
                val volume = if (shared.isEmpty) 0.0 else MassProperties.of(shared).volume
                val reason = when {
                    volume > MIN_OVERLAP -> TargetReason.OVERLAPS
                    joining && sharesFace(body, tool) -> TargetReason.SHARES_FACE
                    else -> TargetReason.TOUCHES_ONLY
                }
                TargetDecision(id, reason, volume) to shared
            }
        }

        /** Whether two solids that share no volume share a face: their union is then one shell fewer. */
        private fun sharesFace(body: Body, tool: Body): Boolean =
            kernel(Booleans.union(body, tool, tolerance)).shells.size < body.shells.size + tool.shells.size

        private fun cut(tool: Body, targets: Resolved): Computed =
            eachTarget(tool, targets.resolution) { kernel(Booleans.subtract(bodies.getValue(it), tool, tolerance)) }

        /** Each target keeps what it shares with [tool], found already when the target was decided by its overlap. */
        private fun intersect(tool: Body, targets: Resolved): Computed = eachTarget(tool, targets.resolution) {
            targets.shared[it] ?: kernel(Booleans.intersect(bodies.getValue(it), tool, tolerance))
        }

        /** Every target replaced by what [result] makes of it; a target left empty is used up. */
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
    val script: Script? = null,
)

/**
 * What the features applied so far have made, with each body's cache identity and the cache keys read, the order the
 * features applied in, and what each element made on its own.
 */
private data class Model(
    val bodies: Map<BodyId, Body> = emptyMap(),
    val identities: Map<BodyId, String> = emptyMap(),
    val outcomes: Map<FeatureId, FeatureOutcome> = emptyMap(),
    val tools: Map<FeatureId, Body> = emptyMap(),
    val declared: Map<FeatureId, Map<String, Quantity>> = emptyMap(),
    val scripts: Map<FeatureId, Script> = emptyMap(),
    val problems: List<Problem> = emptyList(),
    val used: Set<String> = emptySet(),
    val order: List<FeatureId> = emptyList(),
    val elementBodies: Map<ElementId, Map<BodyId, Body>> = emptyMap(),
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
        else -> when (val value = evaluateExpression(ready.expression, values)) {
            is Checked.Accepted -> parameterValues(pending - ready, values + (ready.name to value.value), problems)
            is Checked.Rejected -> parameterValues(
                pending - ready,
                values,
                problems + value.diagnostics.first().let { Problem(it.message, parameter = ready.name, source = it.span) },
            )
        }
    }
}

private fun namesIn(expression: String): Set<String> = parseMaths(expression).valueOrNull()?.readNames().orEmpty()
