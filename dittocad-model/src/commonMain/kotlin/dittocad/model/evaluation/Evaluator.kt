package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.Decimal
import dittocad.code.Evaluated
import dittocad.code.Expression
import dittocad.code.Frontend
import dittocad.code.ParameterRole
import dittocad.code.Point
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
import dittocad.kernel.construct.Prisms
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.Extent
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Parameter
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.document.expressions
import dittocad.model.document.instruction
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import dittocad.code.units.Unit as MeasureUnit

/**
 * Evaluates parts, each on its own with its document's parameters in scope. Results are cached by everything that
 * decides them, so evaluating an edited part recomputes only the features whose inputs changed: a feature's own
 * definition and parameter values, and the bodies it reads. An element's result is cached whole, by what it is composed
 * of and the parameter values its features read, so an edit elsewhere does not even walk it. Within a feature, every
 * instruction's solid is cached too, so an edited script rebuilds only the bodies it changed. Each part has a cache of
 * its own, so evaluating one leaves another's as it was; a part gone from its document takes its cache with it. Code
 * features run through [scripts], the front end of the language their source is written in; an evaluator without one
 * reports each code feature as a problem.
 */
class Evaluator(private val tolerance: Tolerance = Tolerance.DEFAULT, private val scripts: Frontend? = null) {
    private val parts = HashMap<PartId, PartEvaluator>()
    private var computedByGoneParts = 0
    private var builtByGoneParts = 0

    /** Cached feature and element results: never more than the last two evaluations of each part used, so a long session stays bounded. */
    val cachedResults: Int get() = parts.values.sumOf { it.cachedResults }

    /** Features computed rather than taken from the cache, over this evaluator's lifetime. */
    val computations: Int get() = computedByGoneParts + parts.values.sumOf { it.computations }

    /** Instructions built into solids rather than taken from the cache, over this evaluator's lifetime. */
    val instructionsBuilt: Int get() = builtByGoneParts + parts.values.sumOf { it.instructionsBuilt }

    /** Evaluates [part] with [shared], its document's parameters, in scope. */
    fun evaluate(part: Part, shared: List<Parameter> = emptyList()): Evaluation = checkNotNull(evaluate(part, shared) { false })

    /**
     * Evaluates [part] with [shared], its document's parameters, in scope, unless [superseded], asked before each feature
     * applies, says the result is no longer wanted: then it stops there and answers null. What it computed before
     * stopping stays cached for the request that took its place, and nothing else beyond what the part's last finished
     * evaluation used.
     */
    fun evaluate(part: Part, shared: List<Parameter> = emptyList(), superseded: () -> Boolean): Evaluation? =
        parts.getOrPut(part.id) { PartEvaluator(tolerance, scripts) }.evaluate(part, shared, superseded)

    /** Evaluates [document]'s part [part] with the document's parameters in scope. */
    fun evaluate(document: Document, part: PartId): Evaluation = checkNotNull(evaluate(document, part) { false })

    /** Evaluates [document]'s part [part] as [evaluate] does a part alone, first dropping the caches of parts it no longer has. */
    fun evaluate(document: Document, part: PartId, superseded: () -> Boolean): Evaluation? {
        val kept = document.parts.mapTo(HashSet()) { it.id }
        parts.keys.filterNot { it in kept }.forEach { gone ->
            parts.remove(gone)?.let {
                computedByGoneParts += it.computations
                builtByGoneParts += it.instructionsBuilt
            }
        }
        return evaluate(document.part(part), document.parameters, superseded)
    }
}

/** One part's evaluations and their caches. */
private class PartEvaluator(private val tolerance: Tolerance, private val scripts: Frontend?) {
    private val cache = HashMap<String, Computed>()
    private val elementResults = HashMap<String, Model>()
    private val sketchResults = HashMap<String, SketchComputed>()
    private val instructions = InstructionCache(tolerance)
    private var usedLastRun = emptySet<String>()

    /**
     * The parameter names each feature's definition reads: a script as its front end found them, an extrusion's
     * expressions as maths reads them. A definition is read when it is first evaluated or edited, not again on every
     * evaluation, so an edit elsewhere costs a feature nothing, and a code feature no more than an extrusion. Kept for
     * the definitions the last two evaluations read.
     */
    private val namesRead = HashMap<FeatureDefinition, Set<String>>()
    private var definitionsReadLastRun = emptySet<FeatureDefinition>()

    val cachedResults: Int get() = cache.size + elementResults.size

    var computations = 0
        private set

    val instructionsBuilt: Int get() = instructions.builds

    fun evaluate(part: Part, shared: List<Parameter>, superseded: () -> Boolean): Evaluation? {
        val scope = scopeOf(part, shared)
        val parameters = scope.inScope
        val placedDatums = datumsOf(part, parameters)
        val datums = placedDatums.mapNotNull { (id, placed) -> placed.first?.let { id to it } }.toMap()
        val datumProblems = placedDatums.mapNotNull { (id, placed) -> placed.second?.copy(feature = id) }
        val run = Run(part, parameters, datums, sketchesOf(part, parameters, datums), superseded)
        return try {
            evaluated(run, scope, scope.problems + datumProblems)
        } catch (expected: Superseded) {
            keepOnly(run.consulted + usedLastRun)
            namesRead.keys.retainAll(run.definitionsRead + definitionsReadLastRun)
            instructions.stopRun()
            null
        }
    }

    private fun evaluated(run: Run, scope: Scope, parameterProblems: List<Problem>): Evaluation {
        val part = run.part
        val sketchOutcomes = run.sketches.mapValues { (id, sketch) ->
            sketch.problem?.let { FeatureOutcome.Failed(it.copy(feature = id)) } ?: FeatureOutcome.Done()
        }
        val datumOutcomes = part.features.filter {
            it.definition is FeatureDefinition.Construction && !it.suppressed
        }.associate { feature ->
            feature.id to (parameterProblems.firstOrNull { it.feature == feature.id }?.let(FeatureOutcome::Failed) ?: FeatureOutcome.Done())
        }
        val ledger = Ledger()
        ledger.outcomes.putAll(
            part.features.filter {
                it.suppressed
            }.associate { it.id to FeatureOutcome.Suppressed } + sketchOutcomes + datumOutcomes,
        )
        ledger.problems += parameterProblems + sketchOutcomes.values.mapNotNull { (it as? FeatureOutcome.Failed)?.problem }
        ledger.used += run.sketches.values.map { it.key }
        ledger.scope(null, run)
        // A sketch on a face is shown where its face ended up; one whose face is gone says so.
        val placed = run.sketches.mapNotNull { (id, sketch) ->
            sketch.solve?.let { solve -> run.frameOf(id, ledger.bodies)?.let { id to solve.on(it) } }
        }.toMap()
        val faceless = run.sketches.filter { (id, sketch) -> sketch.solve != null && id !in placed }.mapValues { (id, sketch) ->
            Problem(
                "the face ${sketch.face} it is drawn on is not there, or is not flat",
                id,
                remedy = "draw it on another face, or on a plane",
            )
        }
        ledger.outcomes.putAll(faceless.mapValues { FeatureOutcome.Failed(it.value) })
        ledger.problems += faceless.values
        val end = ledger.made()
        keepOnly(end.used + usedLastRun)
        usedLastRun = end.used
        namesRead.keys.retainAll(run.definitionsRead + definitionsReadLastRun)
        definitionsReadLastRun = run.definitionsRead
        instructions.endRun()
        return Evaluation(
            end.order,
            end.bodies,
            ParameterValues(scope.inScope, scope.ofDocument, end.declared),
            end.outcomes,
            end.tools,
            end.problems,
            end.elementBodies,
            placed,
            end.scripts,
            end.featureBodies,
            run.datums,
            end.handles,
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
     * One evaluation's part, the parameter values in its scope and its sketches, solved before any feature applies, and whether
     * its request has been superseded. [consulted] collects the cache keys it has read, for when it stops early.
     */
    private class Run(
        val part: Part,
        val parameters: Map<String, Quantity>,
        val datums: Map<FeatureId, DatumGeometry>,
        val sketches: Map<FeatureId, SketchComputed>,
        val superseded: () -> Boolean,
    ) {
        /** Where the construction plane [feature] runs up to lies, so a change to it recomputes the feature. */
        fun datumKeyOf(feature: Feature): String? =
            ((feature.definition as? FeatureDefinition.Extrude)?.extent as? Extent.UpTo)?.let { "${datums[it.plane]}" }

        private val features = part.features.associateBy { it.id }

        fun feature(id: FeatureId): Feature = features.getValue(id)

        val consulted: MutableSet<String> = sketches.values.mapTo(HashSet()) { it.key }

        /** The definitions whose names this evaluation read. */
        val definitionsRead: MutableSet<FeatureDefinition> = HashSet()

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

    /**
     * Every construction plane and line that is not suppressed, placed where its expressions put it, or the problem that
     * keeps it from being placed.
     */
    private fun datumsOf(part: Part, parameters: Map<String, Quantity>): Map<FeatureId, Pair<DatumGeometry?, Problem?>> =
        part.features.filterNot { it.suppressed }.mapNotNull { feature ->
            val datum = (feature.definition as? FeatureDefinition.Construction)?.datum ?: return@mapNotNull null
            feature.id to try {
                val (x, y, z) = datum.origin.zip(AXIS_NAMES) { expression, axis -> measuredLength(expression, "origin $axis", parameters) }
                val origin = Vec3(x, y, z)
                val geometry = when (datum) {
                    is Datum.Plane -> DatumGeometry.Plane(frameOn(datum.plane, origin))
                    is Datum.Line -> DatumGeometry.Line(origin, AXES.getValue(datum.axis))
                }
                geometry to null
            } catch (failure: FeatureFailure) {
                null to failure.problem
            }
        }.toMap()

    /** Every sketch that is not suppressed, solved, or taken from the cache when nothing that decides it changed. */
    private fun sketchesOf(
        part: Part,
        parameters: Map<String, Quantity>,
        datums: Map<FeatureId, DatumGeometry>,
    ): Map<FeatureId, SketchComputed> = part.features.filterNot { it.suppressed }.mapNotNull { feature ->
        val sketch = (feature.definition as? FeatureDefinition.Sketch)?.sketch ?: return@mapNotNull null
        val read = namesIn(sketch).filter { it in parameters }.sorted().map { "$it=${parameters.getValue(it).key}" }
        val on = sketch.on?.let { datums[it] }
        val key = "sketch|$sketch|$read|$on"
        feature.id to sketchResults.getOrPut(key) {
            computations++
            try {
                val plane = sketch.on?.let {
                    (on as? DatumGeometry.Plane)?.frame ?: throw SketchSetupFailure(
                        Problem(
                            "the construction plane $it it is drawn on is not there",
                            remedy = "draw it on another plane, or restore that one",
                        ),
                    )
                } ?: planeOf(sketch, parameters)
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
     * The scope of [element], or of the part when that is null, applied: each of its elements first, each on its own
     * bodies alone, then its own features in their order, acting on the bodies made in this scope so far.
     */
    private fun Ledger.scope(element: ElementId?, run: Run) {
        run.part.elements.filter {
            it.parent == element
        }.sortedBy { it.id }.forEach { child -> include(child.id, elementResult(child.id, run)) }
        // Sketches make no bodies; they are solved before any feature applies.
        val (applied, cyclic) = evaluationOrder(
            run::faceMakerOf,
            run.part.features.filter {
                it.element == element && it.definition !is FeatureDefinition.Sketch && it.definition !is FeatureDefinition.Construction
            },
        )
        cyclic.forEach { id ->
            val problem =
                Problem("depends on itself through ${cyclic.joinToString(" and ")}", id, remedy = "remove one of the listed targets")
            outcomes[id] = FeatureOutcome.Failed(problem)
            problems += problem
        }
        applied.forEach { after(run.feature(it), run) }
        order += applied
    }

    /** What [element] makes on its own, from the cache when nothing it is composed of, nor any value its features read, changed. */
    private fun elementResult(element: ElementId, run: Run): Model {
        val inside = run.part.within(element)
        val features = run.part.features.filter { it.element in inside }
        val read = features.flatMap { referencedNames(it, run) }.filter {
            it in run.parameters
        }.distinct().sorted().map { "$it=${run.parameters.getValue(it).key}" }
        val swept = features.mapNotNull { run.sketchOf(it)?.let { sketch -> run.sketches[sketch]?.key } }
        val key = "element $element|${run.part.elements.filter { it.id in inside }}|$features|$read|$swept"
        run.consulted += key
        val result = elementResults.getOrPut(key) { Ledger().also { it.scope(element, run) }.made() }
        return result.copy(used = result.used + key)
    }

    /** [feature] applied, its result taken from the cache when nothing that decides it changed. */
    private fun Ledger.after(feature: Feature, run: Run) {
        val inputs = if (feature.readsBodies) bodies.keys.sorted() else emptyList()
        val read = referencedNames(feature, run).filter { it in run.parameters }.sorted().map { "$it=${run.parameters.getValue(it).key}" }
        val key = "${feature.definition}|$read|${inputs.joinToString { "$it=${identityOf(it)}" }}|" +
            "${run.sketchKeyOf(feature, bodies).orEmpty()}|${run.datumKeyOf(feature).orEmpty()}"
        run.checkWanted()
        run.consulted += key
        val computed = cache.getOrPut(key) {
            computations++
            Computation(feature, run, bodies.toMap()).result()
        }
        record(feature.id, computed, "${key.hashCode()}")
        used += key
    }

    /** Parameter names a feature's expressions or script read; a sketch a feature sweeps reads its own. */
    private fun referencedNames(feature: Feature, run: Run): Set<String> {
        val definition = feature.definition
        run.definitionsRead += definition
        return namesRead.getOrPut(definition) {
            when (definition) {
                is FeatureDefinition.Extrude -> definition.expressions.flatMap(::namesIn).toSet()
                is FeatureDefinition.Code -> scripts?.readNames(definition.source).orEmpty()
                is FeatureDefinition.Sketch -> namesIn(definition.sketch)
                is FeatureDefinition.PressPull -> namesIn(definition.distance)
                is FeatureDefinition.Construction -> definition.datum.origin.flatMap(::namesIn).toSet()
            }
        }
    }

    /** One feature computed against the parameter values and the bodies the features before it left. */
    private inner class Computation(private val feature: Feature, private val run: Run, private val bodies: Map<BodyId, Body>) {
        private val parameters = run.parameters

        fun result(): Computed = try {
            when (val definition = feature.definition) {
                is FeatureDefinition.Code -> runScript(definition)
                is FeatureDefinition.Extrude -> extrude(definition)
                is FeatureDefinition.Sketch -> error("a sketch is solved before features apply, never as one")
                is FeatureDefinition.PressPull -> pressPull(definition)
                is FeatureDefinition.Construction -> error("construction geometry is placed before features apply, never as one")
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
            val applied = when (val operation = definition.operation) {
                Operation.NewBody -> Computed(made, emptyList(), FeatureOutcome.Done(created = made.keys.toList()))
                else -> operate(operation, volumeOf(made.values, operation))
            }
            return applied.with(declared, script, handlesOf(feature.id, script, made))
        }

        /** The bodies a script declares joined into the one volume its [operation] acts with. */
        private fun volumeOf(bodies: Collection<Body>, operation: Operation): Body =
            bodies.reduceOrNull { joined, next -> kernel(Booleans.union(joined, next, tolerance)) } ?: throw FeatureFailure(
                Problem(
                    "the script declares no body, and its bodies are the volume it ${verbOf(operation)}s with",
                    remedy = "declare a volume with volume(\"name\", ...)",
                ),
            )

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
            if (definition.extent is Extent.ThroughAll && definition.operation.let { it is Operation.NewBody || it is Operation.Join }) {
                throw FeatureFailure(
                    Problem(
                        "an extrusion without end can cut or intersect, but not make or join a body: a body has an end",
                        remedy = "give it a distance, or make it cut or intersect",
                    ),
                )
            }
            val solid = sweep(definition)
            return when (val operation = definition.operation) {
                Operation.NewBody -> BodyId.of(feature.id).let { id ->
                    Computed(mapOf(id to solid), emptyList(), FeatureOutcome.Done(created = listOf(id)))
                }
                else -> operate(operation, solid)
            }
        }

        /**
         * The face [definition] names moved along its normal: the prism each matching face sweeps added to its body or taken
         * from it. A distance of nothing leaves the bodies as they are, as a drag starts.
         */
        private fun pressPull(definition: FeatureDefinition.PressPull): Computed {
            val distance = length(definition.distance, "distance")
            val name = FaceName(definition.face.value)
            val moving = bodies.mapValues { (_, body) ->
                body.faces.filter { it.name == name || name in it.origins }
            }.filterValues { it.isNotEmpty() }
            if (moving.isEmpty()) {
                throw FeatureFailure(
                    Problem(
                        "the face ${definition.face} it moves is not there",
                        remedy = "press or pull a face the part has, or restore the feature that made this one",
                    ),
                )
            }
            if (abs(distance) <= tolerance.linear) {
                return Computed(
                    moving.keys.associateWith(bodies::getValue),
                    emptyList(),
                    FeatureOutcome.Done(modified = moving.keys.toList()),
                )
            }
            val prisms = moving.mapValues { (_, faces) ->
                faces.map {
                    kernel(Prisms.of(it, distance, feature.id.value, tolerance))
                }.reduce { joined, next -> kernel(Booleans.union(joined, next, tolerance)) }
            }
            val results = moving.keys.associateWith { id ->
                val (body, prism) = bodies.getValue(id) to prisms.getValue(id)
                kernel(if (distance > 0.0) Booleans.union(body, prism, tolerance) else Booleans.subtract(body, prism, tolerance))
            }
            val changed = results.filterValues { !it.isEmpty }
            val removed = results.keys.filterNot { it in changed }
            return Computed(
                changed,
                removed,
                FeatureOutcome.Done(modified = changed.keys.toList(), removed = removed),
                prisms.values.reduce { joined, next -> kernel(Booleans.union(joined, next, tolerance)) },
            )
        }

        /** [operation] applied with [tool] as the feature's volume to the targets its scope picks. */
        private fun operate(operation: Operation, tool: Body): Computed = when (operation) {
            Operation.NewBody -> error("a new body acts on no targets")
            is Operation.Cut -> cut(tool, resolve(tool, operation.targets, joining = false))
            is Operation.Join -> join(tool, resolve(tool, operation.targets, joining = true).resolution)
            is Operation.Intersect -> intersect(tool, resolve(tool, operation.targets, joining = false))
        }

        /** The solid the extrusion sweeps: its instruction, built as a script's would be, or the regions of its sketch. */
        private fun sweep(definition: FeatureDefinition.Extrude): Body = when (val read = definition.instruction(feature.id.value)) {
            is Checked.Accepted -> build("", reaching(definition, read.value), null) { parameters[it] }
            is Checked.Rejected -> throw FeatureFailure(Problem(read.diagnostics.first().message))
            null -> sketched((definition.profile as ProfileDefinition.Sketched).sketch, definition)
        }

        /** [extrusion] as far as [definition]'s extent takes it: its own distance, up to a construction plane, or past every body there. */
        private fun reaching(definition: FeatureDefinition.Extrude, extrusion: Solid.Extrusion): Solid {
            val extent = definition.extent.takeUnless { it == Extent.Distance } ?: return extrusion
            val (x, y, z) = definition.origin.zip(AXIS_NAMES) { expression, axis -> length(expression, "origin $axis") }
            val frame = frameOn(definition.plane, Vec3(x, y, z))
            if (extent is Extent.UpTo) return extrusion.copy(distance = exactly(upTo(frame, extent.plane)))
            val (offset, distance) = unbounded(frame, (extent as Extent.ThroughAll).direction)
            val swept = extrusion.copy(distance = millimetres(distance))
            val moved = frame.z * offset.toDouble()
            return if (offset == 0L) swept else Solid.Moved(swept, Point(millimetres(moved.x), millimetres(moved.y), millimetres(moved.z)))
        }

        /**
         * Where an extrusion without end in [direction] from [frame] starts along the frame's normal, and its signed distance
         * from there, in whole millimetres: reaching past every body there by at least [PAST], so its ends meet none.
         */
        private fun unbounded(frame: Frame, direction: Direction): Pair<Long, Long> {
            val box = bodies.values.map { it.bounds }.reduceOrNull(Aabb::union)
            fun past(along: Vec3) = ceil(max(0.0, box?.reachAlong(frame.origin, along) ?: 0.0) + PAST).toLong()
            return when (direction) {
                Direction.ALONG -> 0L to past(frame.z)
                Direction.AGAINST -> 0L to -past(-frame.z)
                Direction.BOTH -> -past(-frame.z) to past(-frame.z) + past(frame.z)
            }
        }

        /** The signed distance along [frame]'s normal from its origin to the construction plane [plane], parallel to it. */
        private fun upTo(frame: Frame, plane: FeatureId): Double {
            val target = (run.datums[plane] as? DatumGeometry.Plane)?.frame ?: throw FeatureFailure(
                Problem("the construction plane $plane it runs up to is not there", remedy = "choose another plane, or restore that one"),
            )
            val distance = (target.origin - frame.origin) dot frame.z
            val problem = when {
                (target.z cross frame.z).length > tolerance.angular -> Problem(
                    "the construction plane $plane is not parallel to its profile; running up to a slanted plane is not built yet",
                    remedy = "choose a plane parallel to the profile",
                )
                abs(distance) <= tolerance.linear -> Problem(
                    "the construction plane $plane passes through its profile, so it would run no distance",
                    remedy = "choose a plane apart from the profile",
                )
                else -> return distance
            }
            throw FeatureFailure(problem)
        }

        /** The regions sketch [sketch] bounds, swept along its plane's normal as far as [definition]'s extent takes them. */
        private fun sketched(sketch: FeatureId, definition: FeatureDefinition.Extrude): Body {
            val (regions, frame) = regionsOf(sketch)
            val (offset, distance) = when (val extent = definition.extent) {
                Extent.Distance -> 0L to length(definition.distance, "distance")
                is Extent.ThroughAll -> unbounded(frame, extent.direction).let { (from, along) -> from to along.toDouble() }
                is Extent.UpTo -> 0L to upTo(frame, extent.plane)
            }
            return swept(regions, frame.copy(origin = frame.origin + frame.z * offset.toDouble()), distance)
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

        private fun length(expression: String, what: String): Double = measuredLength(expression, what, parameters)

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

    /** The length [expression] gives with [parameters]; a problem, as [FeatureFailure], where it gives none. */
    private fun measuredLength(expression: String, what: String, parameters: Map<String, Quantity>): Double {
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

    private class FeatureFailure(val problem: Problem, cause: Throwable? = null) : RuntimeException(problem.message, cause)

    private companion object {
        val AXIS_NAMES = listOf("x", "y", "z")

        const val MIN_OVERLAP = 1e-9

        // How far, in millimetres, an extrusion without end reaches past the farthest body, so its ends meet none.
        const val PAST = 1.0

        val AXES = mapOf(Axis.X to Vec3.X, Axis.Y to Vec3.Y, Axis.Z to Vec3.Z)

        /** A length in millimetres as an expression, written exactly as the double it is. */
        fun exactly(millimetres: Double): Expression {
            val written = Expression.Literal(checkNotNull(Decimal.of(abs(millimetres).toString())), MeasureUnit.MILLIMETRE)
            return if (millimetres < 0.0) Expression.Negation(written) else written
        }

        /** A whole number of millimetres as an expression. */
        fun millimetres(value: Number): Expression {
            val whole = value.toLong()
            val written = Expression.Literal(Decimal.of(abs(whole)), MeasureUnit.MILLIMETRE)
            return if (whole < 0) Expression.Negation(written) else written
        }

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
    val handles: List<ScriptHandle>? = null,
) {
    /** The same result with the parameters a script declared, the script itself and its parameters' handles. */
    fun with(declared: Map<String, Quantity>, script: Script, handles: List<ScriptHandle>) =
        Computed(bodies, removed, outcome, tool, declared, script, handles)
}

/** What [operation] does with its volume, as a verb. */
private fun verbOf(operation: Operation): String = when (operation) {
    Operation.NewBody -> "make"
    is Operation.Cut -> "cut"
    is Operation.Join -> "join"
    is Operation.Intersect -> "intersect"
}

/**
 * What the features of one scope made, with each body's cache identity and the cache keys read, the order the features
 * applied in, and what each element made on its own: a [Ledger]'s record, as values, kept for an element in the cache.
 */
private data class Model(
    val bodies: Map<BodyId, Body>,
    val identities: Map<BodyId, String>,
    val outcomes: Map<FeatureId, FeatureOutcome>,
    val tools: Map<FeatureId, Body>,
    val declared: Map<FeatureId, Map<String, Quantity>>,
    val scripts: Map<FeatureId, Script>,
    val handles: Map<FeatureId, List<ScriptHandle>>,
    val problems: List<Problem>,
    val used: Set<String>,
    val order: List<FeatureId>,
    val elementBodies: Map<ElementId, Map<BodyId, Body>>,
    val featureBodies: Map<FeatureId, Map<BodyId, Body>>,
)

/**
 * What the features applied so far in one scope of one evaluation have made, recorded in place, so applying a feature
 * costs what it changes rather than all that came before it, as copying immutable maps would (a benchmark of 1,000
 * blocks spent most of its re-evaluation copying). It lives for one evaluation; [made] hands its record on as values.
 */
private class Ledger {
    val bodies = LinkedHashMap<BodyId, Body>()
    private val identities = HashMap<BodyId, String>()
    val outcomes = LinkedHashMap<FeatureId, FeatureOutcome>()
    private val tools = LinkedHashMap<FeatureId, Body>()
    private val declared = LinkedHashMap<FeatureId, Map<String, Quantity>>()
    private val scripts = LinkedHashMap<FeatureId, Script>()
    private val handles = LinkedHashMap<FeatureId, List<ScriptHandle>>()
    val problems = ArrayList<Problem>()
    val used = HashSet<String>()
    val order = ArrayList<FeatureId>()
    private val elementBodies = LinkedHashMap<ElementId, Map<BodyId, Body>>()
    private val featureBodies = LinkedHashMap<FeatureId, Map<BodyId, Body>>()

    /** The cache identity of body [id], which a feature reading it keys its own result with. */
    fun identityOf(id: BodyId): String? = identities[id]

    /** What feature [feature] did, its bodies identified by the cache key [key] they came from. */
    fun record(feature: FeatureId, computed: Computed, key: String) {
        computed.removed.forEach {
            bodies.remove(it)
            identities.remove(it)
        }
        bodies.putAll(computed.bodies)
        computed.bodies.keys.forEach { identities[it] = "$key:$it" }
        outcomes[feature] = computed.outcome
        computed.tool?.let { tools[feature] = it }
        computed.declared?.let { declared[feature] = it }
        computed.script?.let { scripts[feature] = it }
        computed.handles?.let { handles[feature] = it }
        featureBodies[feature] = computed.bodies
        (computed.outcome as? FeatureOutcome.Failed)?.problem?.let { problems += it }
    }

    /** What [element] made on its own, added to this scope. */
    fun include(element: ElementId, made: Model) {
        bodies.putAll(made.bodies)
        identities.putAll(made.identities)
        outcomes.putAll(made.outcomes)
        tools.putAll(made.tools)
        declared.putAll(made.declared)
        scripts.putAll(made.scripts)
        handles.putAll(made.handles)
        problems += made.problems
        used += made.used
        order += made.order
        elementBodies.putAll(made.elementBodies)
        elementBodies[element] = made.bodies
        featureBodies.putAll(made.featureBodies)
    }

    fun made() = Model(
        bodies.toMap(),
        identities.toMap(),
        outcomes.toMap(),
        tools.toMap(),
        declared.toMap(),
        scripts.toMap(),
        handles.toMap(),
        problems.toList(),
        used.toSet(),
        order.toList(),
        elementBodies.toMap(),
        featureBodies.toMap(),
    )
}

/** The values a part's expressions read, with those of its document's own, and the problems found evaluating them. */
private class Scope(val inScope: Map<String, Quantity>, val ofDocument: Map<String, Quantity>, val problems: List<Problem>)

/**
 * The values [part]'s expressions read: [shared], the document's parameters, evaluated among themselves, then the
 * part's own, which may read the document's. A part's own parameter of the same name as one of the document's gives
 * the value inside the part, and is a problem; one that has no value leaves its name without one there, never with the
 * document's.
 */
private fun scopeOf(part: Part, shared: List<Parameter>): Scope {
    val (ofDocument, documentProblems) = parameterValues(shared, ParameterScope.DOCUMENT)
    val own = part.parameters.mapTo(HashSet()) { it.name }
    val (inScope, partProblems) = parameterValues(part.parameters, ParameterScope.PART, ofDocument - own)
    val clashes = shared.filter { it.name in own }.map {
        Problem(
            "${it.name} is also a parameter of the document; this part uses its own value",
            parameter = it.name,
            remedy = "rename one of them",
            parameterScope = ParameterScope.PART,
        )
    }
    return Scope(inScope, ofDocument, documentProblems + clashes + partProblems)
}

/** Parameter values in dependency order; each one that cannot be evaluated is a problem, not a stop. */
private tailrec fun parameterValues(
    pending: List<Parameter>,
    scope: ParameterScope,
    values: Map<String, Quantity> = emptyMap(),
    problems: List<Problem> = emptyList(),
): Pair<Map<String, Quantity>, List<Problem>> {
    val waiting = pending.map { it.name }.toSet()
    val blocked = waiting - values.keys
    val ready = pending.firstOrNull { parameter -> namesIn(parameter.expression).none { it in blocked } }
    val cycle = "depends on itself through ${waiting.joinToString()}"
    return when {
        pending.isEmpty() -> values to problems
        ready == null -> values to problems + pending.map { Problem(cycle, parameter = it.name, parameterScope = scope) }
        else -> when (val value = evaluateExpression(ready.expression, values)) {
            is Checked.Accepted -> parameterValues(pending - ready, scope, values + (ready.name to value.value), problems)
            is Checked.Rejected -> parameterValues(
                pending - ready,
                scope,
                values,
                problems + value.diagnostics.first().let {
                    Problem(it.message, parameter = ready.name, source = it.span, parameterScope = scope)
                },
            )
        }
    }
}

private fun namesIn(expression: String): Set<String> = parseMaths(expression).valueOrNull()?.readNames().orEmpty()

/**
 * Where each parameter of a role that [script] declares acts on the model: on the box of the bodies whose instructions
 * read it, or of all it [made] where none does. A parameter on no body has no handle.
 */
private fun handlesOf(feature: FeatureId, script: Script, made: Map<BodyId, Body>): List<ScriptHandle> =
    script.declarations.parameters.mapNotNull { parameter ->
        val role = parameter.role ?: return@mapNotNull null
        val reading = script.declarations.bodies.filter { parameter.name in it.solid.readNames() }
            .mapNotNull { made[BodyId.of(feature, it.name)] }
        val box = reading.ifEmpty { made.values.toList() }.map { it.bounds }.reduceOrNull(Aabb::union) ?: return@mapNotNull null
        val middle = Vec3((box.min.x + box.max.x) / 2, (box.min.y + box.max.y) / 2, (box.min.z + box.max.z) / 2)
        val (point, direction) = when (role) {
            ParameterRole.X -> middle to Vec3.X
            ParameterRole.Y -> middle to Vec3.Y
            ParameterRole.Z -> middle to Vec3.Z
            ParameterRole.WIDTH -> Vec3(box.max.x, middle.y, middle.z) to Vec3.X
            ParameterRole.HEIGHT -> Vec3(middle.x, middle.y, box.max.z) to Vec3.Z
        }
        val literal = (parameter.value as? Expression.Negation)?.operand ?: parameter.value
        ScriptHandle(parameter.name, role, (literal as? Expression.Literal)?.control, point, direction)
    }
