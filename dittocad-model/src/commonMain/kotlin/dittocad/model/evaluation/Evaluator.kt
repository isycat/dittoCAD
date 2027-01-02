@file:OptIn(ExperimentalAtomicApi::class)

package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.Decimal
import dittocad.code.Evaluated
import dittocad.code.ExactQuantity
import dittocad.code.Expression
import dittocad.code.FaceNormal
import dittocad.code.FaceValue
import dittocad.code.Frontend
import dittocad.code.ParameterRole
import dittocad.code.Point
import dittocad.code.Script
import dittocad.code.Solid
import dittocad.code.Span
import dittocad.code.evaluate
import dittocad.code.exactly
import dittocad.code.parseMaths
import dittocad.code.pathsRead
import dittocad.code.readNames
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.ImportedSolid
import dittocad.exchange.step.StepException
import dittocad.exchange.step.motionOf
import dittocad.kernel.Tasks
import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.filletedEdges
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.area
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.OutwardShells
import dittocad.kernel.construct.Prisms
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.construct.pieces
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.remembered
import dittocad.kernel.sharingTraces
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgeChains
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesAnsweringAny
import dittocad.kernel.topology.keptOrCarried
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import dittocad.model.document.Axis
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeChain
import dittocad.model.document.EdgeReference
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ImageFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Link
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Parameter
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PathReference
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchDirection
import dittocad.model.document.SketchFeature
import dittocad.model.document.SnapLink
import dittocad.model.document.SweepFeature
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.document.expressions
import dittocad.model.document.instruction
import dittocad.model.document.measured
import dittocad.model.document.parametersAbove
import dittocad.model.document.radiusOf
import dittocad.model.document.sketchPoint
import dittocad.model.document.sketchWay
import dittocad.model.document.sketchesRead
import dittocad.model.document.standsIn
import dittocad.model.document.withLinksMade
import dittocad.numbers.Message
import dittocad.numbers.Notation
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign
import dittocad.code.units.Unit as MeasureUnit

/**
 * Evaluates parts, each on its own with its document's parameters in scope. Results are cached by everything that
 * decides them, so evaluating an edited part recomputes only the features whose inputs changed: a feature's own
 * definition and parameter values, and the bodies it reads. An element's result is cached whole, by what it is composed
 * of and the parameter values its features read, so an edit elsewhere does not even walk it. Within a feature, every
 * instruction's solid is cached too, so an edited script rebuilds only the bodies it changed. Each part has a cache of
 * its own, so evaluating one leaves another's as it was; a part gone from its document takes its cache with it. Code
 * features run through [scripts], the front end of the language their source is written in; an evaluator without one
 * reports each code feature as a problem. The files a part imports are read through [tasks]: side by side where the
 * platform has threads. So are the chains of a part's steps that read nothing of each other made, the first time the
 * part is evaluated ([Ahead]): what each makes apart is kept as any result is, and the evaluation, in the part's order
 * as ever, takes it where what it saw of the volumes holds among them all. The steps it makes on its own thread share
 * the traces of their Booleans' surfaces among [traces]' pieces ([sharingTraces]), each made as one trace after another
 * makes it.
 */
class Evaluator(
    private val tolerance: Tolerance = Tolerance.DEFAULT,
    private val scripts: Frontend? = null,
    private val tasks: Tasks = Tasks.ONE_BY_ONE,
    private val traces: Tasks = Tasks.ONE_BY_ONE,
    private val previews: PreviewRefits? = null,
) {
    /** Release the current drag's refits, including when a drag is cancelled. */
    fun endPreview() {
        previews?.endGesture()
    }

    private val parts = LinkedHashMap<PartId, PartEvaluator>()
    private var computedByGoneParts = 0
    private var aheadByGoneParts = 0
    private var builtByGoneParts = 0
    private var readByGoneParts = 0

    /** Cached feature and element results. Previews leave the recent full evaluations available for undo. */
    val cachedResults: Int get() = parts.values.sumOf { it.cachedResults }

    /** Features computed rather than taken from the cache, over this evaluator's lifetime. */
    val computations: Int get() = computedByGoneParts + parts.values.sumOf { it.did.computations }

    /**
     * How many times a part was run, over this evaluator's lifetime: once per evaluation, and once more each time the
     * links made by snapping put what it holds otherwise than it is written, all they place anew at a time.
     */
    val partRuns: Int get() = runs.load()

    // Counted from every thread parts are evaluated on side by side ([evaluateAllAsMade]).
    private val runs = AtomicInt(0)

    /** Of [computations], those made of chains apart, ahead of the evaluations that took them: all of them on a part first opened. */
    val computedAhead: Int get() = aheadByGoneParts + parts.values.sumOf { it.did.ahead }

    /** How many meetings of curved pieces the sketches of the parts it holds found rather than kept, over its life: work, counted. */
    val meetingsFound: Long get() = parts.values.sumOf { it.fronts.meetingsFound }

    /** How many parts of sketches' drawings, apart from the rest, were cut or looked round rather than kept: work, counted. */
    val sketchPartsFound: Long get() = parts.values.sumOf { it.fronts.partsFound }

    /** How many parts of the sketches were solved rather than kept, over this evaluator's life. */
    val sketchPartsSolved: Long get() = parts.values.sumOf { it.fronts.partsSolved }

    /** How many regions the extrusions have swept anew rather than kept, over this evaluator's life. */
    val regionsExtruded: Long get() = parts.values.sumOf { it.sweeps.made }

    /** How many parts of sketches' drawings, apart from the rest, had what they are cut from written out again: work, counted. */
    val sketchPartsKeyed: Long get() = parts.values.sumOf { it.fronts.partsKeyed }

    /** How many times a sketch's regions were found on the plane it lies in, over the evaluator's life: once while neither changes. */
    val sketchesDrawn: Int get() = parts.values.sumOf { it.did.sketchesDrawn }

    /** How many times a kept result was held against the volumes there, over the evaluator's life: not where they are as it last met them. */
    val resultsChecked: Int get() = parts.values.sumOf { it.did.resultsChecked }

    /** How many cache keys were written out from what decides a result, over the evaluator's life: none for what an edit leaves as it was. */
    val keysBuilt: Int get() = parts.values.sumOf { it.fronts.keysBuilt }

    /** How many times the order of a scope was worked out, over the evaluator's life: not again while nothing that decides it changes. */
    val ordersWorked: Int get() = parts.values.sumOf { it.did.ordersWorked }

    /** How many target decisions kept results were told of the volumes there, over the evaluator's life: the few each met. */
    val targetsTold: Int get() = parts.values.sumOf { it.did.targetsTold }

    /**
     * How many steps of the parts' own scopes evaluations went through, over the evaluator's life: of an edit, those from
     * the step edited on, none before it ([Carried]).
     */
    val stepsTaken: Int get() = parts.values.sumOf { it.did.stepsTaken }

    internal val elementWrites: Long get() = parts.values.sumOf { it.elementWrites }
    internal val volumesColoured: Long get() = parts.values.sumOf { it.colours.coloured }

    /** How many states told what changed between two others walked through, over the evaluator's life ([Steps.between]). */
    val statesWalked: Int get() = parts.values.sumOf { it.statesWalked }

    /** Instructions built into solids rather than taken from the cache, over this evaluator's lifetime. */
    val instructionsBuilt: Int get() = builtByGoneParts + parts.values.sumOf { it.instructionsBuilt }

    /** STEP files read into solids rather than taken from the cache, over this evaluator's lifetime. */
    val filesRead: Int get() = readByGoneParts + parts.values.sumOf { it.filesRead }

    /** Evaluates [part] with [shared], its document's parameters, in scope. */
    fun evaluate(part: Part, shared: List<Parameter> = emptyList()): Evaluation = checkNotNull(evaluate(part, shared) { false })

    /**
     * Evaluates [part] with [shared], its document's parameters, in scope, unless [superseded], asked before each feature
     * applies, says the result is no longer wanted: then it stops there and answers null. What it computed before
     * stopping stays cached for the request that took its place, and nothing else beyond what the part's last finished
     * evaluation used.
     *
     * [passing] says the result is shown only until the next one comes, as each step of a drag is. A cut the drag changes
     * is then applied after the later cuts that lie clear of it, which find the volumes as the step before left them and
     * are computed no more: a step of the drag computes the cut dragged, not every cut after it. The volumes are the
     * same, their faces named the same and listed in another order; [Evaluation.inOrder] says where that was done, and
     * an evaluation that is not passing puts every step in its place again.
     */
    fun evaluate(
        part: Part,
        shared: List<Parameter> = emptyList(),
        links: Map<FeatureId, Set<FeatureId>> = emptyMap(),
        passing: Boolean = false,
        solving: Solving = Solving.NONE,
        superseded: () -> Boolean,
    ): Evaluation? = Request(passing, superseded).evaluate(part, shared, links, solving)

    // A link solved against a preview can place another element and restart the evaluation of this part.
    private inner class Request(private val passing: Boolean, private val superseded: () -> Boolean) {
        private val preview = if (passing && previews != null) PreviewRun(previews) else null

        fun evaluate(part: Part, shared: List<Parameter>, links: Map<FeatureId, Set<FeatureId>>, solving: Solving): Evaluation? {
            val evaluator = evaluatorOf(part.id)
            return traces.sharingTraces {
                val reading = solving.reading(part, evaluator::referencedNames)
                val refits = preview?.takeUnless { solving.needsConstruction(part) }
                evaluator.evaluate(part, shared, links, passing, superseded, solving = reading, preview = refits)
            }
        }
    }

    /** The solids of the STEP files parts hold, as this reads them: [Files]. */
    internal val files = Files()

    /** The solids of the STEP files parts hold, as this reads them once for every evaluation of each part. */
    internal inner class Files {
        /** The solids the STEP file [step] that [part] holds reads as, read once for every evaluation of it. */
        fun of(part: Part, step: PackedText, leave: Boolean = false): List<ImportedSolid> =
            evaluatorOf(part.id).stepFiles.solidsOf(step, leave)

        /** The solids of the STEP file [step] that [part] holds, where they are read already ([readAhead]); null where not. Reads nothing. */
        fun kept(part: Part, step: PackedText): List<ImportedSolid>? = parts[part.id]?.stepFiles?.kept?.get(step)
    }

    /** The keys each part's results are kept by: what a test of their size reads. */
    internal val keptBy: Map<PartId, Set<String>> get() = parts.mapValues { it.value.cache.keys }

    /** Every cache key held across a part's feature, element, sketch and solve caches: what a test of their size reads. */
    internal val allKeptKeys: Map<PartId, Set<String>> get() = parts.mapValues { it.value.allKeptKeys }

    private fun evaluatorOf(part: PartId): PartEvaluator = parts.getOrPut(part) { PartEvaluator(tolerance, scripts, tasks) }

    /**
     * Gives [to] the solids of every file [document]'s parts hold that this has read and [to] has not: a document read
     * from a file, its solids read once as it was read, is evaluated by [to] with none of them read again.
     */
    fun lendFiles(to: Evaluator, document: Document) = document.parts.forEach { part ->
        parts[part.id]?.stepFiles?.lend(to.evaluatorOf(part.id).stepFiles, part)
    }

    /**
     * An evaluator that starts from what this one keeps, reading it and never writing it, and keeps what it makes of
     * its own: tries of one part each evaluated by an evaluator of its own, side by side, each starting where this one
     * stands, as a search for the size a fillet holds at tries several sizes at once. This must evaluate nothing while
     * one it lends to does.
     */
    fun lending(scripts: Frontend? = this.scripts): Evaluator = Evaluator(tolerance, scripts, tasks, traces).also { lent ->
        parts.forEach { (id, part) ->
            lent.parts[id] = PartEvaluator(tolerance, scripts, tasks, lender = part).also { made ->
                // A file's solids, read once by this one, are the lent one's too.
                part.stepFiles.kept.forEach { (step, solids) -> made.stepFiles.keep(step, solids, counted = false) }
            }
        }
    }

    /**
     * Reads every STEP file [document]'s parts import that their caches do not hold yet, all side by side through
     * [tasks], each file once however many parts hold it: one file's solids share nothing with another's. A document of
     * many imported parts, as a file opened as an assembly, is then read on every processor at once rather than part by
     * part as each is evaluated, which finds its files read.
     */
    fun readAhead(document: Document) {
        // A part found with every file it holds read is not looked at again while it is the same part: an edit of one
        // part looked at the files of every other, as each step of a drag is evaluated (the RC buggy's 642, 2026-11-20).
        val unread = document.parts.mapNotNull { at ->
            val part = if (at.link == null) at else document.part(document.sourceOf(at.id))
            part.takeIf { !stillAllRead(it) }
        }.distinctBy { it.id.value }
        partsLookedOver += unread.size
        if (unread.isEmpty()) return
        val wanted = unread.flatMap { part ->
            val evaluator = evaluatorOf(part.id)
            evaluator.stepFiles.unreadOf(part).map { step -> step to evaluator.stepFiles }
        }.groupBy({ it.first }, { it.second })
        wanted.values.firstOrNull()?.first()?.let { reader ->
            val found = tasks.all(wanted.keys.map { step -> { reader.readable(step) } })
            wanted.entries.zip(found).forEach { (holders, solids) ->
                holders.value.forEachIndexed { index, files -> files.keep(holders.key, solids, counted = index == 0) }
            }
        }
        if (allRead.size > document.parts.size * 2) allRead.clear()
        // A file that could not be read is looked for again, as it was.
        unread.filter { evaluatorOf(it.id).stepFiles.unreadOf(it).isEmpty() }.forEach { allRead[it.id.value] = it }
    }

    // Each part, by its id's text, as it was when every file it holds was found read.
    private val allRead = LinkedHashMap<String, Part>()

    /**
     * Whether every file [part] holds is read, as it was when last found so: where it is that part, or that part with one
     * feature edited that holds no file not read. So an edit of one feature among many looks at that feature alone.
     */
    private fun stillAllRead(part: Part): Boolean {
        val was = allRead[part.id.value] ?: return false
        if (was === part) return true
        val change = soleChange(was, part)
        if (change == Change.More) return false
        val changed = change.feature?.let(part::featureOrNull)
        if (changed != null && !evaluatorOf(part.id).stepFiles.keeps(changed)) return false
        allRead[part.id.value] = part
        return true
    }

    /** How many parts reading ahead has looked over for files to read. */
    internal var partsLookedOver = 0L
        private set

    /** Evaluates [document]'s part [part] with the document's parameters in scope; [passing] as [evaluate] takes it for a part alone. */
    fun evaluate(document: Document, part: PartId, passing: Boolean = false, writes: Notation = Notation.DEFAULT): Evaluation =
        checkNotNull(evaluate(document, part, passing, writes) { false })

    /**
     * Evaluates [document]'s part [part] as [evaluate] does a part alone, first dropping the caches of parts it no longer has.
     * A linked instance is its source evaluated, from the source's cache: however many instances, the source is made once;
     * a mirror image is that reflected.
     */
    fun evaluate(
        document: Document,
        part: PartId,
        passing: Boolean = false,
        writes: Notation = Notation.DEFAULT,
        superseded: () -> Boolean,
    ): Evaluation? = evaluateAsMade(document, part, passing, superseded, writes)?.let {
        if (document.isMirrorImage(part)) it.movedBy(MIRROR_IMAGE) else it
    }

    /**
     * Evaluates [document]'s part [part] as [evaluate] does, but as its source's features make it, before any reflection
     * that makes it a mirror image: what a mirror image is reflected from. The links made by snapping within the part
     * are solved as the evaluation reaches what they hold where the model can ([Evaluation.solved]), each number written
     * by [writes], as the window writes the numbers a drag sets; those holding it to another part as [across] reads them
     * ([linksAcross]).
     */
    fun evaluateAsMade(
        document: Document,
        part: PartId,
        passing: Boolean = false,
        superseded: () -> Boolean = { false },
        writes: Notation = Notation.DEFAULT,
        across: Map<SnapLink, SnapLink> = emptyMap(),
    ): Evaluation? {
        if (document.parts !== partsLetGo) letGoOfGoneParts(document)
        val made = document.sourceOf(part)
        // Links to other parts read their places as [across] fixes them in this part, and are held as they are written.
        // What construction measures from a link's place is its own, and read with the link.
        val read = across + document.snapLinks.filter { it.handle.part == made }
            .associateWith { document.measured(across[it] ?: it) }.filter { (written, measured) -> written != measured }
        val reading = if (read.isEmpty()) document else document.copy(snapLinks = document.snapLinks.map { read[it] ?: it })
        val solving = Solving.of(reading, made, writes)
        val request = Request(passing, superseded)
        return placedSolved(document.part(made), solving) { part, placing ->
            runs.incrementAndFetch()
            request.evaluate(part, document.parametersAbove(made), reading.linkReads(made), placing)
        }?.heldAsWritten(read.entries.associate { (written, fixed) -> fixed to written })
    }

    /**
     * [parts] of [document], each evaluated as [evaluateAsMade] evaluates it alone, with nothing read across parts: side
     * by side through [tasks], as each part's evaluations and caches are its own. A document opened as an assembly made
     * its hundreds of parts one after another on one processor, most of it reading each file's fillets and chamfers
     * (the RC buggy's 1.1 s of 2.3 s, 2026-12-03). A part with a code feature is evaluated after the others, one by one
     * on the asking thread, as the language runs one script at a time.
     */
    fun evaluateAllAsMade(document: Document, parts: List<PartId>, writes: Notation = Notation.DEFAULT): Map<PartId, Evaluation?> {
        if (document.parts !== partsLetGo) letGoOfGoneParts(document)
        // Each part's own evaluator made here, before any runs beside another: from then on the map of them is only read.
        parts.forEach { evaluatorOf(document.sourceOf(it)) }
        val (scripted, plain) = parts.partition { part ->
            document.part(document.sourceOf(part)).features.any { it.definition is CodeFeature }
        }
        val together = tasks.all(plain.map { part -> { part to evaluateAsMade(document, part, writes = writes).also { forgetLately() } } })
        return (together + scripted.map { it to evaluateAsMade(document, it, writes = writes) }).toMap()
    }

    // The parts list whose gone parts were last let go of: once a document, never once for each part evaluated in it.
    private var partsLetGo: List<Part>? = null

    /** Lets go of the evaluations of parts [document] no longer has, keeping the work they did counted. */
    private fun letGoOfGoneParts(document: Document) {
        val before = partsLetGo
        partsLetGo = document.parts
        // The same parts, some edited: none gone, and no map of them made to say so.
        if (before != null && before.size == document.parts.size && before.indices.all { before[it].id == document.parts[it].id }) return
        parts.keys.filterNot { it in document.partsById }.forEach { gone ->
            parts.remove(gone)?.let {
                computedByGoneParts += it.did.computations
                aheadByGoneParts += it.did.ahead
                builtByGoneParts += it.instructionsBuilt
                readByGoneParts += it.filesRead
            }
        }
    }
}

/**
 * One part's evaluations and their caches; of a chain made ahead, with the evaluator whose results it reads and never
 * writes, its [lender].
 */
private class PartEvaluator(val tolerance: Tolerance, private val scripts: Frontend?, val tasks: Tasks, val lender: PartEvaluator? = null) {
    /**
     * What each feature made, by all that decides it but the bodies it was given: of those, each result keeps what its
     * computation saw, and stands while that holds.
     */
    val cache = LinkedHashMap<String, MutableList<Remembered<Computed>>>()
    private val elementResults = LinkedHashMap<String, Pair<List<Any?>, Model>>()
    private val sketchResults = LinkedHashMap<String, SketchComputed>()

    // Sketches solved anew where the edges their curves use lie, by their key and those places.
    private val usedSolves = LinkedHashMap<String, SketchSolve?>()
    val instructions = InstructionCache(tolerance)

    /**
     * What each step's result decided by in the last evaluation that was not passing, but the volumes it met: what a
     * drag began from, so a step is one the drag changed where what decides it is another.
     */
    private var settled = emptyMap<FeatureId, String>()

    private val upkeep = Upkeep()

    /** What the part's own scope had made just before the step edited last, carried into the next evaluation ([Carried]). */
    private var carried: Carried? = null

    /** The part as the evaluation before this one found it: what tells the step an edit changed. */
    private var lastPart: Part? = null

    // The part evaluated before the one being evaluated, and the links its features read through as its order was asked.
    private var partBefore: Part? = null
    private var linksOrdered: Map<FeatureId, Set<FeatureId>>? = null

    /** The part of the last evaluation that came to an end, not superseded: what it handed out is carried on from it. */
    private var handedPart: Part? = null
    private var paintedPart: Part? = null

    /**
     * The parameter names each feature's definition reads: a script as its front end found them, an extrusion's
     * expressions as maths reads them. A definition is read when it is first evaluated or edited, not again on every
     * evaluation, so an edit elsewhere costs a feature nothing, and a code feature no more than an extrusion. Kept for
     * the definitions the last two evaluations read.
     */
    val fronts = Fronts()

    val stepFiles = StepFiles(tolerance, tasks)

    val filesRead: Int get() = stepFiles.read + filesReadAhead

    /** Files the evaluators of chains made ahead read for themselves, rather than took from this one. */
    var filesReadAhead = 0

    val cachedResults: Int get() = cache.values.sumOf { it.size } + elementResults.size

    val allKeptKeys: Set<String>
        get() = buildSet {
            addAll(cache.keys)
            cache.values.forEach { results -> results.forEach { add(it.key) } }
            addAll(elementResults.keys)
            addAll(sketchResults.keys)
            addAll(usedSolves.keys)
        }

    /** What this one did rather than kept, counted over its life. */
    val did = Did()
    val colours = ColoursKept()
    var elementWrites = 0L
        private set
    private val orders = Orders(did)
    private val steps = Steps()

    val statesWalked: Int get() = steps.walked
    private val skips = Skips(tolerance, steps) { ++states }
    private var states = 0
    private val stateOwner = Any()

    val instructionsBuilt: Int get() = instructions.builds + did.builtAhead

    val since = Since()

    fun evaluate(
        given: Part,
        shared: List<Parameter>,
        links: Map<FeatureId, Set<FeatureId>>,
        passing: Boolean,
        superseded: () -> Boolean,
        around: (FeatureId) -> Aabb? = { null },
        solving: Solving = Solving.NONE,
        preview: PreviewRun? = null,
    ): Evaluation? {
        // A linked copy is made as its source is, acting on its own volumes (report 451).
        val part = given.withLinksMade()
        val change = lastPart?.let { soleChange(it, part) } ?: Change.More
        partBefore = lastPart
        lastPart = part
        val ready = preparing.of(part, PreparedFor(shared, solving.links.keys), change)
        val scope = ready.scope
        val parameters = scope.inScope
        val placements = ready.placements
        val datums = ready.construction.datums
        val sketches = ready.sketches
        val consulted = sketches.values.mapTo(LinkedHashSet()) { it.key }
        val run = { holds: Boolean ->
            val asked = Asked(superseded, passing, holds, consulted)
            Run(part, parameters, datums, sketches, placements, asked, solving, preview?.attempt()).also {
                it.links = links
                it.around = around
                it.usedSolves = usedSolves
            }
        }
        when (change) {
            Change.More -> stepFiles.readFor(part)
            else -> change.feature?.let(part::featureOrNull)?.let { stepFiles.readFor(part, it) }
        }
        if (!passing && tasks.sideBySide && !since.oneChanged(part, parameters.mapValues { it.value.key })) {
            val chains = run(false).let { run -> Ahead.chainsOf(part, run::faceMakersOf, run.reachingOut, since.met::get, since.chains) }
            since.chains = chains.orEmpty().associateBy { it.steps.first().id }
            val made = since.edited(part, parameters.mapValues { it.value.key }, chains.orEmpty(), ::referencedNames)
                ?.let { ahead(part, it, shared, links, superseded) } == true
            // What chains made ahead is found in order as each step's turn comes: taken up from the last whole run, made again.
            if (made) skips.forget()
        }
        // The kernel's deep loops ask the request too, so a superseded feature stops within one step of its work.
        return try {
            whileStillWanted({ !superseded() }) {
                // Cuts are held back once: where that does not come to what the order makes, every step goes in its place.
                try {
                    evaluated(run(passing), scope, ready, change)
                } catch (expected: OutOfPlace) {
                    evaluated(run(false), scope, ready, change)
                }
            }
        } catch (expected: DroppedException) {
            upkeep.keepAlso(consulted)
            instructions.stopRun(preview?.provisional == true)
            null
        }
    }

    private fun evaluated(run: Run, scope: Scope, ready: Prepared, change: Change): Evaluation {
        val part = run.part
        val begun = ready.begun
        val ledger = applied(run, begun, change)
        // A sketch on a face is shown where its face ended up; one whose face is gone says so.
        val regionProblems = mutableListOf<Problem>()
        val placed = run.sketches.mapNotNull { (id, sketch) ->
            run.uses.solveOf(id, ledger.bodies.laidOutView())?.let { solve ->
                run.frameOf(id, ledger.bodies.laidOutView())?.let {
                    val shown = sketch.placing.shown(solve, it, keep = !run.provisional) { did.sketchesDrawn++ }
                    shown.regionFailures.mapTo(regionProblems) { failure ->
                        problemOf(failure).copy(feature = id, at = failure.at.map(shown.frame::toWorld))
                    }
                    id to shown
                }
            }
        }.toMap()
        val faceless = faceless(run, placed.keys)
        ledger.outcomes.putAll(faceless.mapValues { FeatureOutcome.Failed(it.value) })
        ledger.problems += faceless.values
        val edgeless = edgeless(run, placed, ledger.bodies.laidOutView())
        // What is said of sketches after the steps is written into what the steps left: a later evaluation takes none of it.
        if (faceless.isNotEmpty() || edgeless.isNotEmpty()) skips.forget()
        ledger.outcomes.putAll(edgeless.mapValues { FeatureOutcome.Failed(it.value) })
        ledger.problems += edgeless.values
        ledger.used += run.uses.usedKeys
        val end = ledger.made()
        if (!run.provisional) since.made(ledger.met)
        // What changed since the last evaluation that came to an end: what the maps it handed out are carried on from.
        val handed = handedPart?.let { soleChange(it, part) } ?: Change.More
        keepAfter(run, end, handed)
        val colouring = coloured(part, end, run.provisional, handed)
        handedPart = part
        return Evaluation(
            end.order,
            end.bodies,
            ParameterValues(scope.inScope, scope.ofDocument, end.declared, scope.exact),
            end.outcomes,
            end.tools,
            end.problems,
            end.elementBodies,
            placed,
            end.scripts,
            end.featureBodies,
            run.datums,
            end.handles,
            end.derived.filterKeys { it in end.bodies },
            run.placements.frames,
            handedOut.readsOf(part, handed),
            colouring.shown,
            colouring.given,
            handedOut.faceMakersOf(run, handed),
            orders.placedOf(part, end),
            orders.taken(),
            end.inOrder,
            end.joins,
            run.solver.heldAmong(end.bodies.laidOutView(), end.outcomes, part),
            end.acted,
            run.provisional,
            regionProblems,
        )
    }

    private fun coloured(part: Part, end: Model, provisional: Boolean, handed: Change): Colouring {
        val change = if (paintedPart === handedPart) handed else paintedPart?.let { soleChange(it, part) } ?: Change.More
        val before = paintedPart?.takeUnless { change == Change.More }
        if (provisional) return colours.preview(part, end.bodies, end.colours, before, change.feature)
        paintedPart = part
        return colours.of(part, end.bodies, end.colours, before, change.feature)
    }

    /**
     * The ledger of the part's own scope once every step of [run] has applied: begun where the evaluation before left it
     * just before the step edited last, where that still stands ([Carried]), or from [begun] otherwise.
     */
    private fun applied(run: Run, begun: Begun, change: Change): Ledger {
        // An edit of one feature, the links read as they were, asks the order of nothing else.
        val edited = (change as? Change.One)?.takeIf { run.links == linksOrdered }?.let { one -> partBefore?.let { it to one.feature } }
        val ordered = orders.of(run.part, null, run::faceMakersOf, edited, run.links) { run.solver.shapesReadOf(it.id) }
        linksOrdered = run.links
        val resumed = carried?.takeIf { it.standsFor(run, ordered, begun) }
        // Else the features edited since the last evaluation that went through every step, with what reads them, alone.
        wholeTaken(run, ordered, begun, resumed, edited)?.let { return it }
        // The solve of a sketch edited is kept under a key of its own.
        val ledger = resumed?.ledger(Lineage(steps))?.also { it.used += begun.used } ?: Ledger(Lineage(steps)).also { ledger ->
            carried = null
            ledger.outcomes.putAll(begun.outcomes)
            ledger.problems += begun.problems
            ledger.used += begun.used
            // Gone through from the first step, what each step sees is noted for the edits to come.
            ledger.later = Later()
        }
        resumed?.restore(run)
        // A step edited may be edited again: what was made before it is carried on for that, where nothing else changed.
        val carrying = if (resumed == null && change is Change.One) carriedAt(run, change.feature, lender != null) else null
        val going = skips.going(resumed, ordered)
        val from = resumed?.at ?: 0
        ledger.scope(null, run, top = Top(ordered, from, carrying, begun, going?.let { it::edited }, (change as? Change.One)?.feature))
        return going?.ended(ledger, run, { taken, step -> taken.again(step, run) }) {
            ledger.scope(null, run, top = Top(ordered, from + 1, null, begun))
        } ?: ledger.also { if (resumed == null) skips.keepWhole(run, ordered, begun, it) }
    }

    /**
     * The scope's ledger of [run] taken from the last evaluation that went through every step ([Skips.fromWhole]); null
     * where not, or where one is [resumed] instead.
     */
    private fun wholeTaken(run: Run, ordered: ScopeOrder, begun: Begun, resumed: Carried?, edited: Pair<Part, FeatureId>?): Ledger? =
        if (resumed != null) {
            null
        } else {
            skips.fromWhole(run, ordered, begun, lender != null, Replaying(run, edited))?.let { (ledger, added) ->
                carried = null
                // Those made since go last, on what the others left ([Orders]).
                if (added > 0) ledger.scope(null, run, top = Top(ordered, ordered.steps.size - added, null, begun))
                // Steps taken up that found what to place or make anew end the run, to be made again with it all.
                run.solver.placedAnew(null)
                ledger
            }
        }

    /**
     * The problem of each sketch of [run], [placed] among [bodies], whose curves use edges that are not there or that its
     * constraints cannot all hold on.
     */
    private fun edgeless(run: Run, placed: Map<FeatureId, SolvedSketch>, bodies: Map<BodyId, Body>): Map<FeatureId, Problem> =
        placed.mapNotNull { (id, solved) ->
            val used = run.uses.usedOf(id, bodies) ?: return@mapNotNull null
            val problem = used.problems.firstOrNull() ?: solved.problem.takeIf { run.sketches[id]?.problem == null }
            problem?.let { id to it.copy(feature = id) }
        }.toMap()

    /** The problem of each sketch of [run] drawn on a face that is not there, or not flat: those not [placed]. */
    private fun faceless(run: Run, placed: Set<FeatureId>): Map<FeatureId, Problem> =
        run.sketches.filter { (id, sketch) -> sketch.solve != null && id !in placed }.mapValues { (id, _) ->
            Problem(
                "the face it is drawn on${run.faceUnder(id)?.first?.let { FaceLetters.gone(run.part, it) }.orEmpty()} is not there, " +
                    "or is not flat",
                id,
                remedy = "draw it on another face, or on a plane",
            )
        }

    /** Keeps what the last few evaluations used, what [run] used to make [end] the latest, and forgets the rest. */
    private fun keepAfter(run: Run, end: Model, change: Change) {
        when {
            // A prefix built before the refit can grow the cache, but a preview never takes a place in the undo history.
            run.provisional -> upkeep.keepAlso(run.consulted, end.used)
            run.passing -> upkeep.used(listOf(end.used, run.consulted), settling = false)
            else -> {
                upkeep.used(listOf(end.used), settling = true)
                settled = end.givens
            }
        }
        // Where no feature came or went, none is forgotten: an edit of one feature among many walks none of the others.
        if (change == Change.More || change is Change.Removed) {
            fronts.keepFor(run.part)
            stepFiles.keepFor(run.part)
        }
        steps.keepFor(run.part)
        if (run.provisional) instructions.discardPreview() else instructions.endRun()
    }

    private val preparing = Preparing()

    private val handedOut = HandedOut(::referencedNames)

    /**
     * Keeps the results the last few evaluations used, and the last that was not passing, and forgets the rest once the
     * cache has grown by a share since it was last gone through: so an evaluation pays for the results it adds, never
     * for going through every result kept. Undoing as many edits computes nothing anew, and coming back to where a drag
     * began computes nothing. What is kept longer meanwhile still holds only where what it saw does.
     */
    private inner class Upkeep {
        // The cache keys each of the last few evaluations used, the latest last.
        private val usedOfLate = ArrayDeque<List<Set<String>>>()

        // The cache keys the last evaluation that was not passing used.
        private var settledUsed = emptySet<String>()

        // How many results were kept after the cache was last gone through.
        private var keptAfter = 0

        private val cacheSize: Int get() = cache.size + elementResults.size + sketchResults.size + usedSolves.size

        /** An evaluation came to an end using cache keys [used]; [settling] where it was not passing. */
        fun used(used: List<Set<String>>, settling: Boolean) {
            usedOfLate += used
            if (usedOfLate.size > RUNS_KEPT) usedOfLate.removeFirst()
            if (settling) settledUsed = used.first()
            keepOnly(::usedLately)
        }

        /** A preview or interrupted run keeps its current inputs without ageing completed evaluations. */
        fun keepAlso(consulted: Set<String>, carried: Set<String> = emptySet()) =
            keepOnly { key -> key in consulted || key in carried || usedLately(key) }

        private fun usedLately(key: String): Boolean = key in settledUsed || usedOfLate.any { used -> used.any { key in it } }

        private fun keepOnly(kept: (String) -> Boolean) {
            if (cacheSize <= keptAfter + maxOf(SPARE_RESULTS, keptAfter / GROWTH)) return
            cache.values.forEach { results -> results.retainAll { kept(it.key) } }
            cache.values.removeAll { it.isEmpty() }
            elementResults.keys.retainAll(kept)
            sketchResults.keys.retainAll(kept)
            usedSolves.keys.retainAll(kept)
            keptAfter = cacheSize
        }
    }

    private inner class Preparing {
        private var last: Prepared? = null

        /**
         * What an evaluation of [part] works out before any step applies ([Prepared]), as [asked] for: taken from the
         * evaluation before where [change], what changed of the part since, cannot change it. A size of a step edited
         * changes no value in scope, no element's place, no construction placed before the steps and no sketch, so an edit
         * of one step among many works none of it out again.
         */
        fun of(part: Part, asked: PreparedFor, change: Change): Prepared {
            val last = this.last?.takeIf { change != Change.More && it.asked.shared == asked.shared }
            val edited = change.feature
            val ready = if (last != null && last.asked.held == asked.held && !last.preparesBefore(edited, part)) {
                Prepared(part, asked, last.scope, last.placements, last.construction, last.sketches).also { it.keepBegun(last, edited) }
            } else {
                val scope = last?.scope ?: scopeOf(part, asked.shared)
                val parameters = scope.inScope
                val placements = last?.placements ?: Placements.of(part, parameters)
                val placedDatums = datumsOf(part, parameters, placements)
                val construction = Construction(
                    placedDatums.mapNotNull { (id, placed) -> placed.first?.let { id to it } }.toMap(),
                    placedDatums.mapNotNull { (id, placed) -> placed.second?.copy(feature = id) },
                )
                Prepared(
                    part,
                    asked,
                    scope,
                    placements,
                    construction,
                    sketchesOf(part, parameters, construction.datums, placements, asked.held),
                )
            }
            this.last = ready
            return ready
        }
    }

    /** Raised before a feature applies when the evaluation's request has been superseded. */
    private class Superseded : DroppedException("the evaluation was superseded")

    /** Raised where cuts held back while a drag goes on do not come to what the order makes ([Waiting]). */
    private class OutOfPlace : RuntimeException("a cut held back does not lie clear of those let past it")

    /**
     * How an evaluation was asked for: whether its request has been [superseded]; [passing] where its result is shown
     * only until the next comes, as a step of a drag is; and [holds] where it may then hold cuts back ([Waiting]).
     * [consulted] collects the cache keys it has read, for when it stops early.
     */
    class Asked(val superseded: () -> Boolean, val passing: Boolean, val holds: Boolean, val consulted: MutableSet<String>)

    /**
     * One evaluation's part, the parameter values in its scope and its sketches, solved before any feature applies, and
     * how it was [asked] for.
     */
    class Run(
        val part: Part,
        val parameters: Map<String, Quantity>,
        /** Construction geometry placed before features apply, each by its numbers alone. */
        val placed: Map<FeatureId, DatumGeometry>,
        val sketches: Map<FeatureId, SketchComputed>,
        val placements: Placements,
        private val asked: Asked,
        val solving: Solving = Solving.NONE,
        val preview: PreviewRun? = null,
    ) {
        val consulted: MutableSet<String> get() = asked.consulted

        val passing: Boolean get() = asked.passing

        val provisional: Boolean get() = preview?.provisional == true

        val holds: Boolean get() = asked.holds

        /** What each element evaluated so far made, for an instance of it to stand for. */
        val made = LinkedHashMap<ElementId, Model>()

        /** For each fillet row, the others it may be made together with where they meet. */
        val meeting: MeetingRows by lazy { MeetingRows(part) }

        /** The part's blend rows, each at its size, for each to find those it shares a file's blend with. */
        val blendRows: SizedRows by lazy { SizedRows(part.blendRows { measuredLength(it, "size", parameters) }) }

        /** What decides the rows each fillet row meets ([PartEvaluator.joinedOf]), by row, once worked out for this evaluation. */
        var joined: Map<FeatureId, String>? = null

        /** Sketches solved anew where the edges their curves use lie, kept between evaluations. */
        var usedSolves: MutableMap<String, SketchSolve?> = LinkedHashMap()

        /** What each feature reads through the links made by snapping that hold its numbers. */
        var links: Map<FeatureId, Set<FeatureId>> = emptyMap()

        /** The box of the volumes there besides the part's own when each step applies, where it is a chain made apart ([Ahead]). */
        var around: (FeatureId) -> Aabb? = { null }

        /** Construction geometry: what is placed before features apply, and each plane on a face once its feature has applied. */
        val datums: MutableMap<FeatureId, DatumGeometry> = LinkedHashMap(placed)

        /** Where the construction plane [feature] runs up to lies, so a change to it recomputes the feature. */
        fun datumKeyOf(feature: Feature): String? = when (val definition = feature.definition) {
            is ExtrudeFeature -> when (val extent = definition.extent) {
                is Extent.UpTo -> "${datums[extent.plane]}"
                is Extent.UpToFace -> "${extent.link}"
                else -> null
            }
            is MirrorFeature -> (definition.plane as? PlaneReference.Construction)?.let { "${datums[it.feature]}" }
            is PlaneCutFeature -> (definition.plane as? PlaneReference.Construction)?.let { "${datums[it.feature]}" }
            is DraftFeature -> (definition.plane as? PlaneReference.Construction)?.let { "${datums[it.feature]}" }
            // A cutting plane splits where it lies.
            is ConstructionFeature, is ImageFeature -> "${datums[feature.id]}"
            else -> null
        }

        /** The elements a feature within is linked to a face outside of: they read the bodies around them. */
        val reachingOut: Set<ElementId> by lazy {
            val chain = { element: ElementId? -> element?.let { listOf(it) + part.ancestors(it) }.orEmpty() }
            // Only a feature within an element can reach out of it: the part's own are passed over unread.
            part.features.flatMap { feature ->
                if (feature.element == null) {
                    emptyList()
                } else {
                    linksRead(feature).flatMap { link ->
                        chain(feature.element) -
                            chain(part.featureOrNull(link.body.creator)?.element).toSet()
                    }
                }
            }.toSet()
        }

        fun feature(id: FeatureId): Feature = part.feature(id)

        /** Whether what the links made by snapping solve may be carried on with the steps that solved it ([Solving.carriable]). */
        val carriesLinks: Boolean get() = solving.carriable

        /**
         * By element of the part's own scope, those of its own scope holding the linked instances of what it holds: what
         * they read of it is what it makes, not its volumes.
         */
        val instancesOf: Map<ElementId, List<ElementId>> by lazy {
            val outermost = { element: ElementId -> (listOf(element) + part.ancestors(element)).last() }
            part.elements.mapNotNull { element -> element.link?.let { outermost(it.source) to outermost(element.id) } }
                .groupBy({ it.first }, { it.second })
        }

        /** By element, the volumes the links made by snapping holding it or what is within it read ([Solving.volumesWithin]). */
        val volumesWithin: Map<ElementId, Set<BodyId>> by lazy { solving.volumesWithin(part) { volumesRead(it) } }

        /** What solves the links made by snapping that hold features of the part, as the run reaches them. */
        val solver = LinkSolver(solving, placements, parameters, datums) { sketch, bodies ->
            uses.solveOf(sketch, bodies)?.let { solve -> frameOf(sketch, bodies)?.let { it to solve.geometry } }
        }

        /** Stops the evaluation here if its request has been superseded. */
        fun checkWanted() {
            if (asked.superseded()) throw Superseded()
        }

        /** The sketches [feature] sweeps or runs along. */
        fun sketchesOf(feature: Feature): List<FeatureId> = feature.definition.sketchesRead

        /** The plane sketch [sketch] lies in: its own, or its face's among [bodies], or its parent's, moved within it. */
        fun frameOf(sketch: FeatureId, bodies: Map<BodyId, Body>): Frame? = frameOf(sketch, bodies, emptySet())

        private fun frameOf(sketch: FeatureId, bodies: Map<BodyId, Body>, seen: Set<FeatureId>): Frame? =
            sketches[sketch]?.let { computed ->
                computed.plane ?: when {
                    computed.parent != null -> computed.parent.takeIf { it !in seen }?.let { frameOf(it, bodies, seen + sketch) }
                    computed.onLater != null -> (datums[computed.onLater] as? DatumGeometry.Plane)?.frame
                    computed.faceLink != null -> computed.placing.planeOn(computed.faceLink, bodies, keep = !provisional)
                    else -> computed.face?.let { planeAmong(it, bodies) }
                }?.let { frame -> frame.copy(origin = frame.toWorld(computed.offset)) }
            }

        /** The face sketch [sketch], or the sketch it lies in, is drawn on: its name as made, and the link that finds it if it has one. */
        fun faceUnder(sketch: FeatureId, seen: Set<FeatureId> = emptySet()): Pair<String, FaceLink?>? = sketches[sketch]?.let { computed ->
            computed.faceLink?.let { it.made to it }
                ?: computed.face?.let { it.value to null }
                ?: computed.parent?.takeIf { it !in seen }?.let { faceUnder(it, seen + sketch) }
        }

        /** The faces [feature] reads by link, its sketch's face among them, and the faces of the edges its sketches' curves use. */
        fun linksRead(feature: Feature): List<FaceLink> =
            feature.faceLinks + sketchesOf(feature).flatMap { sketch -> listOfNotNull(faceUnder(sketch)?.second) + uses.facesOf(sketch) }

        /** What the sketches' curves read of the model's edges, and the sketches solved where those edges lie. */
        val uses = EdgeUses()

        /** The edges the curves of each sketch use: the faces they lie between, where they lie, and the sketch solved there. */
        inner class EdgeUses {
            /** The faces each edge the curves of [sketch] use lies between. */
            fun facesOf(sketch: FeatureId): List<FaceLink> = drawnOf(sketch)?.constraints.orEmpty()
                .filterIsInstance<SketchConstraint.UsesEdge>()
                .flatMap { listOf(FaceLink(it.edge.body, it.edge.edge.first.value), FaceLink(it.edge.body, it.edge.edge.second.value)) }

            /** The sketch [sketch] defines, as drawn. */
            private fun drawnOf(sketch: FeatureId): SketchDefinition? = (part.featureOrNull(sketch)?.definition as? SketchFeature)?.sketch

            /** The cache keys of the sketches solved anew where the edges they use lie. */
            val usedKeys: MutableSet<String> = LinkedHashSet()

            /** Where the edges the curves of [sketch] use lie among [bodies], in its plane; null where it uses none or has no plane. */
            fun usedOf(sketch: FeatureId, bodies: Map<BodyId, Body>): UsedPlaces? {
                val drawn = drawnOf(sketch)?.takeIf(::usesEdges) ?: return null
                return frameOf(sketch, bodies)?.let { usedPlaces(drawn, it, bodies) }
            }

            /**
             * [sketch] solved with its curves on the edges they use where those lie among [bodies]; as solved before any
             * feature applied where it uses none. Null where it could not be set up.
             */
            fun solveOf(sketch: FeatureId, bodies: Map<BodyId, Body>): SketchSolve? {
                val computed = sketches[sketch] ?: return null
                val solve = computed.solve ?: return null
                val used = usedOf(sketch, bodies)?.places.orEmpty()
                val holds = holdsOf(sketch, bodies)
                if (used.isEmpty() && holds.isEmpty) return solve
                val key = digestKey("used ${computed.key}", "$used|$holds")
                usedKeys += key
                fun again() = drawnOf(sketch)?.let {
                    runCatching { solveSketch(it, parameters, used, holds = holds) }.getOrNull()
                }
                return if (provisional) again() else usedSolves.remembered(key) { again() }
            }

            /**
             * Where the links holding the points and lines of [sketch] put them among [bodies], in the sketch's own axes:
             * none where it has none, or no plane; a link whose place is not there holds nothing, and says so as a link does.
             */
            fun holdsOf(sketch: FeatureId, bodies: Map<BodyId, Body>): SketchHolds {
                val links = solving.sketched[sketch]?.takeIf { it.isNotEmpty() } ?: return SketchHolds.NONE
                val frame = frameOf(sketch, bodies) ?: return SketchHolds.NONE
                val points = links.mapNotNull { link ->
                    link.handle.sketchPoint?.let { point -> link.to.point(bodies, datums)?.let { point to frame.toLocal(it) } }
                }.toMap()
                val ways = links.mapNotNull { link ->
                    link.handle.sketchWay?.let { line ->
                        link.to.facingWay(bodies, datums)?.let { way -> line to frame.toLocal(frame.origin + way) }
                    }
                }.toMap()
                return SketchHolds(points, ways)
            }
        }

        /**
         * The feature that made the face sketch [feature] sweeps is drawn on, or the plane on a face it is drawn on, or the
         * face it runs up to, and what the places links made by snapping hold it to read: they apply first.
         */
        fun faceMakersOf(feature: Feature): List<FeatureId> {
            val linked = links[feature.id].orEmpty()
            // A sketch's point a link reads lies where the sketch does, as a sketch swept does.
            val drawn = sketchesOf(feature) + linked.filter { it in sketches }
            val upTo = ((feature.definition as? ExtrudeFeature)?.extent as? Extent.UpToFace)?.let {
                makerOf(FaceName(it.link.made))
            }
            // Asked of every feature of the part at each evaluation: one that reads no face makes no list.
            if (drawn.isEmpty() && upTo == null && linked.isEmpty()) return emptyList()
            val edgeMakers = drawn.flatMap(uses::facesOf).map { makerOf(FaceName(it.made)) }

            // The plane on a face a sketch, or the sketch it lies in, is drawn on.
            fun planeUnder(sketch: FeatureId, seen: Set<FeatureId>): FeatureId? = sketches[sketch]?.let { computed ->
                computed.onLater ?: computed.parent?.takeIf { it !in seen }?.let { planeUnder(it, seen + sketch) }
            }
            return drawn
                .mapNotNull { sketch -> faceUnder(sketch)?.first?.let { makerOf(FaceName(it)) } ?: planeUnder(sketch, emptySet()) }
                .ifEmpty { listOfNotNull(upTo) } + linked + edgeMakers
        }

        /**
         * What of the sketches [feature] sweeps goes into its cache key, so a change to any recomputes it: of each its own
         * key, the plane it lies in and where the edges it uses lie.
         */
        fun sketchPartsOf(feature: Feature, bodies: Map<BodyId, Body>): List<Any?> = sketchesOf(feature).flatMap { sketch ->
            listOf(sketches[sketch]?.key, frameOf(sketch, bodies), uses.usedOf(sketch, bodies)?.places.orEmpty())
        }

        /** The path of the picked curves as solved, and the plane the sketch lies in. */
        fun pathOf(along: PathReference.Curves, bodies: Map<BodyId, Body>, linear: Double): Pair<SketchPath, Frame> {
            val sketch = along.sketch
            val drawn = (part.featureOrNull(sketch)?.definition as? SketchFeature)?.sketch
            val geometry = uses.solveOf(sketch, bodies)?.geometry
            val frame = frameOf(sketch, bodies)
            if (drawn == null || geometry == null || frame == null) {
                throw FeatureFailure(
                    Problem(
                        "${Names.quoted(part, "the sketch", sketch)} it runs along is not there, or is not solved",
                        remedy = "restore the sketch",
                    ),
                )
            }
            val curves = along.curves.map { id -> drawn.curvesById[id] }
            val path = curves.takeIf { null !in it }
                ?.let { SketchPath.of(it.filterNotNull(), geometry.points, geometry.radii, linear) }
                ?: throw FeatureFailure(
                    Problem(
                        "the curves of ${Names.quoted(part, "the sketch", sketch)} it runs along do not meet end to end in one path",
                        remedy = "run it along lines and arcs that meet end to end, or along one circle",
                    ),
                )
            return path to frame
        }
    }

    /**
     * A sketch as solved, or why it could not be set up, and the cache key it was kept under; with its [plane] where that
     * is known without the bodies, or else what it lies on, the [face] or [faceLink] or [parent] sketch, and the [offset]
     * it is moved by in that frame.
     */
    class SketchComputed(
        val solve: SketchSolve?,
        val problem: Problem?,
        val key: String,
        val plane: Frame?,
        val face: FaceReference? = null,
        val faceLink: FaceLink? = null,
        val parent: FeatureId? = null,
        val offset: Vec3 = Vec3.ZERO,
        val onLater: FeatureId? = null,
    ) {
        /** Where it was last found on the model, kept with it while it is solved as it is. */
        val placing = SketchPlacing()
    }

    /**
     * Every construction plane, line and point that is not suppressed, placed where its expressions put it, or the problem that
     * keeps it from being placed.
     */
    private fun datumsOf(
        part: Part,
        parameters: Map<String, Quantity>,
        placements: Placements,
    ): Map<FeatureId, Pair<DatumGeometry?, Problem?>> = part.features.filterNot { it.suppressed }.mapNotNull { feature ->
        val datum = feature.definition.datum ?: return@mapNotNull null
        feature.id to runCatching<Pair<DatumGeometry?, Problem?>> {
            val (x, y, z) = datum.origin.zip(AXIS_NAMES) { expression, axis -> measuredLength(expression, "origin $axis", parameters) }
            val origin = Vec3(x, y, z)
            val geometry = when (datum) {
                is Datum.Plane -> DatumGeometry.Plane(frameOn(datum.plane, origin), (feature.definition as? ImageFeature)?.laid(parameters))
                is Datum.Line -> AXES.getValue(datum.axis).let { axis ->
                    when (datum.runs) {
                        Direction.BOTH -> DatumGeometry.Line(origin, axis)
                        Direction.ALONG -> DatumGeometry.Line(origin, axis, ray = true)
                        Direction.AGAINST -> DatumGeometry.Line(origin, -axis, ray = true)
                    }
                }
                is Datum.Point -> DatumGeometry.Point(origin)
            }
            geometry.movedBy(feature.constructionPlace(placements.of(part.standsIn(feature)), parameters)) to
                null
        }.getOrElse { null to problemOf(it) }
    }.toMap()

    /**
     * Every sketch that is not suppressed, solved, or taken from the cache when nothing that decides it changed: a parent
     * before its children, whose planes are its own moved.
     */
    private fun sketchesOf(
        part: Part,
        parameters: Map<String, Quantity>,
        datums: Map<FeatureId, DatumGeometry>,
        placements: Placements,
        held: Set<FeatureId>,
    ): Map<FeatureId, SketchComputed> {
        val drawn = part.features.filterNot { it.suppressed }.mapNotNull { feature ->
            (feature.definition as? SketchFeature)?.sketch?.let { feature.id to it }
        }.toMap()
        val computed = LinkedHashMap<FeatureId, SketchComputed>()
        fun compute(id: FeatureId, within: List<FeatureId>): SketchComputed = computed.getOrPut(id) {
            val sketch = drawn.getValue(id)
            // A parent missing, or one this sketch holds in turn, places it nowhere.
            val parent = sketch.parent?.takeIf { it in drawn && it != id && it !in within }?.let { compute(it, within + id) }
            sketchComputed(
                id,
                sketch,
                parent,
                Lying(
                    sketch.on?.takeIf { it !in held }?.let { datums[it] },
                    placements.of(part.feature(id).element),
                    sketch.on in held,
                ),
                parameters,
            )
        }
        drawn.keys.forEach { compute(it, emptyList()) }
        return drawn.keys.associateWith { computed.getValue(it) }
    }

    /** Sketch [id] solved, or taken from the cache when nothing that decides it, its [parent]'s place among them, changed. */
    private fun sketchComputed(
        id: FeatureId,
        sketch: SketchDefinition,
        parent: SketchComputed?,
        lying: Lying,
        parameters: Map<String, Quantity>,
    ): SketchComputed {
        val (on, scope, later) = lying
        val read = fronts.sketchNames.of(id, sketch) { namesIn(sketch) }.filter { it in parameters }.sorted()
            .map { "$it=${parameters.getValue(it).key}" }
        val key = fronts.sketchKeys.written(
            id,
            "sketch $id",
            listOf("sketch", id, fronts.sketchTexts.of(id, sketch), read, on, parent?.key, scope, later),
        )
        return sketchResults[key] ?: lender?.sketchResults?.get(key) ?: sketchResults.getOrPut(key) {
            did.computations++
            runCatching {
                val offset = offsetOf(sketch, parameters)
                // One on a principal plane lies where its scope stands; one in a sketch, on a plane or a face follows it.
                val plane =
                    placedPlane(id, sketch, parent, lying, offset)
                        ?: planeOf(sketch, parameters)?.transformed(scope)
                val solve = solveSketch(sketch, parameters, memory = fronts.regionsOf(id), parts = fronts.partSolvesOf(id))
                SketchComputed(
                    solve,
                    plane?.let { solve.on(it).problem } ?: conflict(solve),
                    key,
                    plane,
                    sketch.face,
                    sketch.faceLink,
                    sketch.parent.takeIf { plane == null && parent != null },
                    offset,
                    sketch.on.takeIf { later && onPlaneAlone(sketch) },
                )
            }.getOrElse { SketchComputed(null, problemOf(it), key, null, sketch.face, sketch.faceLink) }
        }
    }

    /**
     * The scope of [element], or of the part when that is null, applied in its order: each of its elements taken in, as
     * made on its own bodies alone, and its own features, acting on the bodies made in this scope so far. [outside] holds
     * the bodies around the scope, which only links read.
     */
    private fun Ledger.scope(element: ElementId?, run: Run, outside: Outside = Outside.NONE, top: Top? = null) {
        // Sketches make no bodies; they are solved before any feature applies.
        val ordered = top?.ordered ?: orders.of(run.part, element, run::faceMakersOf) { run.solver.shapesReadOf(it.id) }
        val steps = ordered.steps
        recordWithin(element, outside, run)
        val from = top?.from ?: 0
        // What a loop of steps makes was recorded before the first step, and is carried on with what came after it.
        if (from == 0) loopsOf(ordered, run)
        val waiting = Waiting(this, run, outside, element)
        for (index in from until steps.size) {
            val step = steps[index]
            top?.let { reached(it, index, step, run, waiting) }
            when (step) {
                is OrderStep.Include -> {
                    // An element its links place anew is left out, and so is every one after it, while the run looks for
                    // more to place or make anew together: what it makes meanwhile would be made again.
                    val made = run.solver.includedAmong(run.part.element(step.element), run.part, waiting::settle to bodies::laidOutView) {
                        elementResult(step.element, run, outsideFor(step.element, run, outside))
                    } ?: continue
                    takingIn(step, made, run)
                }
                is OrderStep.Apply -> applying(step, run, waiting, ordered)
            }
            if (top != null && takesUpAfter(top, index, waiting.idle)) break
        }
        run.solver.ending(element)
        waiting.settle()
        element?.let {
            addingAll(run.part.element(it), run.part, tolerance)
            keepWithin(ordered, run)
        }
    }

    /** Element [step] [made] taken into this scope, and noted with what it read and touched where later steps are noted. */
    private fun Ledger.takingIn(step: OrderStep.Include, made: Model, run: Run) {
        // One whose features link to faces around it read the volumes those lie on, as they were before it, and so does one
        // links made by snapping hold, or hold what is within it.
        val linked = if (later != null) linkedAround(step.element, run) + snappedAround(step.element, run) else emptyList()
        val took = with(compositeActs) { taking(step, made, run) }
        val troubled = made.problems.isNotEmpty() || acted[step.element] is FeatureOutcome.Failed
        later?.tookIn(step.element, linked + took.seen, took.touched, troubled, took.before)
    }

    /** The part's own scope, gone through as [top] says, reached [step], at [index]: what it made so far is carried where that is the step carried. */
    private fun Ledger.reached(top: Top, index: Int, step: OrderStep, run: Run, waiting: Waiting) {
        did.stepsTaken++
        val carrying = step is OrderStep.Apply && step.feature == top.carrying
        if (run.provisional) return
        if (carrying && waiting.idle && run.solver.settled) {
            carried = Carried(run, top, index, step.feature, this, top.changed ?: step.feature)
        }
    }

    /**
     * [id], a step after the one edited last that reads what that step changed, applied anew where the steps after that
     * one are taken up ([Skips.Going]), as the links that hold it put it, or left out.
     */
    private fun Ledger.again(step: LaterStep, run: Run) {
        did.stepsTaken++
        applyAgain(step, run)
    }

    private fun Ledger.applyAgain(step: LaterStep, run: Run) {
        val element = step.element
        if (element == null) again(step.feature, run) else takenInAgain(element, step, run)
    }

    // An uncombined element writes only what changed inside it, in each volume's original place.
    private inner class Replaying(private val run: Run, private val edited: Pair<Part, FeatureId>?) : Replay {
        override fun again(ledger: Ledger, step: LaterStep) = ledger.again(step, run)

        override fun within(ledger: Ledger, element: ElementId, ids: List<FeatureId>): Set<BodyId>? {
            val saved = run.made[element]?.inside
                ?.takeIf { run.keepsChildren(element) && ids.all { run.part.feature(it).canReplayIn(element, run) } } ?: return null
            val ordered = orders.of(run.part, element, run::faceMakersOf, edited) { run.solver.shapesReadOf(it.id) }
            if (ordered !== saved.order || ledger.elementBodies[element] !== saved.ledger.bodies) return null
            val taken = Ledger(Lineage(steps), saved.ledger, lineageKnown = false).apply { wroteIn(emptySet()) { ++states } }
            val holding = holdingIn(taken, saved.ledger, tolerance) { ++states }
            val again = againIn(taken) { inner, step -> inner.applyAgain(step, run) }
            val applied = saved.later.takeUpEdited(ids, LinkedHashSet(), saved::neededBy, holding, again)
            val written = taken.bodiesWritten()
            if (!applied || written.any { it !in saved.ledger.bodies || it !in taken.bodies }) return null
            taken.lineage.held()
            taken.replayOnto(ledger)
            ledger.wroteIn(written) { ++states }
            ledger.elementBodies[element] = taken.bodies
            run.made[element] = taken.made()
            elementWrites += written.size
            did.stepsTaken++
            return written
        }
    }

    /**
     * [element], taken in after the step edited last and reaching what that step changed, taken in anew alone where the
     * steps after it are taken up, as the links holding it put it, seeing the volumes around it as they stand in its turn
     * ([outsideFor]). Where it is left out as its links, or an earlier one's, place or make anything anew, it stands as
     * it was taken in, [step], while the steps after it are looked through for more, the run then made again with all.
     */
    private fun Ledger.takenInAgain(element: ElementId, step: LaterStep, run: Run) {
        val made = run.solver.includedAmong(run.part.element(element), run.part, {} to bodies::laidOutView, alone = true) {
            elementResult(element, run, outsideFor(element, run, Outside.NONE))
        }
        when {
            made != null -> takingIn(OrderStep.Include(element), made, run)
            run.solver.anewFound -> later?.tookIn(element, step.seen, step.touched, step.troubled, step.before)
        }
    }

    // [id], a feature, applied anew as [again] says.
    private fun Ledger.again(id: FeatureId, run: Run) {
        // A construction is taken up where it is placed in its step, from its face or its numbers: one that could not be
        // placed says why where it applies ([applying]), and one links hold is solved again from where its numbers put it.
        if (run.feature(id).definition.datum != null) run.placed[id]?.let { run.datums[id] = it }
        run.solver.solvedAmong(run.feature(id), bodies.laidOutView())?.takeIf { !it.unplacedIn(run) }?.let { after(it, run, Outside.NONE) }
    }

    /** Applies the feature of [step] in its turn ([Waiting.inTurn]), as the links that hold it put it, or leaves it out. */
    private fun Ledger.applying(step: OrderStep.Apply, run: Run, waiting: Waiting, ordered: ScopeOrder) {
        // A feature a link holds to a place made before it is applied as the link puts it, or left out.
        val feature = run.solver.solvedAmong(run.feature(step.feature), bodies.laidOutView()) ?: return
        // A cutting plane that could not be placed splits nothing; its outcome already says why. A plane on a
        // face is placed as it applies.
        if (!feature.unplacedIn(run)) waiting.inTurn(feature) { ordered.needs[step].orEmpty() }
        order += step.feature
    }

    /**
     * The cuts of one scope that an evaluation of a drag under way holds back, and the cuts it lets past them. A cut the
     * drag changed is held where it stands in the order, and applied once a step comes that may not go before it, or at
     * the end. A cut the drag left as it was, applied meanwhile, meets the volumes as the step of the drag before left
     * them, so it is computed no more, where after the cut dragged it would be computed at every step. What that makes
     * is what the order makes where the cuts held and those let past them take from the volumes clear of each other,
     * which [settle] holds them to.
     */
    private inner class Waiting(private val ledger: Ledger, private val run: Run, private val outside: Outside, val scope: ElementId?) {
        /** A cut held back as [given] decided it where it stood in the order. */
        private inner class Held(val feature: Feature, val given: String)

        /** A cut let past the first [past] of those held as [given] decided it, acting with a volume that lies in [tool]. */
        private inner class Passed(val feature: Feature, val given: String, val tool: Aabb, val past: Int)

        private val held = ArrayList<Held>()
        private val passed = ArrayList<Passed>()

        // Whether a cut was ever held back in this scope, which then may have gone otherwise than in order.
        private var everHeld = false

        /** Whether every step so far applied in its place in the order, none held: what this scope made so far is what the order makes. */
        val idle: Boolean get() = !everHeld && ledger.inOrder

        /**
         * [feature] applied where it stands in the order; or, where the evaluation holds cuts back ([Run.holds]), a cut
         * the drag changed held, and a cut it left as it was let past those held. Any other step, and one that [needs] a
         * cut held, comes after those held have applied.
         */
        fun inTurn(feature: Feature, needs: () -> Set<OrderStep>) {
            if (!run.holds || !cutsAlone(feature)) {
                settle()
                return ledger.after(feature, run, outside)
            }
            if (held.isNotEmpty() && needs().let { needed -> held.any { OrderStep.Apply(it.feature.id) in needed } }) settle()
            val given = ledger.givenOf(feature, run, outside)
            when {
                given != settled[feature.id] -> {
                    everHeld = true
                    held += Held(feature, given)
                }
                held.isEmpty() -> ledger.after(feature, run, outside)
                else -> pass(feature, given)
            }
        }

        /**
         * Whether [feature] is a cut that reads of the volumes no more than those it cuts and the planes its sketches lie
         * in, which its key holds: no face by link, no edge a sketch's curve uses, no other step's volume.
         */
        private fun cutsAlone(feature: Feature): Boolean {
            val definition = feature.definition
            return definition.operation is Operation.Cut && definition.repeated == null &&
                definition.repeatedBody == null && feature.faceLinks.isEmpty() &&
                run.sketchesOf(feature).all { run.uses.facesOf(it).isEmpty() }
        }

        /**
         * [feature], a cut the drag left as it was, applied before the cuts held, as [given] decides it: after them
         * instead where a result of it was ever more than a cut.
         */
        private fun pass(feature: Feature, given: String) {
            if (cache[given].orEmpty().any { !it.made.onlyCuts }) {
                settle()
                return ledger.after(feature, run, outside)
            }
            val result = ledger.found(feature, run, given, outside)
            if (!ledger.cutsInPlace(result.made)) throw OutOfPlace()
            passed += Passed(feature, given, checkNotNull(result.made.tool).bounds, held.size)
            ledger.apply(feature, run, given, result)
        }

        /**
         * The cuts held applied, in their order, and they and the cuts let past them held to what makes the order
         * between them no matter: each only cuts, and leaves every volume in the box it lay in; each is decided by the
         * same before the other as after it; and the volume one acts with lies in a box clear of the other's. Where one
         * does not, the evaluation is [OutOfPlace].
         */
        fun settle() {
            // No cut is applied while the run looks for what to place anew: it ends here with them placed.
            run.solver.placedAnew(scope)
            if (held.isEmpty()) return
            val tools = held.mapIndexed { at, cut ->
                val given = ledger.givenOf(cut.feature, run, outside)
                val result = ledger.found(cut.feature, run, given, outside)
                val overtaken = passed.any { it.past > at }
                if (overtaken && (given != cut.given || !ledger.cutsInPlace(result.made))) throw OutOfPlace()
                ledger.apply(cut.feature, run, given, result)
                result.made.tool?.bounds
            }
            passed.forEach { cut ->
                val clear = (0 until cut.past).all { tools[it]?.overlaps(cut.tool, tolerance.linear) == false }
                if (!clear || ledger.givenOf(cut.feature, run, outside) != cut.given) throw OutOfPlace()
            }
            if (passed.isNotEmpty()) ledger.inOrder = false
            held.clear()
            passed.clear()
        }
    }

    /** Composite elements acting with their volumes on the volumes around them, as volumes do. */
    private inner class CompositeActs {
        /**
         * What element [step] [made] taken into this scope: its volumes, or where it acts with its volume, what that
         * does to the volumes there.
         */
        fun Ledger.taking(step: OrderStep.Include, made: Model, run: Run): Took {
            val operation = run.part.element(step.element).operation
            if (operation != Operation.NewBody && made.bodies.isNotEmpty()) acting(step, made, operation, run)?.let { return it }
            val before = stoodAs(made.bodies.keys)
            elementWrites += made.bodies.size
            include(step.element, made)
            left(step, made.leads, { made.bodies.keys }) { ++states }
            return Took(emptyList(), made.bodies.keys, before)
        }

        /**
         * Composite element [step] acting with the one volume all it [made] adds up to, by [operation], on the volumes of this
         * scope its targets pick, as a feature acts with its own: its result taken from the cache when
         * what it made is as it was and what it saw of the volumes holds: what it saw and the volumes it touched. Null where
         * it adds to none, so its volumes stay volumes of their own, as a feature's volume that adds to none is.
         */
        private fun Ledger.acting(step: OrderStep.Include, made: Model, operation: Operation, run: Run): Took? {
            val element = step.element
            val given = digestKey(
                "acts $element",
                "$operation|" + made.bodies.keys.sorted().joinToString(",") { "$it=${made.identities[it]}" },
            )
            run.checkWanted()
            val results = cache[given].orEmpty()
            val result = known(results, tolerance.linear) { did.resultsChecked++ } ?: watching(tolerance.linear).let { watched ->
                did.computations++
                val computed = runCatching {
                    // Its volumes added up where they stand where carried alike, the one tool laid out once and let go.
                    val tool = made.bodies.keys.sorted().map(made.bodies::getValue)
                        .addedUp { sum, next -> kernel(Booleans.union(sum, next, tolerance)) }
                        .laidOutOnce()
                    Targeting(watched, FeatureId(element.value), run.part, tolerance).operate(operation, tool)
                }.getOrElse { thrown ->
                    val problem = problemOf(thrown)
                    val said = Message.of("the composite element \"${run.part.element(element).name}\" could not act with its volume: ")
                    Computed(emptyMap(), emptyList(), FeatureOutcome.Failed(problem.copy(said = said + problem.said)))
                }
                Remembered(digestKey(given, watched.seen.joinToString()), watched.seen.toList(), computed).also {
                    if (!run.provisional) cache.getOrPut(given, ::ArrayList).add(it)
                }
            }
            run.consulted += result.key
            used += result.key
            val done = result.made.outcome as? FeatureOutcome.Done
            if (done != null && done.created.isNotEmpty()) return null
            val touched = result.made.bodies.keys + result.made.removed + made.bodies.keys
            val before = stoodAs(touched)
            actedWith(element, made, result.made, "${result.key.hashCode()}")
            left(step, result.leads, { touched }) { ++states }
            return Took(result.seen, touched, before)
        }
    }

    private val compositeActs = CompositeActs()

    /** What element [child] sees around it: nothing, unless a feature within it is linked to a face of a body made outside it. */
    private fun Ledger.outsideFor(child: ElementId, run: Run, outside: Outside): Outside =
        if (child in run.reachingOut) seen(outside) else Outside.NONE

    /** What [element] makes on its own, from the cache when nothing it is composed of, nor any value its features read, changed. */
    private fun elementResult(element: ElementId, run: Run, outside: Outside): Model = (
        run.part.element(element).link?.let { link ->
            val results = if (run.provisional) LinkedHashMap<String, Pair<List<Any?>, Model>>() else elementResults
            linkedResult(element, run.part, run.made[link.source], run.placements, results).also { run.consulted += it.used }
        } ?: ownResult(element, run, outside)
        )
        .also { run.made[element] = it }

    /** What [element] makes of what it holds, from the cache when nothing it is composed of, nor any value its features read, changed. */
    private fun ownResult(element: ElementId, run: Run, outside: Outside): Model {
        val inside = run.part.within(element)
        val features = run.part.features.filter { it.element in inside }
        val read = features.flatMap(::referencedNames).filter {
            it in run.parameters
        }.distinct().sorted().map { "$it=${run.parameters.getValue(it).key}" }
        // What it sweeps, and where the links holding what it holds reach around it.
        val swept = features.flatMap(run::sketchesOf).mapNotNull { sketch -> run.sketches[sketch]?.key } +
            run.solver.readWithin(features, run.part.elements.filter { it.id in inside && it.id != element })
        // Faces linked outside the element are read from the bodies around it, as they are now.
        val around = features.flatMap(run::linksRead).map { it.body }.filter { it in outside.bodies }.distinct().sorted()
            .map { "$it=${outside.identities[it]}" }
        val (unnamed, named) = unnamedLevel(features, run.part.elements.filter { it.id in inside }) { fronts.namesOf(run.part, it) }
        val key = fronts.levelKeys.written(
            element,
            "element $element",
            listOf("element $element", unnamed, read, swept, around, run.placements.of(element)),
        )
        run.consulted += key
        val result = (elementResults[key] ?: lender?.elementResults?.get(key))
            ?.takeIf { (said, made) -> made.problems.isEmpty() || said == named }?.second
            ?: Ledger(Lineage(steps)).also { it.scope(element, run, outside) }.made().also {
                // What a drag under way made out of order is made in order once the drag ends.
                if (it.inOrder && !run.provisional) elementResults[key] = named to it
            }
        return result.copy(used = result.used + key)
    }

    /**
     * [feature] applied, its result taken from the cache when nothing that decides it changed: its definition, the values
     * and sketches it reads, and what its computation saw of the bodies before it. A body it only looked past, as a cut
     * does one it lies clear of, may change without the feature being computed anew.
     */
    private fun Ledger.after(feature: Feature, run: Run, outside: Outside) {
        val given = givenOf(feature, run, outside)
        apply(feature, run, given, found(feature, run, given, outside))
    }

    /** All that decides what [feature] makes but the volumes its computation meets, written out: what its results are kept by. */
    private fun Ledger.givenOf(feature: Feature, run: Run, outside: Outside): String {
        val read = referencedNames(feature).filter { it in run.parameters }.sorted().map { "$it=${run.parameters.getValue(it).key}" }
        // A pattern repeats what its source made, and an instance what its element made, so each is recomputed when that is.
        val repeated = feature.definition.repeated?.let(::resultOf)
        val around = run.linksRead(feature).map { it.body }.filter { it !in bodies && it in outside.bodies }
            .map { "$it=${outside.identities[it]}" }
        val seen = if (outside.bodies.isEmpty()) bodies else outside.bodies + bodies
        val sketched = run.sketchPartsOf(feature, seen.laidOutView())
        val placed = run.placements.of(run.part.standsIn(feature))
        // The key is all that decides the result, written out, and is written out again only where some part of that is another.
        // The feature's id is part of it: what it makes is named after it, so another feature defined as it once was, as a
        // block moved to where another stood, makes volumes of its own, never the other's (CutterScenarioTest).
        // A sketch is written out as its own key writes it: as it prints, it was most of a drag step's key.
        val definition = (feature.definition as? SketchFeature)?.let { "sketch " + fronts.sketchTexts.of(feature.id, it.sketch) }
            ?: feature.definition
        // A fillet is made with the fillet rows it meets ([joins]): their edges and sizes decide what it makes too.
        val joined = run.takeIf { joinable(feature) && feature.id in it.meeting }?.let {
            (it.joined ?: joinedOf(it.part, it.parameters, ::referencedNames).also { met -> it.joined = met })[feature.id]
        }
        val parts = listOf(
            feature.id, definition, feature.apart, read, sketched, feature.faceRotations, feature.faceLocations,
            run.datumKeyOf(feature),
            repeated, around, placed, standingOf(feature), joined, feature.definition is BlendFeature && run.driven(feature),
        )
        return fronts.stepKeys.written(feature.id, feature.id.toString(), parts)
    }

    /** What [feature] makes of the volumes so far, as [given] decides it: a kept result that holds of them, or one computed. */
    private fun Ledger.found(feature: Feature, run: Run, given: String, outside: Outside): Remembered<Computed> {
        val names = fronts.namesOf(run.part, feature)
        around = run.around(feature.id)
        run.checkWanted()
        val results = cache[given].orEmpty()
        // The names of what it reads decide only what it says: a result that says nothing stands through a rename.
        val known = known(results.filter { it.made.saysNothing || it.named == names }, tolerance.linear) { did.resultsChecked++ }
            ?: lent(given, names, this)
        val input = if (run.preview != null && feature.definition is BlendFeature) PreviewBodies.Source(stateOwner, state) else null
        return known ?: watching(tolerance.linear, input).let { watched ->
            did.computations++
            val computed = Computation(feature, run, watched, ::volumesOf, outside.bodies, outcomes).result().let {
                if (feature.apart) it.apart(feature.id, bodies.laidOutView(), tolerance) else it
            }.namingAmong(bodies)
            val said = if (computed.saysNothing) "" else "|$names"
            Remembered(digestKey(given, "${watched.seen.joinToString()}$said"), watched.seen.toList(), computed, names).also {
                // A refit and everything made after it belong only to this run, even if it is superseded.
                if (!run.provisional) cache.getOrPut(given, ::ArrayList).add(it)
            }
        }
    }

    /** [result], what [feature] makes as [given] decides it, taken into the volumes so far. */
    private fun Ledger.apply(feature: Feature, run: Run, given: String, result: Remembered<Computed>) {
        run.consulted += result.key
        result.made.datum?.let { run.datums[feature.id] = it }
        did.targetsTold += (result.made.outcome as? FeatureOutcome.Done)?.targets?.decisions?.size ?: 0
        val before = if (later != null) stoodAs(result.made.bodies.keys + result.made.removed) else emptyMap()
        val key = result.key.hashCode().toString()
        record(feature.id, result.made.among(bodies.keys, feature), if (run.provisional) "preview $key" else key)
        run.solver.madeAmong(feature, bodies.laidOutView(), result.made.bodies.keys)
        left(OrderStep.Apply(feature.id), result.leads, { result.made.bodies.keys + result.made.removed }) { ++states }
        later?.saw(feature.id, result.seen + linksSeen(run, feature.id, identities), result.made, before)
        used += result.key
        givens[feature.id] = given
        met[feature.id] = result.seen.makersMet()
    }

    /** Parameter names a feature's expressions or script read; a sketch a feature sweeps reads its own. */
    fun referencedNames(feature: Feature): Set<String> {
        val read = fronts.names.of(feature.id, feature.definition) { feature.definition.namesRead(scripts) }
        val standing = feature.namesStanding
        return if (standing.isEmpty()) read else read + standing
    }

    /** One feature computed against the parameter values and the bodies the features before it left. */
    private inner class Computation(
        private val feature: Feature,
        private val run: Run,
        private val bodies: Watched,
        private val volumesOf: (FeatureId) -> List<Volume>,
        private val outside: Map<BodyId, Volume>,
        private val outcomes: Map<FeatureId, FeatureOutcome>,
    ) : Measures {
        private val turning get() = Turning(run.part, run.datums, place, this, preview)
        private val preview get() = run.preview?.step(feature.id, tolerance)

        // The targets its volume acts on, found as any volume's are, a composite element's too.
        private val targeting by lazy { Targeting(bodies, feature.id, run.part, tolerance) }

        // What it names its faces and edges after: a linked copy, as one Clone for each interaction makes, by the
        // feature it copies, so what follows finds them as it found them before the copy was made.
        private val named = (feature.link?.source ?: feature.id).value

        /**
         * The bodies a link finds its face among: this scope's, then those around it; a volume an element's Combine
         * children took into another found as the one that took it in, its faces there by their names.
         */
        private val linkable: Map<BodyId, Body> by lazy { Linkable(outside.besides(bodies), bodies) }

        private val parameters = run.parameters

        // Where this feature's scope stands: what it places by its own numbers is placed from there.
        private val place = run.placements.of(run.part.standsIn(feature))

        /**
         * What the feature makes. Whatever its computation throws is its own problem, said of it by name, and the model
         * before it stands: a fault in computing one feature never takes the evaluation with it.
         */
        fun result(): Computed = runCatching {
            computed().let { if (it.outcome is FeatureOutcome.Done) it.turned() else it }
        }.getOrElse {
            Computed(emptyMap(), emptyList(), FeatureOutcome.Failed(Names.inProblem(run.part, problemOf(it).copy(feature = feature.id))))
        }

        /**
         * This with the turns of faces folded into the feature made, as it is made (regression case 616), each where its
         * solid stands; then standing where the feature's location and rotation put what it makes. A cutting plane's put
         * the plane alone: the pieces it leaves stay where the volume stood.
         */
        private fun Computed.turned(): Computed = withStanding(feature, tolerance) { solids, own ->
            turning.folded(feature, solids, tolerance, own)
        }
            .let { folded ->
                if (!feature.moved || feature.definition.datum != null) {
                    folded
                } else {
                    folded.carriedBy(feature, { feature.ownMotionIn(place, parameters, linkable, run.datums) }) {
                        folded.withSolids { solids -> turning.standing(feature, solids, linkable) }
                    }
                }
            }

        private fun computed(): Computed = when (val definition = feature.definition) {
            is CodeFeature -> runScript(definition)
            // A distance or angle of 0 is where its tool starts, before it is dragged or typed: it makes and changes
            // nothing, and is no failure.
            is ExtrudeFeature -> if (definition.runs0(::length)) nothingOf(definition, linkable, run.part) else extrude(definition)
            is SketchFeature -> error("a sketch is solved before features apply, never as one")
            // Faces moved, deleted, held or hollowed where each solid stands: what a size decides no rigid motion changes.
            is FaceMoveFeature -> modifiedVolumes(
                bodies.facesMoved(run.part, definition, length(definition.distance, "distance"), turning, tolerance, preview),
            )
                .goingAs(definition, bodies.standing, tolerance)
            is FaceConstraintFeature -> modifiedVolumes(
                bodies.held(
                    run.part,
                    definition,
                    if (definition.holds.sized) length(definition.distance, definition.holds.word) else 0.0,
                    tolerance,
                ),
            )
            is FaceDeleteFeature ->
                modifiedVolumes(bodies.carrying(run.part.deletedFaces(definition, bodies.standing, tolerance) { throw FeatureFailure(it) }))
            is BlendFeature -> blend(definition)
            is ShellFeature -> shelled(definition, bodies, named, parameters)
            is DraftFeature -> drafted(definition, bodies, parameters, turning.neutralOf(definition, linkable), preview)
            is RevolveFeature -> revolve(definition)
            is SweepFeature -> sweep(definition)
            is LoftFeature -> loft(definition)
            is PatternFeature -> pattern(definition)
            is MirrorFeature -> mirror(definition)
            is PlaneCutFeature -> planeCut(definition)
            is ConstructionFeature, is ImageFeature -> construction(feature, run, bodies)
            is ImportedFeature -> if (definition.fromFile) imported(definition, feature.id, moved(definition)) else shaped(definition)
        }

        private fun runScript(definition: CodeFeature): Computed {
            val language = scripts ?: throw FeatureFailure(Problem("this evaluator has no script language to run code with"))
            // What it makes stands at its origin, the script's own zero, from where its scope stands.
            val (x, y, z) = definition.origin.zip(AXIS_NAMES) { expression, axis -> length(expression, "origin $axis") }
            val at = place after Transform.translation(Vec3(x, y, z))
            val faces = facesOf(definition.inputs, linkable, at)
            val coordinates = coordinatesOf(faces)
            val script = when (val run = language.run(definition.source, parameters, faces)) {
                is Checked.Accepted -> run.value
                is Checked.Rejected -> run.diagnostics.first().let { throw FeatureFailure(Problem(it.message, source = it.span)) }
            }
            val declared = script.declarations.parameters.fold(emptyMap<String, Quantity>()) { values, parameter ->
                values + (parameter.name to value(parameter.value, parameter.span) { values[it] ?: coordinates[it] ?: parameters[it] })
            }
            val sketches = outlinesOf(definition, at)
            val made = script.declarations.bodies.associate { body ->
                val paths = body.solid.pathsRead().associateWith { step ->
                    run.scriptPath(definition, step, linkable, tolerance.linear, at)
                }
                BodyId.of(feature.id, body.name) to
                    build("$named/", body.solid, body.span, sketches, paths) { declared[it] ?: coordinates[it] ?: parameters[it] }
                        .placedAt(at)
            }
            val applied = when (val operation = definition.operation) {
                Operation.NewBody -> Computed(made.asVolumes(), emptyList(), FeatureOutcome.Done(created = made.keys.toList()))
                // The volumes it makes added into the one it acts with.
                else -> made.values.reduceOrNull { sum, next ->
                    kernel(Booleans.union(sum, next, tolerance))
                }?.let { operate(operation, turning.acting(feature, it, linkable)) }
                    ?: noVolume(operation, definition.source) { language.makesVolume(it, parameters, faces) }
            }
            return applied.with(declared, script, handlesOf(feature.id, script, made))
        }

        /**
         * What finds the outline of each of [code]'s sketch and face inputs: the regions of the sketch bound to it, solved,
         * or the region of the face, in every piece it is split into; where they lie from [at], the script's own zero.
         * Once each, as the script asks for it.
         */
        private fun outlinesOf(code: CodeFeature, at: Transform): (String) -> SketchShape {
            val found = LinkedHashMap<String, SketchShape>()
            return { input ->
                found.getOrPut(input) {
                    val shape = code.inputs[input]?.let { link ->
                        val (frame, profiles) = frozen(
                            link.faces(linkable).map { kernel(Prisms.outline(it)) }.ifEmpty {
                                throw InstructionFailure("the face '$input' reads is not there")
                            },
                        ).profiles()
                        SketchShape(frame, profiles.map { SketchRegion("", it, filled = true) })
                    } ?: code.sketches[input]?.let { sketchShapeOf(it, run, linkable) }
                        ?: throw InstructionFailure("no sketch is picked for '$input': pick one in the inspector")
                    shape.copy(frame = shape.frame.transformed(at.inverse()))
                }
            }
        }

        private fun build(
            scope: String,
            solid: Solid,
            span: Span?,
            sketches: (String) -> SketchShape = NO_SKETCHES,
            paths: Map<Solid.Pattern.Step.Path, SweepPath> = emptyMap(),
            values: (String) -> Quantity?,
        ): Body = try {
            val builds = if (run.provisional) InstructionCache(tolerance) else instructions
            builds.build(scope, solid, values, sketches, paths)
        } catch (failure: InstructionFailure) {
            throw failure.at(span)
        }

        private fun extrude(definition: ExtrudeFeature): Computed {
            if (definition.extent is Extent.ThroughAll && definition.operation.let { it is Operation.NewBody || it is Operation.Add }) {
                throw FeatureFailure(
                    Problem(
                        "an extrusion without end can cut or intersect, but not make or add a volume: a volume has an end",
                        remedy = "give it a distance, or make it cut or intersect",
                    ),
                )
            }
            val (made, swept) = when (val profile = definition.profile) {
                is ProfileDefinition.Face -> linked(profile.link, definition)
                // An outline frozen from a sketch sweeps as the sketch's regions did, so its faces keep their names.
                is ProfileDefinition.Frozen -> profile.profiles().let { (frame, regions) ->
                    Volume.of(
                        if (profile.from is Link.Sketch) regionsSwept(regions, frame, definition) else prisms(frame to regions, definition),
                    )
                } to null
                else -> Volume.of(sweep(definition)) to null
            }
            val computed = made(definition.operation, made)
            return if (swept == null) computed else computed.sweeping(swept)
        }

        /**
         * The flat face [link] finds among the bodies so far, in all the pieces later features split it into, swept by
         * [definition]'s distance along its outward normal where the face's solid stands, kept under that solid's motion;
         * with the outline it swept in the part, as unlinking would keep it. While the face is not there the extrusion
         * waits, its link as it was.
         */
        private fun linked(link: FaceLink, definition: ExtrudeFeature): Pair<Volume, ProfileDefinition.Frozen> {
            val (faces, on) = link.facesStanding(linkable)?.takeIf { it.first.isNotEmpty() } ?: throw FeatureFailure(
                Problem(
                    "the face it extrudes${FaceLetters.gone(run.part, link)} is not there now",
                    remedy = "bring the face back, or unlink the extrusion to keep its shape where it last was",
                ),
            )
            val standing = frozen(faces.map { kernel(Prisms.outline(it)) })
            return on.volume(prisms(standing.profiles(), definition)) to standing.carried(on)
        }

        /** The regions of [outline] swept by [definition]'s distance along their plane's normal, added together. */
        private fun prisms(outline: Pair<Frame, List<Profile>>, definition: ExtrudeFeature): Body {
            if (definition.extent != Extent.Distance) {
                throw FeatureFailure(
                    Problem(
                        "an extrusion from a face runs its own distance; without end or up to a plane are not built for it yet",
                        remedy = "give it a distance",
                    ),
                )
            }
            val distance = length(definition.distance, "distance")
            val (frame, profiles) = outline
            return profiles.map { kernel(Prisms.of(frame, it, distance, named, tolerance)) }
                .reduce { sum, next -> kernel(Booleans.union(sum, next, tolerance)) }
        }

        private fun rimBlend(standing: Map<BodyId, Volume>, definition: BlendFeature, sizeAt: (FaceReference?) -> BlendSizes): Computed? {
            val entry = standing.entries.singleOrNull() ?: return null
            return applyRimBlend(entry, definition, named to tolerance, sizeAt, ::kernel)
        }

        /** Rounds or bevels the edges the feature names, those round the faces it names and those of its volumes. */
        private fun blend(definition: BlendFeature): Computed {
            // Acting on nothing, as while its tool is open with every pick taken out, it changes nothing: no failure.
            if (definition.isEmpty) return NOTHING_MADE
            val word = definition.shape.sizeWord
            val sizeAt = { at: FaceReference? ->
                val first = length(definition.sizeAt(at), word)
                BlendSizes(first, if (definition.shape == BlendShape.CHAMFER) length(definition.secondAt(at), word) else first)
            }
            // A blend of a file's solid it holds is the file's own at the file's size; at another it is taken off and made anew.
            // Only the volumes it names an edge of, or holds a blend of, are read: an edit of any other leaves it as it was.
            // A full round the row asks at the file's own size follows its walls where an edit moved them.
            val files = { run.part.fileSolidsNamedBy(definition) { stepFiles.solidsOf(it) } }
            val heldIn = HeldBlends(definition, tolerance, run.blendRows, files)
            val scope = run.preview?.volumesFor(feature.id)?.takeIf { definition.shape == BlendShape.FILLET && definition.edgeFillet }
            val names = if (scope == null) emptySet() else heldIn.facesRead()
            val standing = bodies.havingVolumes("edges or held blends of $definition", scope, names) { id, volume ->
                blendedEdges(definition, id, volume.solid).isNotEmpty() || heldIn.of(volume.solid).isNotEmpty() ||
                    volume.closed?.appliesTo(volume.solid, id, definition) == true
            }
            return rimBlend(standing, definition, sizeAt) ?: blendEdges(standing, definition, heldIn, sizeAt).withRuns(heldIn)
        }

        private fun blendEdges(
            standing: Map<BodyId, Volume>,
            definition: BlendFeature,
            heldIn: HeldBlends,
            sizeAt: (FaceReference?) -> BlendSizes,
        ): Computed {
            val touched = standing.mapValues { it.value.solid }
            val on = sizeAt(null).let { size ->
                val driven = run.driven(feature)
                touched.mapValues { (id, body) ->
                    val moved = if (driven) null else standing.getValue(id).rolled
                    kernel(heldIn.offWhereResized(body, size.first, size.second, moved))
                }
            }
            // Where a file's solid holds the row's blends, an edge between the same faces that the file left sharp is no
            // edge of the row's: the file's solid stands as the file has it, and only what a resize takes off is made anew.
            val filed = touched.mapValues { (id, body) ->
                if (heldIn.of(body).isEmpty() && !heldIn.heldOnFile(body)) emptySet() else blendedEdges(definition, id, body).toSet()
            }
            // On the volume as it stands those edges are themselves; on one a resize made anew, those lying where they lay.
            val blending = on.blending(definition).mapValues { (id, edges) ->
                val sharp = filed[id].orEmpty()
                if (on[id] === touched[id]) {
                    edges.filterNot { it in sharp }
                } else {
                    val places = sharp.map { it.midpoint }
                    edges.filter { edge -> places.none { it.distanceTo(edge.midpoint) <= tolerance.linear } }
                }
            }.filterValues { it.isNotEmpty() }
            madeWithAnother(blending)?.let { return it }
            // A resize can use up the face between two of the row's fillets, whose own faces then stand beside each other.
            val heldOn = on.mapValues { (id, body) -> heldIn.of(body).ifEmpty { heldIn.stillOn(body, touched.getValue(id)) } }
            val held = heldStill(definition, on, touched, blending.keys) { heldOn.getValue(it).isNotEmpty() }
            // The file's own blends the row holds at the file's size: their faces are the row's to size.
            val heldFaces = on.flatMap { (id, body) -> heldOn.getValue(id).flatMap { blend -> blend.besides(body) } }.toMap()
            if (blending.isEmpty()) {
                return unblended(
                    definition,
                    held.standingAs(standing),
                    heldFaces,
                    filed.values.any { it.isNotEmpty() } || (held.isEmpty() && heldIn.heldOnAnyFile()),
                ) { bodies.movedAway(run.part, definition) }
            }
            val (results, grown) = heldIn.madeOrGrown(blending.keys.associateWith(touched::getValue), on, sizeAt(null).first) { id, body ->
                connected(id, body, blending.getValue(id), sizeAt(null).first)
                    ?: forkedBlend(definition, id, body, sizeAt) { on, its, by ->
                        val edges = run.part.withRoundsBetween(on, feature, its, tolerance)
                        val step = preview?.takeIf { standing.size == 1 }
                        kernel(definition.blendOf(on, edges, by, named, tolerance, resized = body !== touched.getValue(id), preview = step))
                    }
            }
            // A file's fillets the row made at its size under the blends laid over them are made already ([HeldBlends.offWhereResized]).
            val made = results + held.filter { (id, body) -> body !== touched[id] }
            val outcome = FeatureOutcome.Done(modified = made.keys.toList(), held = heldFaces + grown)
            return Computed(made.standingAs(standing), emptyList(), outcome)
        }

        /** The other fillet rows that [feature], a fillet, is made together with where their edges meet ([joins]). */
        private val joining: List<Feature> get() = run.meeting.of(feature.id)

        /**
         * The volumes this fillet row was already made on, together with a row met before it ([connected]), where none
         * of its edges is left: those volumes as they stand, its faces on them named after it. Null otherwise.
         */
        private fun madeWithAnother(blending: Map<BodyId, List<Edge>>): Computed? {
            if (blending.isNotEmpty() || !joinable(feature)) return null
            val made = bodies.volumes.filterValues { volume -> volume.solid.faces.any { it.name.value.startsWith("$named[") } }
            return made.takeIf { it.isNotEmpty() }?.let(::modifiedVolumes)
        }

        /**
         * [body], [id], with this fillet row's edges [own] rounded by [radius] together with those of every other fillet row
         * not yet made whose edges meet them at a corner, or meet those, each by its own radius: fillets that meet are
         * made as one, whatever order their rows stand in, so a corner of three of one radius is a ball. A row of another
         * radius than one it meets in a corner of three waits for its turn ([madeInTurn]). Each fillet's face is named after
         * its row; a corner after the first of the rows. Null where no other row meets them, or where they cannot be made
         * together: then each row is made on its own, in turn.
         */
        private fun connected(id: BodyId, body: Body, own: List<Edge>, radius: Double): Body? {
            val active = joiningEdges(body, own, radius) ?: return null
            val corner = (feature.definition as BlendFeature).corner
            val others = joining.filter { other ->
                (other.definition as BlendFeature).corner == corner && body.faces.none { it.name.value.startsWith("${other.id.value}[") }
            }.mapNotNull { other ->
                waitingEdges(id, body, other)?.let { other to it }
            }
            val separate = madeInTurn(others + (feature to active)) { sizeOf(it, radius) }
            val waiting = others.filterNot { (row, _) -> row in separate }
            val ends = { edges: List<Edge> -> edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) } }
            val group = generateSequence(listOf(feature to active)) { found ->
                val reached = ends(found.flatMap { it.second })
                found +
                    waiting.filter { (other, edges) ->
                        found.none { it.first === other } && (meets(other, edges, reached) || passes(body, found, other, edges, radius))
                    }
            }.zipWithNext().first { (before, after) -> before.size == after.size }.first
            if (group.size == 1) return null
            val radii = LinkedHashMap<Edge, Double>()
            val owner = LinkedHashMap<Edge, Feature>()
            group.forEach { (row, edges) ->
                val size = sizeOf(row, radius)
                edges.filter { it !in radii }.forEach {
                    radii[it] = size
                    owner[it] = row
                }
            }
            val held = owner.earlierOutside(Blends.passingAcross(body, radii, tolerance), feature)
            val made = corner.filletsTogether(body, radii, held, named, tolerance) ?: return null
            val first = group.minBy { run.part.featurePlaces.getValue(it.first.id) }.first.id.value
            return made.namedAfterFillets(body, owner, named, first)
        }

        private fun joiningEdges(body: Body, edges: List<Edge>, radius: Double): List<Edge>? {
            if (!joinable(feature) || radius <= 0.0 || joining.isEmpty()) return null
            return edgesToRound(body, feature, edges, radius).takeIf { it.isNotEmpty() }
        }

        private fun waitingEdges(id: BodyId, body: Body, other: Feature): List<Edge>? {
            val edges = blendedEdges(other.definition as BlendFeature, id, body).ifEmpty { return null }
            val size = radiusOf(other).takeIf { it > 0.0 } ?: return null
            return edgesToRound(body, other, edges, size).takeIf { it.isNotEmpty() }
        }

        private fun edgesToRound(body: Body, row: Feature, edges: List<Edge>, radius: Double): List<Edge> =
            run.part.withRoundsBetween(body, row, filletedEdges(body, edges, radius, tolerance), tolerance)

        private fun radiusOf(row: Feature): Double = length((row.definition as BlendFeature).size, "radius")

        /** The radius of fillet row [row]: [own] for this row, as it is being made. */
        private fun sizeOf(row: Feature, own: Double): Double = if (row === feature) own else radiusOf(row)

        /**
         * Whether fillet row [row], of [edges], rounds one edge of a step of [body] whose other edge a row of [found]
         * rounds, so large together that they pass each other on the face between: they run into each other across it.
         * Asked of those rows' edges alone.
         */
        private fun passes(body: Body, found: List<Pair<Feature, List<Edge>>>, row: Feature, edges: List<Edge>, own: Double): Boolean {
            val size = radiusOf(row).takeIf { it != 0.0 } ?: return false
            val radii = found.flatMap { (other, theirs) -> theirs.map { it to sizeOf(other, own) } }.toMap() + edges.associateWith { size }
            return Blends.passingAcross(body, radii, tolerance).any { (convex, concave) -> (convex in edges) != (concave in edges) }
        }

        /** Whether fillet row [row], of [edges], comes to a corner in [reached]: one of radius 0 rounds nothing there. */
        private fun meets(row: Feature, edges: List<Edge>, reached: Set<Vertex>): Boolean =
            edges.any { it.startVertex in reached || it.endVertex in reached } && radiusOf(row) != 0.0

        /**
         * Copies of what feature [definition]'s source made or acted with, moved by each step of its placement, made
         * into new bodies, or added into one volume that acts as its operation says. Each copy's faces are named after
         * the pattern and its place in it, then the source's own names.
         */
        private fun pattern(definition: PatternFeature): Computed {
            val volume = definition.body?.let { bodies.volume(it) ?: Volume.of(wholeBody(it)) } ?: repeated(definition.source)
            val count = copiesOf(definition.count, parameters)
            val grid = Repeats.grid(steps(definition.placement, count), definition.across, count, this)
            val copies = grid.mapIndexed { index, step -> index + 2 to step }.filter { (place, _) -> place !in definition.unlinked }
                .map { (place, step) ->
                    BodyId.of(feature.id, "$place") to carriedVolume(volume, step) { FaceName("$named.$place.${it.value}") }
                }
            val made = placed(definition.operation, copies)
            val done = made.outcome as? FeatureOutcome.Done ?: return made
            return made.ending(done.copy(moves = grid))
        }

        /** [copies] made into new bodies, or added into one volume that acts as [operation] says. */
        private fun placed(operation: Operation, copies: List<Pair<BodyId, Volume>>): Computed = when (operation) {
            Operation.NewBody -> Computed(copies.toMap(), emptyList(), FeatureOutcome.Done(created = copies.map { it.first }))
            else -> operate(operation, Repeats.added(copies.map { it.second.laidOutOnce() }, ::union))
        }

        /** Body [id] as the features before this one left it, for a pattern or a mirror to repeat whole. */
        private fun wholeBody(id: BodyId): Body = bodies[id] ?: throw FeatureFailure(
            Problem(
                "the volume it repeats, ${Names.quotedBody(run.part, id)}, is not there",
                remedy = "repeat a volume that is there, or the element that made it",
            ),
        )

        /**
         * What feature [source] made or acted with, as one volume, for a pattern or a mirror to repeat ([addedUp]): its one
         * volume as it stands, or all of them added up, nothing laid out where they are carried alike.
         */
        private fun repeated(source: FeatureId): Volume =
            volumesOf(source).takeIf { it.isNotEmpty() }?.addedUp(::union) ?: throw FeatureFailure(
                Problem(
                    "${Names.quoted(run.part, "the element", source)} it repeats made nothing to repeat",
                    remedy = "repeat an element that makes or acts with a volume",
                ),
            )

        /**
         * What feature [definition]'s source made or acted with, reflected in its plane, made into a new body or acting as
         * its operation says. The image's faces are named after the mirror, then the source's own names.
         */
        private fun mirror(definition: MirrorFeature): Computed {
            val source = definition.body?.let { bodies.volume(it) ?: Volume.of(wholeBody(it)) } ?: repeated(definition.source)
            val image = source.withSolid(source.solid.renamed { FaceName("$named.${it.value}") })
            return made(definition.operation, image.carriedBy(reflectionIn(definition.plane)))
        }

        /** The reflection in [plane]: a principal plane through its origin, a construction plane, or a flat face's. */
        private fun reflectionIn(plane: PlaneReference): Transform =
            turning.frameOf(plane, linkable).let { Transform.reflection(it.origin, it.z) }

        /** [first] and [second] added together. */
        private fun union(first: Body, second: Body): Body = kernel(Booleans.union(first, second, tolerance))

        private fun edgesAt(edge: EdgeReference) = pathEdgesOf(edge, linkable, outcomes)

        /** The motion of each copy from the source, the first copy's first. */
        private fun steps(placement: Placement, count: Int): List<Transform> = when (placement) {
            is Placement.Along -> Repeats.along(
                placement.along?.let { (lineNamed(it, bodies, run.datums) ?: throw FeatureFailure(noLine())).direction.normalized() }
                    ?: AXES.getValue(placement.axis),
                length(placement.spacing, "spacing"),
                count,
            )
            is Placement.Around -> {
                val (x, y, z) = placement.origin.zip(AXIS_NAMES) { expression, axis -> length(expression, "origin $axis") }
                val line = placement.about?.let { lineNamed(it, bodies, run.datums) ?: throw FeatureFailure(noLine()) }
                    ?: Line(place.point(Vec3(x, y, z)), place.direction(AXES.getValue(placement.axis)))
                Repeats.around(line.direction, line.origin, angle(placement.angle, "angle"), count, tolerance.angular)
            }
            is Placement.Path -> pathSteps(
                sweptPath(placement.path, null, tolerance.linear, ::edgesAt) { run.patternPath(it, linkable, tolerance.linear) }
                    .let { if (placement.reversed) it.reversed() else it },
                placement.distance?.let { length(it, "distance") },
                count,
                placement.follows,
                tolerance,
            )
        }

        /** The targets cut by [definition]'s plane: the side cut away is a box past every body there, cut as any volume is. */
        private fun planeCut(definition: PlaneCutFeature): Computed {
            val frame = turning.frameOf(definition.plane, linkable, "cuts with")
            val away = if (definition.flipped) -frame.z else frame.z
            val tool = kernel(HalfSpace.beyond(frame.origin, away, bodies.values, named, tolerance))
            return operate(definition.operation, tool)
        }

        /** [operation] applied with [tool] as the feature's volume to the targets its scope picks. */
        private fun operate(operation: Operation, tool: Body): Computed = targeting.operate(operation, tool)

        /** The solid the extrusion sweeps: its instruction, built as a script's would be, or the regions of its sketch. */
        private fun sweep(definition: ExtrudeFeature): Body = when (val read = definition.instruction(named)) {
            is Checked.Accepted -> {
                val reach = targetOf(definition.extent)?.let { reachTo(extrusionFrame(definition), it, footprintOf(definition), tolerance) }
                // Built at its own origin, then placed where its scope stands, before what it reaches is cut away.
                val drawn = reaching(definition, read.value, reach)
                val made = { solid: Solid -> build("", solid, null) { parameters[it] }.placedAt(place) }
                val swept = made(drawn).let { tool -> begunBehind(definition, read.value, reach, tool)?.let(made) ?: tool }
                cutBeyond(swept, reach, named, tolerance)
            }
            is Checked.Rejected -> throw FeatureFailure(Problem(read.diagnostics.first().message))
            null -> sketched((definition.profile as ProfileDefinition.Sketched).sketch, definition)
        }

        /** The solid [definition]'s shape makes, built at its own origin and placed where its element stands, then made or applied. */
        private fun shaped(definition: ImportedFeature): Computed {
            val solid = when (val read = definition.instruction(named)) {
                is Checked.Accepted -> build("", read.value, null) { parameters[it] }.placedAt(place)
                is Checked.Rejected -> throw FeatureFailure(Problem(read.diagnostics.first().message))
            }
            return made(definition.operation ?: Operation.NewBody, solid)
        }

        /** [extrusion] as far as [definition]'s extent takes it: its own distance, up to a construction plane, or past every body there. */
        private fun reaching(definition: ExtrudeFeature, extrusion: Solid.Extrusion, reach: ExtrusionReach?): Solid {
            val extent = definition.extent.takeUnless { it == Extent.Distance } ?: return extrusion
            if (reach != null) return extrusion.copy(distance = exactly(reach.distance))
            val frame = extrusionFrame(definition)
            val (offset, distance) = reachOf(frame, (extent as Extent.ThroughAll).direction)
            val swept = extrusion.copy(distance = millimetres(distance))
            val moved = frame.z * offset.toDouble()
            return if (offset == 0L) swept else Solid.Moved(swept, Point(millimetres(moved.x), millimetres(moved.y), millimetres(moved.z)))
        }

        /** [extrusion], which swept [tool] from the plane it is drawn in, begun as far behind it as it opens; null where it does there. */
        private fun begunBehind(definition: ExtrudeFeature, extrusion: Solid.Extrusion, reach: ExtrusionReach?, tool: Body): Solid? {
            val distance = reach?.distance ?: length(definition.distance, "distance")
            val frame = extrusionFrame(definition)
            val behind = bodies.openedBehind(definition, tool, frame, distance, tolerance).takeIf { it > 0.0 } ?: return null
            val from = if (distance < 0.0) behind else -behind
            val moved = frameOn(definition.plane, Vec3.ZERO).z * from
            return Solid.Moved(
                extrusion.copy(distance = exactly(distance - from)),
                Point(exactly(moved.x), exactly(moved.y), exactly(moved.z)),
            )
        }

        /** Where an imported solid goes: where its file's assemblies put it, then by its origin and the elements it is in. */
        private fun moved(definition: ImportedFeature): Transform? {
            val placing = definition.placing?.let(::motionOf)
            val (x, y, z) = definition.origin.zip(AXIS_NAMES) { expression, axis -> length(expression, "origin $axis") }
            val move = (place after Transform.translation(Vec3(x, y, z))).takeUnless { it == Transform.IDENTITY }
            // A solid standing where its file put it is the solid read, never a copy moved by nothing.
            return when {
                placing == null -> move
                move == null -> placing
                else -> move after placing
            }?.takeUnless { it == Transform.IDENTITY }
        }

        /** The plane an extrusion's profile is drawn in. */
        private fun extrusionFrame(definition: ExtrudeFeature): Frame {
            val (x, y, z) = definition.origin.zip(AXIS_NAMES) { expression, axis -> length(expression, "origin $axis") }
            return frameOn(definition.plane, Vec3(x, y, z)).transformed(place)
        }

        /** Points round a rectangle's or a circle's profile: its corners, or the corners of the square round the circle. */
        private fun footprintOf(definition: ExtrudeFeature): List<Vec3> {
            val frame = extrusionFrame(definition)
            val flat = when (val profile = definition.profile) {
                is ProfileDefinition.Rectangle -> (length(profile.width, "width") to length(profile.height, "height")).let { (w, h) ->
                    listOf(Vec2(0.0, 0.0), Vec2(w, 0.0), Vec2(w, h), Vec2(0.0, h))
                }
                else -> radiusOf(profile)?.let { length(it, "radius") }?.let { r ->
                    listOf(Vec2(-r, -r), Vec2(r, -r), Vec2(r, r), Vec2(-r, r))
                } ?: listOf(Vec2(0.0, 0.0))
            }
            return flat.map { frame.toWorld(Vec3(it.x, it.y, 0.0)) }
        }

        /** The plane an extent runs up to: a construction plane, or a linked flat face's; null for one that runs its distance or without end. */
        private fun targetOf(extent: Extent): Pair<Frame, String>? = when (extent) {
            Extent.Distance, is Extent.ThroughAll -> null
            is Extent.UpTo -> (
                (run.datums[extent.plane] as? DatumGeometry.Plane)?.frame ?: throw FeatureFailure(
                    Problem(
                        "${Names.quoted(run.part, "the construction plane", extent.plane)} it runs up to is not there",
                        remedy = "choose another plane, or restore that one",
                    ),
                )
                ) to Names.quoted(run.part, "the construction plane", extent.plane)
            is Extent.UpToFixed -> extent.plane.frame().transformed(place) to "the plane it was fixed at"
            is Extent.UpToFace -> {
                val faces = extent.link.faces(linkable)
                // The face by the model's name for it, which the evaluation names as a user calls it, lit where it is.
                val face = faces.firstOrNull()?.name
                val plane = faces.firstOrNull()?.surface as? dittocad.kernel.geometry.Plane ?: throw FeatureFailure(
                    if (face == null) {
                        Problem("the face it runs up to${FaceLetters.gone(run.part, extent.link)} is not there now", remedy = UP_TO_GONE)
                    } else {
                        Problem("${face.value} it runs up to is not flat; $CURVED_UP_TO", faces = listOf(face), remedy = UP_TO_FLAT)
                    },
                )
                plane.frame to faces.first().name.value
            }
        }

        /** The regions sketch [sketch] bounds, swept along its plane's normal as far as [definition]'s extent takes them. */
        private fun sketched(sketch: FeatureId, definition: ExtrudeFeature): Body {
            val (found, frame) = regionsOf(sketch)
            val chosen = (definition.profile as? ProfileDefinition.Sketched)?.regions
            val regions = found.swept(chosen).map { it.profile }
            if (regions.isEmpty()) {
                throw FeatureFailure(
                    Problem(
                        "none of the regions of ${Names.quoted(run.part, "the sketch", sketch)} it sweeps is there any more",
                        remedy = "pick the regions again",
                    ),
                )
            }
            return regionsSwept(regions, frame, definition)
        }

        /** [regions] drawn in [frame], swept along its normal as far as [definition]'s extent takes them. */
        // All an extrusion without end reads of the bodies is how far they reach: any may change while that stands.
        private fun reachOf(frame: Frame, direction: Direction) =
            bodies.measured("reach of ${frame.origin} along ${frame.z} $direction") { unbounded(frame, direction, it) }

        private fun regionsSwept(regions: List<Profile>, frame: Frame, definition: ExtrudeFeature): Body {
            val reach = targetOf(definition.extent)?.let { target ->
                reachTo(frame, target, regions.flatMap { footprintOf(it, frame) }, tolerance)
            }
            val (offset, distance) = when (val extent = definition.extent) {
                Extent.Distance -> 0L to length(definition.distance, "distance")
                is Extent.ThroughAll -> reachOf(frame, extent.direction).let { (from, along) -> from to along.toDouble() }
                is Extent.UpTo, is Extent.UpToFace, is Extent.UpToFixed -> 0L to checkNotNull(reach).distance
            }
            val draw = if (run.provisional) Sweeps(tolerance) else sweeps
            fun swept(from: Double, length: Double) = draw.swept(named, regions, frame.copy(origin = frame.origin + frame.z * from), length)
            val drawn = swept(offset.toDouble(), distance)
            val behind = bodies.openedBehind(definition, drawn, frame, distance, tolerance)
            val from = if (distance < 0.0) behind else -behind
            val tool = if (behind == 0.0) drawn else swept(from, distance - from)
            return cutBeyond(tool, reach, named, tolerance)
        }

        private fun regionsOf(sketch: FeatureId) = regionsOf(sketch, run, linkable)

        /**
         * The sketch's regions, those it picks or all, turned about its axis by its angle: one solid of them all, made,
         * cut, added or intersected as its operation says.
         */
        private fun revolve(definition: RevolveFeature): Computed {
            val (regions, frame, axis) = turned(definition)
            val angle = angle(definition.angle, "angle")
            val (point, direction) = axis
            // Where its turn handle reads it: the axis in the model, a point on it and its direction.
            val turn = frame.toWorld(Vec3(point.x, point.y, 0.0)) to (frame.x * direction.x + frame.y * direction.y).normalized()
            if (angle == 0.0) return NOTHING_MADE.ending(FeatureOutcome.Done(modified = emptyList(), turn = turn))
            if (angle < 0.0 || angle > Repeats.FULL_TURN + tolerance.angular) {
                throw FeatureFailure(
                    Problem(
                        "the angle '${definition.angle}' turns it ${if (angle < 0.0) "no way" else "past a full turn"}",
                        remedy = "turn it by more than nothing and at most a full turn, 360 deg",
                    ),
                )
            }
            val made = made(
                definition.operation,
                revolved(named, regions, frame, Axis2(point, direction), min(angle, Repeats.FULL_TURN)),
            )
            val done = made.outcome as? FeatureOutcome.Done ?: return made
            return made.ending(done.copy(turn = turn))
        }

        /** [solid] as the feature's volume: a body of its own, or what [operation] cuts from, adds to or intersects with its targets. */
        private fun made(operation: Operation, solid: Body): Computed = made(operation, Volume.of(solid))

        /** [volume] made into a new body, kept as it stands; or, as the tool, laid out once for the operation alone. */
        private fun made(operation: Operation, volume: Volume): Computed = when (operation) {
            Operation.NewBody -> BodyId.of(feature.id).let { id ->
                Computed(mapOf(id to volume), emptyList(), FeatureOutcome.Done(created = listOf(id)))
            }
            else -> operate(operation, turning.acting(feature, volume.laidOutOnce(), linkable))
        }

        /** A sketch's regions carried along a path of another sketch's curves or the part's edges, from where it meets their plane. */
        private fun sweep(definition: SweepFeature): Computed {
            val (regions, frame) = regionsIn(definition.profile, "a sweep carries", "carry")
            val whole = sweptPath(definition.path, frame, tolerance.linear, ::edgesAt) { curves ->
                run.freePath(curves, frame, linkable, tolerance.linear)
                    ?: sweepPathOf(curves, frame, regions.first(), run, linkable)
            }
            val made =
                made(definition.operation, sweptAlong(named, regions, frame, portioned(whole, definition.portion, parameters)))
            // How long the whole path is, for its portion handle to read a drag along it as a share of it.
            val done = made.outcome as? FeatureOutcome.Done ?: return made
            return made.ending(done.copy(path = whole.length))
        }

        /** One solid through a loft's profiles in their order, made, cut, added or intersected as its operation says. */
        private fun loft(definition: LoftFeature): Computed {
            if (!LoftFeature.runsThrough(definition.profiles.size)) {
                throw FeatureFailure(
                    Problem(
                        "a loft runs through two profiles or more",
                        remedy = "pick another sketch region or flat face for it to run through",
                    ),
                )
            }
            val profiles = definition.profiles.mapIndexed { index, profile ->
                val (regions, frame) = regionsIn(profile, "a loft joins", "join")
                val region = regions.singleOrNull() ?: throw FeatureFailure(
                    Problem(
                        "profile ${index + 1} of the loft has ${regions.size} regions, and it runs through one at each profile",
                        remedy = "pick one region there",
                    ),
                )
                region to frame
            }
            runsBetween(profiles.map { (_, frame) -> frame }, profiles.map { (region, _) -> region.holes.size })
            val sections = profiles.map { (region, frame) -> LoftSection.Planar(region, frame) }
            val made = made(definition.operation, kernel(Solids.loft(sections, named, tolerance = tolerance)))
            val done = made.outcome as? FeatureOutcome.Done ?: return made
            return made.ending(done.copy(profiles = profiles.map { (region, frame) -> frozen(listOf(frame to region)) }))
        }

        /** The regions [definition] turns, the plane they are drawn in, and its axis there: a sketch's, or a frozen outline's. */
        private fun turned(definition: RevolveFeature): Triple<List<Profile>, Frame, Pair<Vec2, Vec2>> {
            val (regions, frame) = regionsIn(definition.profile, "a revolve turns", "turn")
            val sketch = (definition.profile as? ProfileDefinition.Sketched)?.sketch
            val about = (definition.axis as? RevolveAxis.About)?.let { axis ->
                lineNamed(axis.about, bodies, run.datums)?.let { lineInPlane(it, frame, tolerance) } ?: throw FeatureFailure(notInPlane())
            }
            return Triple(regions, frame, about ?: sketch?.let { axisIn(it, definition.axis) } ?: fixedAxis(definition.axis))
        }

        /**
         * The regions [profile] names and the plane they are drawn in: a sketch's, or a frozen outline's. [does] says what
         * the feature does with them, as "a revolve turns", and [doing] asks for it, as "turn".
         */
        private fun regionsIn(profile: ProfileDefinition, does: String, doing: String): Pair<List<Profile>, Frame> {
            outlineOf(profile, does, linkable, run.part)?.let { return it.profiles().let { (frame, regions) -> regions to frame } }
            val sketched = profile as? ProfileDefinition.Sketched ?: throw FeatureFailure(
                Problem("$does a sketch's regions or an outline frozen from them", remedy = "$doing a sketch's regions"),
            )
            val (found, frame) = regionsOf(sketched.sketch)
            val regions = found.swept(sketched.regions).map { it.profile }
            if (regions.isEmpty()) {
                val sketch = Names.quoted(run.part, "the sketch", sketched.sketch)
                throw FeatureFailure(
                    Problem(
                        "none of the regions of $sketch it ${does.substringAfterLast(' ')} is there any more",
                        remedy = "pick the regions again",
                    ),
                )
            }
            return regions to frame
        }

        /** Where [axis] lies in sketch [sketch]'s plane: a point on it and its direction, in the sketch's coordinates. */
        private fun axisIn(sketch: FeatureId, axis: RevolveAxis): Pair<Vec2, Vec2> = when (axis) {
            is RevolveAxis.OfSketch, is RevolveAxis.Fixed, is RevolveAxis.About -> fixedAxis(axis)
            is RevolveAxis.Line -> {
                val drawn = (run.part.featureOrNull(sketch)?.definition as? SketchFeature)?.sketch
                val line = drawn?.curvesById?.get(axis.line) as? SketchCurve.Line
                val points = run.uses.solveOf(sketch, linkable)?.geometry?.points
                val start = line?.let { points?.get(it.start) }
                val end = line?.let { points?.get(it.end) }
                if (start == null || end == null || (end - start).length <= tolerance.linear) {
                    throw notALine(run.part, sketch)
                }
                start to (end - start)
            }
        }

        override fun length(expression: String, what: String): Double = measuredLength(expression, what, parameters)

        override fun angle(expression: String, what: String): Double = measured(expression, what, Dimension.ANGLE, parameters)

        override fun number(expression: String, what: String): Double = measured(expression, what, Dimension.NONE, parameters)

        override fun refuse(problem: Problem): Nothing = throw FeatureFailure(problem)
    }

    /**
     * [profiles] drawn in [frame] turned [angle] about [axis], in the frame's
     * coordinates: one solid of them all, each region's faces named [name], and after the region where
     * there are several.
     */
    private fun revolved(name: String, profiles: List<Profile>, frame: Frame, axis: Axis2, angle: Double): Body =
        united(name, profiles, onOneSide(profiles, axis)) { each, named -> Solids.revolve(each, frame, axis, angle, named, tolerance) }

    /** Sketch [sketch] as a script sweeps it: its regions, its plane and its lines, as solved. */
    private fun sketchShapeOf(sketch: FeatureId, run: Run, bodies: Map<BodyId, Body>): SketchShape {
        val (regions, frame) = regionsOf(sketch, run, bodies)
        val points = run.uses.solveOf(sketch, bodies)?.geometry?.points.orEmpty()
        val drawn = (run.part.featureOrNull(sketch)?.definition as? SketchFeature)?.sketch
        val lines = drawn?.curves.orEmpty().filterIsInstance<SketchCurve.Line>().mapNotNull { line ->
            val start = points[line.start] ?: return@mapNotNull null
            val end = points[line.end] ?: return@mapNotNull null
            line.id.value to (start to end)
        }.toMap()
        return SketchShape(frame, regions, lines)
    }

    /**
     * The regions sketch [sketch] bounds as [run] solved it among [bodies], each with its name, and its plane, or the
     * problem that keeps it from being swept.
     */
    private fun regionsOf(sketch: FeatureId, run: Run, bodies: Map<BodyId, Body>): Pair<List<SketchRegion>, Frame> {
        val computed = run.sketches[sketch]
        val frame = run.frameOf(sketch, bodies)
        val solved = run.uses.solveOf(sketch, bodies)?.takeIf { frame != null }?.on(checkNotNull(frame)) ?: throw FeatureFailure(
            computed?.problem?.let {
                Problem(
                    Message.of("${Names.quoted(run.part, "the sketch", sketch)} it sweeps could not be solved: ") + it.said,
                    fix = it.fix,
                )
            }
                ?: run.faceUnder(sketch)?.let { (made, _) ->
                    Problem(
                        "the face ${Names.quoted(
                            run.part,
                            "the sketch",
                            sketch,
                        )} is drawn on${FaceLetters.gone(run.part, made)} is not there, or is not flat",
                        remedy = "draw it on another face",
                    )
                }
                ?: Problem(
                    "${Names.quoted(run.part, "the sketch", sketch)} it sweeps is not there, or is suppressed",
                    remedy = "restore the sketch",
                ),
        )
        val found = solved.regions
        val problem = when {
            solved.conflicting.isNotEmpty() ->
                Problem(
                    "${Names.quoted(run.part, "the sketch", sketch)} it sweeps has constraints that cannot all hold",
                    remedy = "fix the sketch's conflict first",
                )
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

    /**
     * The path [along] names, as [run] solved its sketch among [bodies], for the kernel to carry [region], drawn in
     * [profile]'s plane, along: from where it meets that plane, or a problem where it does not.
     */
    private fun sweepPathOf(along: PathReference.Curves, profile: Frame, region: Profile, run: Run, bodies: Map<BodyId, Body>): SweepPath {
        val (path, drawn) = run.pathOf(along, bodies, tolerance.linear)
        return sweepPath(path, drawn, profile, region, tolerance.linear) ?: throw FeatureFailure(
            Problem(
                "the path does not meet the plane its profile is drawn on at an end, or where it closes round",
                remedy = "draw the profile on a plane through an end of the path, square to it",
            ),
        )
    }

    /** [profiles] drawn in [frame] carried along [path], one solid of them all. */
    private fun sweptAlong(name: String, profiles: List<Profile>, frame: Frame, path: SweepPath): Body =
        united(name, profiles) { profile, named -> Solids.sweep(profile, frame, path, named, tolerance) }

    /**
     * One solid of [profiles], each made by [solid] with its faces named after [name], or after its own number where there
     * are several: regions of one sketch swept alike, which share no volume where they are [apart], with no Boolean where they share whole walls.
     */
    private fun united(name: String, profiles: List<Profile>, apart: Boolean = true, solid: (Profile, String) -> Outcome<Body>): Body =
        profiles.mapIndexed { index, profile -> kernel(solid(profile, if (profiles.size == 1) name else "$name.r$index")) }
            .let { solids -> unitedApart(solids, tolerance, apart) { sum, next -> kernel(Booleans.union(sum, next, tolerance)) } }

    /** [profiles] drawn in [frame] swept [distance] along its normal, one solid of them all. */
    private fun Sweeps.swept(name: String, profiles: List<Profile>, frame: Frame, distance: Double): Body =
        united(name, profiles) { profile, named -> extruded(name, profile, frame, distance, named) }.also { done(name) }

    /** Each region's solid as the last sweep of each extrusion made it. */
    val sweeps = Sweeps(tolerance)

    /**
     * The solids of the STEP file the feature holds, each a new volume, its faces named under the feature, put where the
     * file's assemblies put it and then [by] that. A solid the structural check finds fault with is still made, with what
     * was found as a problem on it, since a file is only as accurate as the system that wrote it.
     */
    private fun imported(definition: ImportedFeature, id: FeatureId, by: Transform?): Computed {
        val solids = try {
            stepFiles.solidsOf(definition.step)
        } catch (unreadable: StepException) {
            throw FeatureFailure(Problem(Message.of("${definition.file} could not be read: ") + unreadable.said), unreadable)
        }
        val scope = "${id.value}/"
        // A placed solid of a file is the feature's own volume; a whole file's solids are named as the file names them.
        val own = definition.placing != null && solids.size == 1
        val made = solids.associate { solid ->
            (if (own) BodyId.of(id) else BodyId.of(id, solid.name)) to stepFiles.named(solid, scope, by)
        }
        val found = solids.flatMap { solid ->
            solid.findings.map { finding ->
                Problem(
                    Message.of("\"${solid.name}\" as ${definition.file} gives it: ") +
                        finding.said.let { said -> said.copy(texts = said.texts.map { Names.inWords(it, blend = null) }) },
                    id,
                    at = listOfNotNull(finding.at),
                    faces = finding.faces.map { FaceName(scope + it.value) },
                )
            }
        }
        val colours = solids.mapNotNull { solid ->
            val faces = solid.faceColours.mapKeys { (face, _) -> FaceName(scope + face.value) }
            BodyColours(solid.colour, faces).takeIf {
                it.isNotEmpty()
            }?.let { (if (own) BodyId.of(id) else BodyId.of(id, solid.name)) to it }
        }.toMap()
        return created(made, found, colours)
    }

    /** A cutting plane splits the volumes where its links place it. */
    private fun construction(feature: Feature, run: Run, bodies: Map<BodyId, Body>): Computed {
        val (part, at) = run.part to run.datums[feature.id]
        val solved = at?.carried(part.feature(feature.id), feature, run.placements.of(part.standsIn(feature)), run.parameters)
        if (feature.cutting == null) return Computed(emptyMap(), emptyList(), FeatureOutcome.Done(), datum = solved)
        return cuttingPlane(feature, solved ?: at, bodies, tolerance, part).placed(solved)
    }

    /**
     * What [thrown], out of a feature's computation, a sketch's or a datum's, says of that feature: the problem it carries,
     * or, for an exception nothing foresaw, a fault of dittoCAD's own, what the exception says kept for a report. A
     * superseded evaluation, and what is no exception, as memory running out, go on up.
     */
    private fun problemOf(thrown: Throwable): Problem = when (thrown) {
        is FeatureFailure -> thrown.problem
        is SketchSetupFailure -> thrown.problem
        is DroppedException, !is Exception -> throw thrown
        else -> Problem.ofFault(thrown)
    }

    private companion object {
        val AXIS_NAMES = listOf("x", "y", "z")

        /** How many evaluations back a result is kept for: as many undos compute nothing anew. */
        const val RUNS_KEPT = 8

        // Results the cache may grow by over what it kept when last gone through before it is gone through again: so
        // many, or this share of what it kept.
        const val SPARE_RESULTS = 8
        const val GROWTH = 4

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
    }
}

/** How far an extrusion up to a plane runs, and the plane that cuts its far end where that plane is slanted to it. */
private class ExtrusionReach(val distance: Double, val cut: Frame?)

// How far past a slanted plane's farthest point over the profile an extrusion up to it runs, before the plane cuts it.
private const val PAST_SHARE = 0.01

// How far, in millimetres, an extrusion without end reaches past the farthest body, so its ends meet none.
private const val PAST = 1.0

/**
 * How far an extrusion from [frame], whose profile spans [footprint], runs up to [target]: where the plane is parallel
 * to the profile, the distance to it, and the end is flat on it; where it is slanted, past its farthest point over
 * the profile, the plane then cutting the far end off. A plane that the profile meets, or that runs alongside the
 * extrusion, is a problem.
 */
private fun reachTo(frame: Frame, target: Pair<Frame, String>, footprint: List<Vec3>, tolerance: Tolerance): ExtrusionReach {
    val (plane, what) = target
    val rate = plane.z dot frame.z
    if (abs(rate) <= tolerance.angular) {
        throw FeatureFailure(
            Problem("$what runs alongside the extrusion, so it never reaches it", remedy = "choose a plane across it"),
        )
    }
    val reaches = footprint.map { ((plane.origin - it) dot plane.z) / rate }
    if (reaches.any { abs(it) <= tolerance.linear } || (reaches.any { it > 0.0 } && reaches.any { it < 0.0 })) {
        throw FeatureFailure(
            Problem(
                "$what passes through its profile, so it would run no distance",
                remedy = "choose a plane apart from the profile",
            ),
        )
    }
    if ((plane.z cross frame.z).length <= tolerance.angular) return ExtrusionReach(reaches.first(), null)
    val far = if (reaches.first() > 0.0) reaches.max() else reaches.min()
    // The cut's normal points away from the profile, which lies on its other side.
    val away = if (((frame.origin - plane.origin) dot plane.z) < 0.0) plane.z else -plane.z
    return ExtrusionReach(far + far.sign * (abs(far) * PAST_SHARE + PAST), Frame.fromZ(plane.origin, away))
}

/** [body] with everything beyond [reach]'s cutting plane taken away; [body] itself where it ends flat. */
private fun cutBeyond(body: Body, reach: ExtrusionReach?, named: String, tolerance: Tolerance): Body {
    val cut = reach?.cut ?: return body
    val size = body.bounds.size.length + abs(reach.distance) + PAST
    val centre = cut.toLocal(body.bounds.center)
    val square = ProfileLoop.Path(
        Vec2(centre.x - size, centre.y - size),
        listOf(
            Segment.LineTo(Vec2(centre.x + size, centre.y - size)),
            Segment.LineTo(Vec2(centre.x + size, centre.y + size)),
            Segment.LineTo(Vec2(centre.x - size, centre.y + size)),
            Segment.LineTo(Vec2(centre.x - size, centre.y - size)),
        ),
    )
    val beyond = kernel(Solids.extrude(Profile(square), cut, size, "$named.end", tolerance))
    return kernel(Booleans.subtract(body, beyond, tolerance))
}

/** What [outcome] made, or its failure thrown as a feature's problem. */
private fun <T> kernel(outcome: Outcome<T>): T = when (outcome) {
    is Outcome.Done -> outcome.value
    is Outcome.Failed -> throw FeatureFailure(problemOf(outcome.failure))
}

/** [path] for the portion of its length [typed] comes to: more than nothing and at most the whole of it. */
private fun portioned(path: SweepPath, typed: String, parameters: Map<String, Quantity>): SweepPath {
    val portion = measured(typed, "portion", Dimension.NONE, parameters)
    if (portion <= 0.0 || portion > 1.0) {
        throw FeatureFailure(
            Problem(
                "the portion '$typed' carries it ${if (portion <= 0.0) "no way" else "past the path's end"}",
                remedy = "carry it along more than nothing and at most the whole path, 1",
            ),
        )
    }
    return path.upTo(portion)
}

/** What the kernel's [failure] says, as a feature's problem. */
internal fun problemOf(failure: Failure) =
    Problem(failure.said, at = failure.at, faces = failure.faces, fix = failure.fix, fault = failure.trace, short = failure.short)

/**
 * The moves of copies 2 to [count] along [along], over [distance] of it or all of it where that is null,
 * turned with it where it [follows]; a distance beyond the path within [tolerance], or of nothing, is a problem.
 */
private fun pathSteps(along: SweepPath, distance: Double?, count: Int, follows: Boolean, tolerance: Tolerance): List<Transform> {
    if (distance != null && (distance <= tolerance.linear || distance > along.length + tolerance.linear)) {
        val said = if (distance > 0.0) {
            Message.say("the distance {} is longer than the path, {}", Message.Size.Length(distance), Message.Size.Length(along.length))
        } else {
            Message.say("the distance {} spreads the copies nowhere", Message.Size.Length(distance))
        }
        throw FeatureFailure(Problem(said, fix = Message.of("spread them over the whole path, or less of it")))
    }
    return Repeats.alongPath(along, distance?.coerceAtMost(along.length), count, follows, tolerance.linear)
}

/**
 * Of [part]'s [chains], those not [Chain.kept] each made in an evaluator of its own, side by side, and what they made kept in
 * this one for its evaluation in order to find; the chains whose volumes meet are then made again together, from what
 * each made alone. A chain that waits is made after the rest, among the volumes of every chain that does not, and those
 * that met the same volume are then made again together. Nothing is done where the part has no chains to make apart
 * ([Ahead.chainsOf]), nor kept of a request [superseded] on the way. Whether any chain was made.
 */
private fun PartEvaluator.ahead(
    part: Part,
    chains: List<Chain>,
    shared: List<Parameter>,
    links: Map<FeatureId, Set<FeatureId>>,
    superseded: () -> Boolean,
): Boolean {
    val apart = { chain: Chain, from: List<PartEvaluator>, around: (FeatureId) -> Aabb? ->
        {
            PartEvaluator(tolerance, null, Tasks.ONE_BY_ONE, lender = this).let { alone ->
                // A file's solids, read once here, are the chain's too.
                stepFiles.lend(alone.stepFiles, chain.part)
                from.forEach(alone::take)
                alone to alone.evaluate(chain.part, shared, links, false, superseded, around)
            }
        }
    }
    val (waiting, first) = chains.filterNot { it.kept }.partition { it.waits }
    val alone = tasks.all(first.map { apart(it, emptyList()) { null } })
    val made = alone.map { it.second ?: return false }
    val again = Ahead.again(part, first, made, tolerance.linear)
    val together = tasks.all(again.map { (chain, from, around) -> apart(chain, from.map { alone[it].first }, around) })
    val lent = (alone + together).map { it.first }
    // The steps of every chain that does not wait, made just now or kept from before: the volumes one that waits meets.
    val standing = chains.filterNot { it.waits }.flatMap { it.steps }
    val among = { met: List<Chain> -> Ahead.together(part, met.flatMap { it.steps } + standing) }
    val after = tasks.all(waiting.map { apart(among(listOf(it)), lent) { null } })
    if (after.any { it.second == null }) return false
    val meeting = Ahead.meeting(waiting, after.map { it.first.since.met })
    val last = tasks.all(meeting.map { met -> apart(among(met.map(waiting::get)), lent + met.map { after[it].first }) { null } })
    (alone + together + after + last).forEach { (evaluator, _) ->
        take(evaluator)
        did.computations += evaluator.did.computations
        did.ahead += evaluator.did.computations
        did.builtAhead += evaluator.instructions.builds
        filesReadAhead += evaluator.filesRead
    }
    return (alone + after).isNotEmpty()
}

/** Whether [sketch] lies on its construction plane and nothing else. */
private fun onPlaneAlone(sketch: SketchDefinition): Boolean =
    sketch.on != null && listOf(sketch.parent, sketch.fixed, sketch.faceLink, sketch.face).all { it == null }

/** Where [axis] lies in a frozen outline's plane: its own fixed line, or the plane's x or y axis. */
private fun fixedAxis(axis: RevolveAxis): Pair<Vec2, Vec2> = when (axis) {
    is RevolveAxis.Fixed -> Vec2(axis.point[0], axis.point[1]) to Vec2(axis.direction[0], axis.direction[1])
    is RevolveAxis.OfSketch -> ORIGIN_2D to if (axis.direction == SketchDirection.X) Vec2(1.0, 0.0) else Vec2(0.0, 1.0)
    is RevolveAxis.Line -> throw FeatureFailure(
        Problem("the line it turns about belongs to a sketch it is no longer linked to", remedy = "link it again"),
    )
    is RevolveAxis.About -> throw FeatureFailure(notInPlane())
}

private val ORIGIN_2D = Vec2(0.0, 0.0)

/**
 * Of what the [PartEvaluator.lender] keeps as [given] decides it, saying what it reads by [names], the result that holds
 * of [ledger]'s volumes, held against what it saw as a result taken from another evaluator is.
 */
private fun PartEvaluator.lent(given: String, names: List<String?>, ledger: Ledger): Remembered<Computed>? =
    lender?.cache?.get(given)?.let { results ->
        val held = results.filter { it.made.saysNothing || it.named == names }.map { Remembered(it.key, it.seen, it.made, it.named) }
        ledger.known(held, tolerance.linear) { did.resultsChecked++ }
    }

/** Keeps what [other] made of each step as results of this one's own, to stand where what they saw of the volumes holds. */
private fun PartEvaluator.take(other: PartEvaluator) = other.cache.forEach { (given, results) ->
    val kept = cache.getOrPut(given, ::ArrayList)
    results.filter { result -> kept.none { it.key == result.key } }.forEach { kept += Remembered(it.key, it.seen, it.made, it.named) }
}

/**
 * The volumes the cutting plane [feature], lying where [datum] places it, crosses among [bodies], split by it, each
 * giving way to the pieces it keeps.
 */
private fun cuttingPlane(feature: Feature, datum: DatumGeometry?, bodies: Map<BodyId, Body>, tolerance: Tolerance, part: Part): Computed {
    val cutting = checkNotNull((feature.definition as ConstructionFeature).cutting) { "only a cutting plane splits volumes" }
    val frame = (datum as? DatumGeometry.Plane)?.frame ?: return Computed(
        emptyMap(),
        emptyList(),
        FeatureOutcome.Failed(
            Problem("only a plane can cut; a line or a point cannot", feature.id, remedy = "make a plane the cutting plane"),
        ),
    )
    return when (val split = splitting(feature.id, frame, cutting, bodies, tolerance)) {
        is Outcome.Failed -> split.failure.let {
            Computed(
                emptyMap(),
                emptyList(),
                FeatureOutcome.Failed(Problem(it.said, feature.id, at = it.at, faces = it.faces, fix = it.fix)),
            )
        }
        is Outcome.Done -> Computed(
            split.value.pieces.asVolumes(),
            split.value.split,
            FeatureOutcome.Done(created = split.value.pieces.keys.toList(), removed = split.value.split, targets = split.value.targets),
            derived = split.value.derived,
            problems = split.value.missed.map { missedBy(feature, part, it, bodies[it]) },
        )
    }
}

/** What the cutting plane [feature] says of [id], [body], which its targets name and which it passes by, left whole. */
private fun missedBy(feature: Feature, part: Part, id: BodyId, body: Body?) = Problem(
    said = Message.of("\"${feature.name}\" does not cross ${Names.quotedBody(part, id)}, which it is set to cut: it is left whole"),
    feature = feature.id,
    at = listOfNotNull(body?.bounds?.center),
    fix = Message.of("move the plane across it, or take it out of what the plane cuts"),
)

/**
 * Every volume made in [element] of [part] added together wherever they meet, as its Combine children asks; a pair the
 * kernel cannot add stays apart, saying why.
 */
private fun Ledger.addingAll(element: Element, part: Part, tolerance: Tolerance) {
    if (!element.joined) return
    val names = { pair: List<BodyId> -> pair.joinToString(" and ") { Names.quotedBody(part, it) } }
    val all = joiningAll(bodies.laidOutView(), tolerance.linear) { first, second ->
        compositeUnions++
        Booleans.union(first, second, tolerance)
    }
    all.failed.forEach { (pair, failure) ->
        problems += Problem(
            said = Message.of("${names(pair)} in ${element.name} could not be added together: ") + failure.said,
            at = failure.at,
            faces = failure.faces,
            fix = Message.of("move them apart, or turn Combine children off for the element"),
        )
    }
    joined(all).takeIf { it.isNotEmpty() }?.let { joins[element.id] = it }
}

/**
 * The volumes as [all] joined them: those taken into another gone, each kept one as joined, known by what all of
 * them were, since any of them changing changes it. Returns the kept ones that took others in.
 */
private fun Ledger.joined(all: JoinedAll): Map<BodyId, Set<BodyId>> {
    if (all.absorbed.isEmpty()) return emptyMap()
    val taking = all.kept.filter { (id, body) -> bodies[id]?.laidOut() !== body }.keys
    val identity = digestKey("joined", bodies.keys.sorted().joinToString(",") { identities[it].orEmpty() })
    all.absorbed.forEach {
        bodies.remove(it)?.let(reach::remove)
        identities.remove(it)
        colours.remove(it)
    }
    all.kept.forEach { (id, body) ->
        if (bodies[id]?.laidOut() !== body) {
            reach.add(Volume.of(body))
            bodies.put(id, Volume.of(body))?.let(reach::remove)
            identities[id] = "$identity:$id"
        }
    }
    return taking.associateWith { all.took[it].orEmpty() }
}

/**
 * What instance [element] stands for: every volume its [source] makes, the same as the source makes it, carried to
 * where the instance stands and turned, each under the instance's id, its faces named after the instance, then as
 * the source's are, so an edit made on it finds the original.
 */
private fun linkedResult(
    element: ElementId,
    part: Part,
    made: Model?,
    placements: Placements,
    elementResults: MutableMap<String, Pair<List<Any?>, Model>>,
): Model {
    val source = checkNotNull(part.element(element).link).source
    val place = placements.linkOf(element)
    val named = "\"${part.element(element).name}\""
    val problem = when {
        element in part.within(source) ->
            Problem("$named is an instance of what holds it, or of itself", remedy = "unlink it, or move it out")
        made == null || place == null -> Problem(
            "the element $named is an instance of is not there, or comes after it",
            remedy = "unlink it, or bring the element back",
        )
        else -> null
    }
    if (problem != null || made == null || place == null) return emptyModel(listOfNotNull(problem))
    val key = digestKey("link $element", "${made.bodies.keys.sorted().joinToString(",") { "$it=${made.identities[it]}" }}|$place")
    elementResults[key]?.second?.let { return it.copy(used = it.used + key) }
    val bodies = made.bodies.entries.sortedBy { it.key }.associate { (body, volume) ->
        BodyId.of(FeatureId(element.value), body.value) to carriedVolume(volume, place) { FaceName("${element.value}.${it.value}") }
    }
    val colours = made.colours.mapNotNull { (body, colour) ->
        BodyId.of(FeatureId(element.value), body.value).let { id ->
            (id to colour).takeIf {
                id in
                    bodies
            }
        }
    }
        .toMap()
    val model = emptyModel(emptyList()).copy(
        bodies = bodies,
        identities = bodies.keys.associateWith { "$key:$it" },
        colours = colours,
        used = setOf(key),
    )
    elementResults[key] = emptyList<Any?>() to model
    return model
}

private fun emptyModel(problems: List<Problem>) = Model(
    emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), problems, emptySet(), emptyList(),
    emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), true,
)

/** The bodies around a scope, with their cache identities: what the links of the features within it may read. */
private class Outside(val bodies: Map<BodyId, Volume>, val identities: Map<BodyId, String>) {
    companion object {
        val NONE = Outside(emptyMap(), emptyMap())
    }
}

/** This face move's result, saying whether it took its face out, in or both, as what it made says, from [before]. */
// Where a face went, read of each solid where it stands before and after: no rigid motion changes which side it went.
private fun Computed.goingAs(definition: FaceMoveFeature, before: Map<BodyId, Body>, tolerance: Tolerance): Computed =
    ending((outcome as FeatureOutcome.Done).copy(way = FaceWays.of(definition, before, bodies.mapValues { it.value.solid }, tolerance)))

/** [results], the bodies a feature changed in place, as what it computed. */
private fun created(made: Map<BodyId, Volume>, problems: List<Problem>, colours: Map<BodyId, BodyColours>) =
    Computed(made, emptyList(), FeatureOutcome.Done(created = made.keys.toList()), problems = problems, colours = colours)

/** This with its volumes as [making] gives them, read laid out in the part; itself, nothing laid out, where it gives them back. */
private inline fun Computed.withSolids(making: (Map<BodyId, Body>) -> Map<BodyId, Body>): Computed {
    val solids = bodies.laidOutView()
    val made = making(solids)
    return if (made === solids) this else withBodies(made.asVolumes())
}

/**
 * This with its volumes as [making] gives them, each worked where its solid stands, [own] saying what carries it into
 * the part, and kept under that motion; itself where it gives them back.
 */
@OptIn(RawPlacing::class)
private inline fun Computed.withStanding(
    feature: Feature,
    tolerance: Tolerance,
    making: (Map<BodyId, Body>, (BodyId) -> Transform?) -> Map<BodyId, Body>,
): Computed {
    val solids = bodies.mapValues { it.value.solid }
    val made = making(solids) { bodies[it]?.own }
    if (made === solids) return this
    val shift = feature.faceLocations.singleOrNull()?.takeIf { feature.faceRotations.isEmpty() }
    return withBodies(
        made.mapValues { (id, body) ->
            val before = bodies[id] ?: return@mapValues Volume.of(body)
            val result = before.withSolid(body)
            if (shift == null || (shift.body != null && shift.body != id)) result else result.afterShift(before.solid, shift, tolerance)
        },
    )
}

/**
 * [volume] where [place] puts a copy of it, an instance's or a pattern's: its solid renamed for the copy and carried by
 * its motion then [place], which may reflect; nothing laid out.
 */
private fun carriedVolume(volume: Volume, place: Transform, name: (FaceName) -> FaceName): Volume =
    volume.withSolid(volume.solid.renamed(name)).carriedBy(place)

/**
 * This with the volumes [feature] made carried by its own motion, [motion] (its reflection, location and rotation): each
 * its solid under that motion, nothing laid out. Where there is none, as where the feature grows them, which no motion
 * of a solid does, or its mirror plane is a face of what it made, [laidOut] places them.
 */
private inline fun Computed.carriedBy(feature: Feature, motion: () -> Transform?, laidOut: () -> Computed): Computed {
    val made = bodies.filterKeys { it.creator == feature.id }.takeIf { it.isNotEmpty() } ?: return this
    val carry = motion() ?: return laidOut()
    return withBodies(bodies + made.mapValues { it.value.carriedBy(carry) })
}

/** These volumes beside [bodies], which come first, or [bodies] alone where there are none: each read only as asked. */
private fun Map<BodyId, Volume>.besides(bodies: Watched): Map<BodyId, Body> = if (isEmpty()) bodies else Besides(this, bodies)

/** [around] beside [bodies], which come first, each laid out only as it is read: nothing read until asked. */
private class Besides(private val around: Map<BodyId, Volume>, private val bodies: Watched) :
    AbstractMap<BodyId, Body>(),
    VolumesBehind {
    override fun volumeOf(id: BodyId): Volume? = if (id in bodies.named) bodies.volume(id) else around[id]

    override val volumes: Map<BodyId, Volume> get() = around + bodies.volumes

    override fun get(key: BodyId): Body? = volumeOf(key)?.laidOut()

    override fun containsKey(key: BodyId): Boolean = bodies.containsKey(key) || key in around

    override val keys: Set<BodyId> get() = around.keys + bodies.keys

    override val size: Int get() = keys.size

    override val entries: Set<Map.Entry<BodyId, Body>> get() = ReadEntries(volumes, Volume::laidOut)
}

/** What [expression], written at [span], comes to, each name in it standing for what [values] gives. */
private fun value(expression: Expression, span: Span, values: (String) -> Quantity?): Quantity =
    when (val evaluated = expression.evaluate(values)) {
        is Evaluated.Value -> evaluated.quantity
        is Evaluated.Failed -> throw FeatureFailure(Problem(evaluated.reason, source = span))
    }

/** Refuses a loft that nothing can run through as its profiles lie in [planes], or as many [holes] as each has ([planesApart], [holesMatching]). */
private fun runsBetween(planes: List<Frame>, holes: List<Int>) {
    planesApart(planes)
    holesMatching(holes)
}

/** Refuses a loft where two profiles next to each other lie in one plane, of the [planes] they are drawn in: nothing runs between. */
private fun planesApart(planes: List<Frame>) {
    val at = planes.zipWithNext().indexOfFirst { (one, next) -> inOnePlane(one, next) }
    if (at < 0) return
    throw FeatureFailure(
        Problem(
            "profiles ${at + 1} and ${at + 2} of the loft lie in one plane, and nothing runs between them",
            remedy = "pick a profile in another plane to go between them, or take one out",
        ),
    )
}

/** Refuses a loft whose profiles have not the same number of [holes]: a hole runs the whole way through. */
private fun holesMatching(holes: List<Int>) {
    val other = holes.indexOfFirst { it != holes.first() }
    if (other < 0) return
    throw FeatureFailure(
        Problem(
            "profile 1 of the loft has ${holes.first()} holes and profile ${other + 1} has ${holes[other]}, " +
                "and a hole runs the whole way through",
            remedy = "give each profile the same number of holes",
        ),
    )
}

/** Why a volume turned about a line that is none of [sketch]'s is not made. */
private fun notALine(part: Part, sketch: FeatureId) = FeatureFailure(
    Problem(
        "the line it turns about is not a line of ${Names.quoted(part, "the sketch", sketch)}",
        remedy = "turn it about one of the sketch's lines, or its x or y axis",
    ),
)

/**
 * Those of [on] that still hold the file's blends as they are ([holds]) and have none of [blending] made on them. Blends
 * taken off one of [touched] to be made at another size, with no edge left there to make them on, are refused.
 */
private fun heldStill(
    definition: BlendFeature,
    on: Map<BodyId, Body>,
    touched: Map<BodyId, Body>,
    blending: Set<BodyId>,
    holds: (BodyId) -> Boolean,
): Map<BodyId, Body> {
    val (held, others) = on.filterKeys { it !in blending }.entries.partition { holds(it.key) }
    if (others.any { (id, body) -> body !== touched[id] }) throw notResized(definition)
    return held.associate { it.key to it.value }
}

/** Why the file's blends [definition] holds are not made at its size: with them taken off, the faces beside them share no edge. */
private fun notResized(definition: BlendFeature) = FeatureFailure(
    Problem(
        "the ${definition.shape.word} cannot be made at this size: without it, the faces beside it do not meet",
        remedy = "keep the size it had, or move the faces beside it",
    ),
)

/** This, telling the run of each fillet [held] holds of a file's solid, where it holds any. */
private fun Computed.withRuns(held: HeldBlends): Computed {
    val done = (outcome as? FeatureOutcome.Done)?.takeIf { it.held.isNotEmpty() } ?: return this
    return Computed(bodies, removed, done.copy(runs = held.runs()))
}

/**
 * What blend row [definition] makes with no edge left to make: the file's blends it holds as they stand ([held]); nothing
 * where it holds none but its edges lie on a file's solid ([filed]), as a delete of the solid's faces took them off and
 * the row holds them and makes them no more; else it fails, none of its edges being there, saying which face's move took
 * them away where one did ([movedAway]).
 */
private fun unblended(
    definition: BlendFeature,
    held: Map<BodyId, Volume>,
    heldFaces: Map<FaceName, Pair<FaceName, FaceName>>,
    filed: Boolean,
    movedAway: () -> Problem?,
): Computed = when {
    held.isNotEmpty() -> Computed(held, emptyList(), FeatureOutcome.Done(modified = held.keys.toList(), held = heldFaces))
    filed -> NOTHING_MADE
    else -> throw FeatureFailure(
        movedAway() ?: Problem(
            "none of the edges it ${definition.shape.word}s is there",
            remedy = "pick edges the part has, or restore the elements that made their faces",
        ),
    )
}

/**
 * These solids, each made where the volume of [standing] it was made from stands, kept under that volume's motion. What a
 * blend reads and makes, names and sizes alone, is the same wherever a solid stands, so nothing is laid out for it.
 */
private fun Map<BodyId, Body>.standingAs(standing: Map<BodyId, Volume>) =
    mapValues { (id, body) -> standing[id]?.withSolid(body) ?: Volume.of(body) }

/** [results], volumes a feature changed in place, as what it computed. */
private fun modifiedVolumes(results: Map<BodyId, Volume>) =
    Computed(results, emptyList(), FeatureOutcome.Done(modified = results.keys.toList()))

/**
 * The bodies [definition] shells among [bodies], each hollowed to its walls with the faces it opens on it taken off,
 * the hollow's faces named after [name]: those an open face lies on, and those it names.
 */
private fun PartEvaluator.shelled(definition: ShellFeature, bodies: Watched, name: String, parameters: Map<String, Quantity>): Computed {
    val thickness = measuredLength(definition.thickness, "thickness", parameters)
    val outward = definition.wallsOutward()
    val open = definition.open.map { FaceName(it.value) }
    val opened = { body: Body ->
        body.facesAnsweringAny(open).map { it.name }.toSet()
    }
    val chosen = bodies.havingStanding("faces opened by $definition") { id, body ->
        id in definition.bodies || opened(body).isNotEmpty()
    }
    if (chosen.isEmpty()) {
        throw FeatureFailure(NOTHING_TO_HOLLOW)
    }
    val results = chosen.mapValues { (_, volume) ->
        val shell = if (outward) OutwardShells::shell else Shells::shell
        kernel(shell(volume.solid, thickness, opened(volume.solid), name, tolerance))
    }
    return modifiedVolumes(results.standingAs(chosen))
}

/** The bodies among [bodies] that [definition]'s faces lie on, those faces drafted about [neutral], pulled along its normal. */
private fun PartEvaluator.drafted(
    definition: DraftFeature,
    bodies: Watched,
    parameters: Map<String, Quantity>,
    neutral: Frame,
    preview: PreviewRun.Step?,
): Computed {
    val angle = measured(definition.angle, "angle", Dimension.ANGLE, parameters)
    val named = definition.faces.map { FaceName(it.value) }
    val drafted = { body: Body ->
        body.facesAnsweringAny(named).map { it.name }.toSet()
    }
    val drafting = bodies.havingStanding("faces of $definition") { _, body -> drafted(body).isNotEmpty() }
    if (drafting.isEmpty()) {
        throw FeatureFailure(Problem("none of the faces it drafts is there", remedy = "pick faces the part has"))
    }
    // The neutral plane, read in the part, carried to where each solid stands: its pull direction carried as a
    // direction is, so a mirror image tapers as its source does, mirrored.
    val results = drafting.mapValues { (_, volume) ->
        val faces = drafted(volume.solid)
        val plane = volume.standingPlane(neutral)
        kernel(preview?.draft(volume.solid, faces, angle, plane) ?: Shells.draft(volume.solid, faces, angle, plane, tolerance))
    }
    return modifiedVolumes(results.standingAs(drafting))
}

/** The volumes [definition] moves faces of, each worked where its solid stands. */
private fun Watched.facesMoved(
    part: Part,
    definition: FaceMoveFeature,
    distance: Double,
    turning: Turning,
    tolerance: Tolerance,
    preview: PreviewRun.Step? = null,
): Map<BodyId, Volume> {
    val shifted = part.movedFaces(definition, distance, standing, tolerance, preview) { throw FeatureFailure(it) }
    val located = turning.located(definition.locations, shifted, tolerance, ::ownOf)
    return turning.rotated(definition.rotations, located, tolerance, ::ownOf).mapValues { (id, solid) ->
        val before = standing.getValue(id)
        Volume.of(solid, ownOf(id)).afterMove(before, definition, distance, tolerance).afterLip(before, definition, distance, tolerance)
    }
}

private fun InstructionFailure.at(span: Span?): FeatureFailure {
    val problem = Problem(said, at = failure?.at.orEmpty(), faces = failure?.faces.orEmpty(), source = span, fix = failure?.fix)
    return FeatureFailure(problem, this)
}

/** The volumes [definition] holds a face of [size] from another, worked where the solid with the face it moves stands. */
private fun Watched.held(part: Part, definition: FaceConstraintFeature, size: Double, tolerance: Tolerance): Map<BodyId, Volume> {
    val frame = frameHolding(definition)
    return Constraining(part, tolerance) {
        throw FeatureFailure(it)
    }.held(definition, size, inFrameOf(frame)).mapValues { Volume.of(it.value, frame) }
}

/**
 * Where [definition] holds its face: where the solid stands that has the face it moves, so the face it holds is read
 * there too, laid out there only where it lies on a volume of another motion.
 */
private fun Watched.frameHolding(definition: FaceConstraintFeature): Transform? = FaceName(definition.moved.value).let { moved ->
    standing.entries.firstOrNull { (id, solid) -> (definition.body == null || id == definition.body) && solid.faceNamed(moved) != null }
        ?.let { ownOf(it.key) }
}

/** What an evaluation is [Prepared] for besides its part: the document's parameters, [shared], and the features links hold, [held]. */
private data class PreparedFor(val shared: List<Parameter>, val held: Set<FeatureId>)

/** The construction a part places before its steps apply, and the problems placing it. */
private class Construction(val datums: Map<FeatureId, DatumGeometry>, val problems: List<Problem>)

/**
 * What an evaluation of [part] works out before any step applies, as [asked] for: the values in [scope], where each
 * element stands, the [construction] placed before the steps and the [sketches] solved, the problems found doing so,
 * and what the part's own scope [begun] with. Kept for the next evaluation, which works out again only what an edit of
 * one feature can change of it.
 */
private class Prepared(
    val part: Part,
    val asked: PreparedFor,
    val scope: Scope,
    val placements: Placements,
    val construction: Construction,
    val sketches: Map<FeatureId, PartEvaluator.SketchComputed>,
) {
    val problems = scope.problems + placements.problems + construction.problems

    private var begunKept: Begun? = null

    /** What the part's own scope begins with ([Begun]), worked out once. */
    val begun: Begun get() = begunKept ?: begunNow().also { begunKept = it }

    /**
     * Whether [edited], the one feature an edit changed, is worked out before the steps apply, as it is in [now] or as it
     * was here: a sketch or a construction.
     */
    fun preparesBefore(edited: FeatureId?, now: Part): Boolean {
        val prepares = { feature: Feature? -> feature?.definition.let { it is SketchFeature || it?.datum != null } }
        return edited != null && (prepares(now.featureOrNull(edited)) || prepares(part.featureOrNull(edited)))
    }

    /** Begins as [last] did where [edited], the feature an edit changed if one did, is suppressed as it was there. */
    fun keepBegun(last: Prepared, edited: FeatureId?) {
        // What is suppressed is all the part's own scope begins with that an edit of a step changes.
        val suppressed = { those: Part -> edited != null && those.featureOrNull(edited)?.suppressed == true }
        if (suppressed(last.part) == suppressed(part)) begunKept = last.begun
    }

    private fun begunNow(): Begun {
        val sketchOutcomes = sketches.mapValues { (id, sketch) ->
            sketch.problem?.let { FeatureOutcome.Failed(it.copy(feature = id)) } ?: FeatureOutcome.Done()
        }
        val datumOutcomes = part.features.filter { it.definition.datum != null && !it.suppressed }.associate { feature ->
            feature.id to (problems.firstOrNull { it.feature == feature.id }?.let(FeatureOutcome::Failed) ?: FeatureOutcome.Done())
        }
        return Begun(
            part.features.filter { it.suppressed }.associate { it.id to FeatureOutcome.Suppressed } + sketchOutcomes + datumOutcomes,
            problems + sketchOutcomes.values.mapNotNull { (it as? FeatureOutcome.Failed)?.problem },
            sketches.values.map { it.key },
        )
    }
}

/**
 * What the part's own scope begins with before any step: the outcomes of what is suppressed, of each sketch and of
 * each construction placed before the steps, the problems found so far and the cache keys of the sketches.
 */
private data class Begun(val outcomes: Map<FeatureId, FeatureOutcome>, val problems: List<Problem>, val used: List<String>)

/**
 * How the part's own scope is gone through: in [ordered], [from] the step there, all before it carried ([Carried]);
 * and the step [carrying], an edited one, what was made before which is kept for the next evaluation.
 */
private class Top(
    val ordered: ScopeOrder,
    val from: Int,
    val carrying: FeatureId?,
    val begun: Begun,
    /** Told once the step at [from], the edited one, has applied: true where the steps after it are taken as they stand. */
    val edited: ((Ledger) -> Boolean)? = null,
    /** The feature edited, where one is: [carrying] itself, or the sketch it alone is made from. */
    val changed: FeatureId? = null,
)

/**
 * What the part's own scope had made just before step [at] of [Top.ordered], feature [edited], as it was last edited
 * (PERF-29, change isolation): while the part is what it was then but for that feature, and nothing else the steps
 * before it read is another, they make what they made then, so the next evaluation begins there and goes through
 * that step and those after it alone. Only what it records after is recorded anew; all before is carried on as it
 * was kept, never copied again ([CarriedMap]).
 */
private class Carried(
    run: PartEvaluator.Run,
    top: Top,
    val at: Int,
    val edited: FeatureId,
    ledger: Ledger,
    private val changed: FeatureId = edited,
) {
    private val part = run.part
    private val parameters = run.parameters
    private val links = run.links
    private val order = top.ordered
    private val begun = top.begun
    private val kept = ledger.kept()
    private val datums = LinkedHashMap(run.datums)
    private val made = LinkedHashMap(run.made)
    private val solving = run.solving

    /** The features whose construction the edit placed anew: the one edited, and the one it changed, a construction it reads. */
    val placedAnew: Set<FeatureId> get() = setOf(edited, changed)

    /** What the links holding the steps before [at] solved, read of the volumes those made alone. */
    private val solved = run.solver.kept

    /**
     * Whether [run] of a part ordered as [ordered], begun as [begun], makes up to step [at] what the evaluation it
     * was kept from did: its part the same but for [edited], its values, links and order the same, the links made by
     * snapping solved as they were, and what the scope begins with as it was.
     */
    fun standsFor(run: PartEvaluator.Run, ordered: ScopeOrder, begun: Begun): Boolean = ordered === order && solving.sameAs(run.solving) &&
        soleChange(part, run.part).let { it == Change.None || it == Change.One(changed) } &&
        run.parameters == parameters && run.links == links && begins(begun)

    // As it began, or, its sketch edited, but for the key the sketch's solve is kept under.
    private fun begins(begun: Begun) = begun == this.begun ||
        (changed != edited && begun.outcomes == this.begun.outcomes && begun.problems == this.begun.problems)

    /** A ledger begun where this was kept, with [lineage]. */
    fun ledger(lineage: Lineage) = Ledger(lineage, kept)

    /** [run] given what the steps before [at] placed, made and solved, as they did when this was kept. */
    fun restore(run: PartEvaluator.Run) {
        restoreDatums(run, datums)
        run.made.putAll(made)
        run.solver.resume(solved)
    }
}

/** How a later step, or the edited steps inside one element, are applied again to the ledger given. */
private interface Replay {
    fun again(ledger: Ledger, step: LaterStep)

    fun within(ledger: Ledger, element: ElementId, ids: List<FeatureId>): Set<BodyId>?
}

/**
 * What went through the steps after the one edited last of a part's own scope, kept so that the next evaluation that
 * edits that step again may take those steps as they stand ([Through]).
 */
private class Skips(private val tolerance: Tolerance, private val steps: Steps, private val fresh: () -> Int) {
    /**
     * The evaluation that went on last from what was carried before the step edited last, through every step after it:
     * what a later one taking up the same step takes as it stands where nothing after that step reads it ([Through]).
     */
    private var through: Through? = null

    /** The last evaluation that went through every step from the first, and what each saw ([Whole]). */
    private var whole: Whole? = null

    /** Forgets what went through the steps: what those steps left is not all of the part's. */
    fun forget() {
        through = null
        whole = null
    }

    /**
     * Keeps what [ledger], gone through from the first step of [ordered], made and what its steps saw, for edits to come:
     * where every step applied in its place, as a drag's edited step applied after the rest is not, and links solved
     * nothing, none putting a feature otherwise than it is written or ending the run to place one anew.
     */
    fun keepWhole(run: PartEvaluator.Run, ordered: ScopeOrder, begun: Begun, ledger: Ledger) {
        if (!run.provisional) {
            whole = ledger.later?.takeIf { ledger.inOrder && run.carriesLinks }?.let { Whole(run, ordered, begun, ledger, it) }
        }
        ledger.later = null
    }

    /**
     * The scope's ledger of [run] taken from the last evaluation that went through every step ([Whole]), where the part
     * is that one's but for features edited in place: each applied anew by [replay] as in its turn, with every later step
     * that reads what one changed, the rest as they stand; and how many steps of [ordered] made since are still to go,
     * after all of those. Null where it cannot be, the run given nothing.
     */
    fun fromWhole(run: PartEvaluator.Run, ordered: ScopeOrder, begun: Begun, lent: Boolean, replay: Replay): Pair<Ledger, Int>? {
        val whole = whole ?: return null
        // None edited since, as an edit put back, takes it all as it stands.
        val (edited, added) = whole.editedIn(run, ordered, begun, lent) ?: return null
        // What the run placed before, as it was, for the steps gone through from the first where these cannot be taken up.
        val placed = LinkedHashMap(run.datums) to LinkedHashMap(run.made)
        whole.restore(run)
        // How its volumes stand to an earlier state is not carried: each step taken up is held as in its own turn, and
        // the volumes the whole run changed since its first step are as many as there are.
        val taken = Ledger(Lineage(steps), whole.ledger, lineageKnown = false).apply { wroteIn(emptySet(), fresh) }
        val holding = holdingIn(taken, whole.ledger, tolerance, fresh.takeIf { !run.passing })
        val applied = whole.later.takeUpEdited(
            edited.steps,
            LinkedHashSet(),
            whole::neededBy,
            holding,
            againIn(taken, replay::again),
        ) { element ->
            edited.inside?.let { replay.within(taken, element, it) }
        }
        if (applied) {
            // The solves of sketches edited are kept under keys of their own.
            taken.used += begun.used
            taken.lineage.held()
            through = null
            return taken to added
        }
        run.datums.clear()
        run.datums.putAll(placed.first)
        run.made.clear()
        run.made.putAll(placed.second)
        run.solver.forget()
        return null
    }

    /**
     * The evaluation going on from [resumed], where it is one with steps after the edited one: what went through from
     * elsewhere before is forgotten. An edit of the last step has none to take as they stand, and its scope carries on
     * whole from what was carried, which the window takes in as that alone added.
     */
    fun going(resumed: Carried?, ordered: ScopeOrder): Going? = resumed?.takeIf { it.at + 1 < ordered.steps.size }
        ?.let { Going(it, through?.takeIf { through -> through.carried === it }, ordered) }.also { if (it == null) through = null }

    /**
     * An evaluation going on from [carried] ([Carried]), and what went through the steps after it from there before,
     * [before]: once the edited step has applied, the steps after it are taken from [before], those alone that read
     * what that step wrote, in turn, applied anew ([Later.takeUp]); else gone through, and what they saw noted for the next.
     */
    inner class Going(private val carried: Carried, private val before: Through?, private val ordered: ScopeOrder) {
        private var writes: Writes? = null
        private var skipped = false

        /** The edited step has applied to [ledger]: true where the steps after it are taken up from [before]. */
        fun edited(ledger: Ledger): Boolean {
            val wrote = ledger.writes()
            writes = wrote
            skipped = before != null && wrote.problems == 0 && wrote == before.writes
            if (!skipped) ledger.later = Later()
            return skipped
        }

        /**
         * The scope's ledger once its steps are gone through or taken up, [run] given what they placed: a step taken up
         * is applied anew by [again] into the ledger given, and where they cannot be taken up, [goOn] goes through them
         * after the edited one in [ledger].
         */
        fun ended(ledger: Ledger, run: PartEvaluator.Run, again: (Ledger, LaterStep) -> Unit, goOn: () -> Unit): Ledger {
            val before = before
            if (skipped && before != null) {
                // But the construction edited, placed anew.
                before.placed.datums.forEach { (id, datum) -> if (id !in carried.placedAnew) run.datums[id] = datum }
                run.made.putAll(before.placed.made)
                run.solver.resume(before.placed.solved, applied = carried.edited)
                val written = ledger.bodiesWritten()
                val taken = Ledger(Lineage(steps), before.ledger).also(ledger::replayOnto).apply { wroteIn(written, fresh) }
                val takenUp = before.later.takeUp(
                    LinkedHashSet(written),
                    carried.edited,
                    before::neededBy,
                    holdingIn(taken, before.ledger, tolerance, fresh.takeIf { !run.passing }),
                    againIn(taken, again),
                )
                if (takenUp) return taken.also { run.solver.placedAnew(null) }
                run.datums.clear()
                run.made.clear()
                carried.restore(run)
                ledger.later = Later()
                goOn()
            }
            val wrote = writes
            val later = ledger.later
            through = if (!run.provisional && wrote != null && later != null) {
                val after = ordered.steps.subList(minOf(carried.at + 1, ordered.steps.size), ordered.steps.size)
                Through(
                    carried,
                    ledger,
                    later,
                    wrote,
                    ordered.neededBy(after, run),
                    Placed(LinkedHashMap(run.datums), LinkedHashMap(run.made), run.solver.kept),
                )
            } else {
                null
            }
            ledger.later = null
            return ledger
        }
    }
}

/**
 * What still holds, for a step taken up into [taken] from [before], of what it saw then ([Later.takeUp]); where [fresh]
 * is given, a volume put back as it stood in a step's turn is a state told apart by a number it gives.
 */
private fun holdingIn(taken: Ledger, before: Ledger, tolerance: Tolerance, fresh: (() -> Int)?) = object : StillHolds {
    override fun holds(seen: Seen, changed: Set<BodyId>) = seen.holdsBeside(taken.bodies, taken.identities, tolerance.linear, changed)

    override val putsBack: Boolean get() = fresh != null

    override fun standAs(id: BodyId, stand: StoodAs) {
        taken.bodies[id] = stand.volume
        if (stand.identity != null) taken.identities[id] = stand.identity else taken.identities -= id
        taken.wroteIn(setOf(id), checkNotNull(fresh))
    }

    override fun box(measured: List<Seen.Measured>, changed: Set<BodyId>, stood: (BodyId) -> Stood?) =
        measuredInTurn(measured, changed, before, taken, stood)
}

/**
 * A step taken up applied anew by [again] into [taken] as in its turn: held against the volumes changed since alone,
 * measuring the box given; what it saw and made, as one step noted alone.
 */
private fun againIn(taken: Ledger, again: (Ledger, LaterStep) -> Unit): (LaterStep, Set<BodyId>, Aabb?) -> LaterStep? =
    { step, changed, box ->
        taken.later = Later()
        taken.measuring = box
        taken.lineage.asInTurnOf(step.orderStep, changed) { again(taken, step) }
        taken.measuring = null
        taken.later?.only().also { taken.later = null }
    }

/**
 * An evaluation that went through every step of a part's own scope from the first ([PartEvaluator.applied]): the part,
 * its values, links, order and beginning as they were, the scope's [ledger] as the steps left it, what each step saw and
 * touched ([later]), the steps the order puts after each feature, and what the run placed. A later evaluation of the part
 * as it was but for features edited in place, the steps before each reading it only by what it makes, takes it all as
 * it stands with the edited steps and those that read what they changed applied anew ([Later.takeUpEdited]): the first
 * edit of a step costs what the next does.
 */
private class Whole(
    run: PartEvaluator.Run,
    private val order: ScopeOrder,
    private val begun: Begun,
    val ledger: Ledger,
    val later: Later,
) {
    private val part = run.part
    private val parameters = run.parameters
    private val links = run.links
    private val needing = order.neededBy(order.steps, run)
    private val datums = LinkedHashMap(run.datums)
    private val made = LinkedHashMap(run.made)
    private val solving = run.solving
    private val solved = run.solver.kept

    /** The later steps the order puts after [feature]. */
    fun neededBy(feature: FeatureId): List<FeatureId> = needing[feature].orEmpty()

    // For each sketch and construction placed before any step, every feature that builds on it or holds a link reading it: found once,
    // so an edit of one asks no other feature.
    private val onFirst: Map<FeatureId, List<Feature>> by lazy {
        val firsts = part.features.filter { it.solvedFirstHere }.mapTo(LinkedHashSet()) { it.id }
        LinkedHashMap<FeatureId, MutableList<Feature>>().also { on ->
            part.features.forEach { feature ->
                feature.builtOn(links).filter(firsts::contains).forEach { on.getOrPut(it, ::ArrayList) += feature }
            }
        }
    }

    class Edits(val steps: List<FeatureId>, val inside: List<FeatureId>?)

    /**
     * The steps to take up for the features of [run]'s part edited in place since, where it is otherwise the part this
     * went through, ordered as [ordered], begun as [begun]: each edited step whose steps before read it only by what it
     * makes ([carries]), and for each sketch or construction placed before any step edited, the steps made from it
     * ([madeFrom]). With them, how many features were made since, each going after every step this went through and read
     * by none. Null where any cannot be taken up so.
     */
    fun editedIn(run: PartEvaluator.Run, ordered: ScopeOrder, begun: Begun, lent: Boolean): Pair<Edits, Int>? {
        val made = ordered.stepsAfter(order)?.takeIf { run.part.features.size == part.features.size + it } ?: return null
        // They change nothing gone through before them, so an evaluator lent what another keeps takes that as it stands too.
        if (run.part.features.takeLast(made).any { !carries(run, it.id, lent = false) }) return null
        val lead = if (made == 0) run.part else run.part.copy(features = run.part.features.subList(0, part.features.size))
        return editedAmong(run, lead, begun, lent)?.let { it to made }
    }

    // The steps to take up for what [lead], [run]'s part less the features made since, changed ([editedIn]).
    private fun editedAmong(run: PartEvaluator.Run, lead: Part, begun: Begun, lent: Boolean): Edits? {
        if (run.parameters != parameters || run.links != links) return null
        val moved = movedSince(part, run.part) ?: return null
        val edited = edits.since(if (moved.isEmpty()) lead else lead.copy(elements = part.elements)) ?: return null
        // A construction links hold is placed by its own step: what it measures from their places is an edit of it.
        val held = edited.filterTo(LinkedHashSet()) { part.feature(it).placedFirst && it in run.solving.links }
        if (!solving.solvesAs(run.solving, held)) return null
        // Sketches and constructions placed before any step within an element moved stand otherwise with it.
        val firsts = edited.filter { part.feature(it).solvedFirstHere && it !in held } + firstsWithin(run.part, moved)
        val steps = (edited + firsts).distinct().map { feature -> if (feature in firsts) madeFrom(run, feature) else listOf(feature) } +
            moved.map { element -> takingIn(run.part, element) }
        // However many are edited, each step is taken up at most once: never more than going through every step.
        return steps.takeIf {
            beginsAlike(begun, firsts.size + held.size) && null !in it
        }?.flatMap { it.orEmpty() }?.map { stepOf(run.part, it) }?.distinct()
            ?.takeIf { taken -> taken.all { carries(run, it, lent) || takenInAlone(run, it, lent) } }
            ?.let { Edits(it, edited.takeIf { moved.size + firsts.size == 0 && lead === run.part }) }
    }

    // A sketch's content edited changes only the key its solve is kept under among what the scope begins with.
    private fun beginsAlike(begun: Begun, placedFirst: Int): Boolean = begun == this.begun ||
        (placedFirst > 0 && begun.outcomes == this.begun.outcomes && begun.problems == this.begun.problems)

    private val edits = FeatureEdits(part)

    /**
     * The steps made from [first], a sketch or a construction placed before any step, of [run]'s part, edited since:
     * through the sketches and such constructions built on it, every step built on one; null where one is a step that
     * takes no place, or it is left out or held by links.
     */
    private fun madeFrom(run: PartEvaluator.Run, first: FeatureId): List<FeatureId>? {
        if (part.feature(first).suppressed || run.part.feature(first).suppressed || first in run.solving.links) return null
        val through = ArrayDeque(listOf(first))
        val reached = linkedSetOf(first)
        val steps = ArrayList<FeatureId>()
        while (through.isNotEmpty()) {
            for (builder in onFirst[through.removeFirst()].orEmpty()) {
                when {
                    !reached.add(builder.id) -> Unit
                    // One links hold is placed by its step where they put it.
                    builder.solvedFirstHere && builder.id in run.solving.links -> return null
                    builder.solvedFirstHere -> through += builder.id
                    builder.takesAPlace && !builder.suppressed -> steps += builder.id
                    else -> return null
                }
            }
        }
        return steps
    }

    /** The step taking in [element] of [part], placed otherwise since, as [stepOf] names it. */
    private fun takingIn(part: Part, element: ElementId): List<FeatureId> =
        listOf(FeatureId((listOf(element) + part.ancestors(element)).last().value))

    /** [run] given what the steps placed, made and solved, as they did when this was kept. */
    fun restore(run: PartEvaluator.Run) {
        restoreDatums(run, datums)
        run.made.putAll(made)
        run.solver.resume(solved)
    }
}

/** The sketches and constructions placed before any step of [part] that lie within any of [elements]. */
private fun firstsWithin(part: Part, elements: List<ElementId>): List<FeatureId> = if (elements.isEmpty()) {
    emptyList()
} else {
    val within = elements.flatMapTo(LinkedHashSet()) { part.within(it) }
    part.features.filter { it.solvedFirstHere && it.element in within }.map { it.id }
}

/**
 * The elements [now] placed otherwise than [was] in their places, each changed only where it stands; null where one
 * changed otherwise, or came or went.
 */
private fun movedSince(was: Part, now: Part): List<ElementId>? {
    if (was.elements === now.elements) return emptyList()
    if (was.elements.size != now.elements.size) return null
    val moved = ArrayList<ElementId>()
    for (place in now.elements.indices) {
        val before = was.elements[place]
        val after = now.elements[place]
        if (before === after || before == after) continue
        if (before.located(after.location, after.rotation, after.origin) != after) return null
        moved += after.id
    }
    return moved
}

// Each edit compares the places it set and those still different from the last whole evaluation.
private class FeatureEdits(private val was: Part) {
    private var last = was.features
    private var places = emptySet<Int>()

    fun since(now: Part): List<FeatureId>? {
        if (was === now) return emptyList()
        if (was.features.size != now.features.size || !was.alikeButFeatures(now)) return null
        val features = now.features
        val changed = (features as? EditedList)?.changedSince(last)
        val check = if (changed == null) features.indices else places + changed
        places = check.filterTo(LinkedHashSet()) { at ->
            val before = was.features[at]
            val after = features[at]
            if (before.id != after.id) return null
            before !== after && before != after
        }
        last = features
        return places.map { features[it].id }
    }
}

/**
 * An evaluation that went on from [carried] through every step after the edited one: its scope's [ledger] as the steps
 * left it, what those steps saw ([later]), what the edited step wrote ([writes]), the later steps that the order puts
 * after each feature by what it is, as a pattern of it or a sketch on its faces ([neededBy]), and the construction
 * datums and elements the run placed ([placed]). A later evaluation going on from the same [carried] whose edited step
 * writes the same keys takes it all as it stands with that step's writes put in place ([Ledger.replayOnto]), and the
 * later steps that read them applied anew ([Later.takeUp]).
 */
private class Through(
    val carried: Carried,
    val ledger: Ledger,
    val later: Later,
    val writes: Writes,
    private val needing: Map<FeatureId, List<FeatureId>>,
    val placed: Placed,
) {
    /** The later steps the order puts after [feature]. */
    fun neededBy(feature: FeatureId): List<FeatureId> = needing[feature].orEmpty()
}

/**
 * What the links holding [feature] read in [run], the volumes their places lie on, and those the sketches whose points
 * they read lie on or take edges of, each as [identities] knows it.
 */
private fun linksSeen(run: PartEvaluator.Run, feature: FeatureId, identities: Map<BodyId, String>): List<Seen> =
    run.solving.links[feature]?.let { held ->
        held.flatMapTo(LinkedHashSet()) { run.volumesRead(it) }.map { Seen.Is(it, identities[it]) }
    }.orEmpty()

/** The volumes [link] reads in this run: those its place lies on, and those its sketches lie on or take edges of. */
private fun PartEvaluator.Run.volumesRead(link: SnapLink): List<BodyId> = link.to.faces.map { it.body } +
    link.to.sketchesRead.flatMap { sketch -> (listOfNotNull(faceUnder(sketch)?.second) + uses.facesOf(sketch)).map { it.body } }

/** What this builds on ([buildsOn]), and what the links holding it read, as [links] gives them. */
private fun Feature.builtOn(links: Map<FeatureId, Set<FeatureId>>): Set<FeatureId> = buildsOn() + links[id].orEmpty()

/**
 * [run] given the construction [datums] a run placed: what is placed before any step as it is placed now, an edited
 * construction standing where it stands now, but where links hold it, as its step placed it where they put it.
 */
private fun restoreDatums(run: PartEvaluator.Run, datums: Map<FeatureId, DatumGeometry>) =
    datums.forEach { (id, datum) -> if (id !in run.datums || id in run.solving.links) run.datums[id] = datum }

/** Whether this is solved or placed before any step: a sketch, or a construction placed by its numbers alone. */
private val Feature.solvedFirstHere: Boolean get() = definition is SketchFeature || placedFirst

/** Whether this is a construction placed before any step: by its numbers, splitting nothing. */
private val Feature.placedFirst: Boolean
    get() = definition.datum != null && cutting == null

/** Whether this, a construction, could not be placed in [run]: not on a face, and placed by its numbers nowhere. */
private fun Feature.unplacedIn(run: PartEvaluator.Run) = definition.datum != null && id !in run.datums

/** What a run placed, the construction [datums] and the elements it [made], and what the links holding its steps [solved]. */
private class Placed(val datums: Map<FeatureId, DatumGeometry>, val made: Map<ElementId, Model>, val solved: SolvedSoFar)

/** Whether the step at [index], the edited one of [top], applied in order ([idle]), the steps after it are taken as they stand ([Skips.Going]). */
private fun Ledger.takesUpAfter(top: Top, index: Int, idle: Boolean) = index == top.from && idle && top.edited?.invoke(this) == true

/** Records each step of [ordered] that is part of a loop as failed, saying why. */
private fun Ledger.loopsOf(ordered: ScopeOrder, run: PartEvaluator.Run) = ordered.cyclic.forEach { id ->
    val problem = ordered.loopProblem(run.part, id, run::faceMakersOf)
    outcomes[id] = FeatureOutcome.Failed(problem)
    problems += problem
}

/**
 * By feature, the steps of [after] the order puts after it for what it is, of [run]'s part: those that read it by name,
 * through the faces their sketches lie on or a face it moves. One put after it only as what may change a volume it
 * reads ([Builds.COMES_AFTER]) reads what it changes, which is told by the volumes ([Later]), so is not among them.
 */
private fun ScopeOrder.neededBy(after: List<OrderStep>, run: PartEvaluator.Run): Map<FeatureId, List<FeatureId>> {
    val neededBy = LinkedHashMap<FeatureId, MutableList<FeatureId>>()
    // An element taken in reads what the element its instances are of makes.
    val included = after.mapNotNullTo(LinkedHashSet()) { (it as? OrderStep.Include)?.element }
    run.instancesOf.forEach { (source, instances) ->
        instances.filter { it in included }.forEach { neededBy.getOrPut(FeatureId(source.value), ::ArrayList) += FeatureId(it.value) }
    }
    // An element taken in reads where the constructions it needs stand, through the links holding what is within it.
    after.filterIsInstance<OrderStep.Include>().forEach { step ->
        needs[step].orEmpty().filterIsInstance<OrderStep.Apply>()
            .filter { run.part.featureOrNull(it.feature)?.definition?.datum != null }
            .forEach { neededBy.getOrPut(it.feature, ::ArrayList) += FeatureId(step.element.value) }
    }
    // One it waits for by no name or place of its own is among those it needs only where it moves a face it reads.
    val built = HowBuilt(run.part, run::faceMakersOf)
    val moving = run.part.features.filter { it.definition.facesMoved.isNotEmpty() }.map { OrderStep.Apply(it.id) }
    after.filterIsInstance<OrderStep.Apply>().forEach { step ->
        val reader = run.part.feature(step.feature)
        val builds = { read: OrderStep.Apply -> built.on(reader, read.feature) != Builds.COMES_AFTER }
        val moves = moving.filter { builds(it) && it in needs[step].orEmpty() }
        (writtenOut[step].orEmpty().filterIsInstance<OrderStep.Apply>().filter(builds) + moves).distinct()
            .forEach { neededBy.getOrPut(it.feature, ::ArrayList) += step.feature }
    }
    return neededBy
}

/**
 * Whether what is made before [feature], one feature of [run]'s part edited, may be carried on: it is a step of the
 * part's own scope that no step before it reads but by what it makes, so that edited again it changes nothing before
 * it. Not where links solve the part's places, nor of a chain made ahead, [lent], which carries nothing.
 */
private fun carries(run: PartEvaluator.Run, feature: FeatureId, lent: Boolean): Boolean {
    val edited = run.part.featureOrNull(feature)
    val definition = edited?.definition
    // A sketch, a construction placed before any step and a fillet row meeting others are read by steps before them in other ways.
    return !lent && edited != null && run.carriesLinks && edited.element == null && definition !is SketchFeature &&
        !(edited.placedFirst && feature !in run.solving.links) && (!joinable(edited) || feature !in run.meeting)
}

/**
 * The step of [part]'s own scope [feature] is applied in, as [Later] knows it: its own, or for one within an element,
 * the taking in of the element of the part's own scope it lies within.
 */
private fun stepOf(part: Part, feature: FeatureId): FeatureId =
    part.featureOrNull(feature)?.element?.let { FeatureId((listOf(it) + part.ancestors(it)).last().value) } ?: feature

/**
 * Whether [step], as [stepOf] names it, takes in an element of [run]'s part that may be taken in anew alone where what is
 * within it is edited: one of the part's own scope.
 */
private fun takenInAlone(run: PartEvaluator.Run, step: FeatureId, lent: Boolean): Boolean {
    val element = run.part.elementsById[ElementId(step.value)] ?: return false
    return !lent && run.carriesLinks && element.parent == null
}

/**
 * The step of [run]'s part to carry what is made before for an edit of [feature] ([carries]): the feature, or for a
 * sketch that one step alone is made from, that step; null where none may be carried.
 */
private fun carriedAt(run: PartEvaluator.Run, feature: FeatureId, lent: Boolean): FeatureId? {
    val edited = run.part.featureOrNull(feature) ?: return null
    if (edited.definition !is SketchFeature && !edited.placedFirst) return feature.takeIf { carries(run, it, lent) }
    // One links hold is placed by its step where they put it, which the steps carried read.
    if (feature in run.solving.links) return null
    // Gone through whole already, the part is looked through once more for the steps made from it, through sketches.
    val builtOn = run.part.features.associate { it.id to it.builtOn(run.links) }
    val through = ArrayDeque(listOf(feature))
    val reached = linkedSetOf(feature)
    val steps = ArrayList<Feature>()
    while (through.isNotEmpty()) {
        val on = through.removeFirst()
        run.part.features.filter { on in builtOn.getValue(it.id) && reached.add(it.id) }.forEach { builder ->
            if (builder.definition is SketchFeature) through += builder.id else steps += builder
        }
    }
    val reader = steps.singleOrNull()
    return reader?.takeIf { !edited.suppressed && !it.suppressed && it.takesAPlace && carries(run, it.id, lent) }?.id
}

/**
 * What each feature of a part reads by name ([names]) and the faces it is made after, as an evaluation hands them out:
 * carried from the evaluation before and worked out again only for the feature an edit changed ([Carrying]).
 */
private class HandedOut(private val names: (Feature) -> Set<String>) {
    private val reads = Carrying<FeatureId, Set<String>>()
    private val faceMakers = Carrying<FeatureId, List<FeatureId>>()

    /** What each feature of [part] reads by name, worked out again only for the feature [change] changed. */
    fun readsOf(part: Part, change: Change): Map<FeatureId, Set<String>> = when (change) {
        Change.None -> reads.unchanged()
        is Change.One -> reads.changing(change.feature, names(part.feature(change.feature)))
        is Change.Added -> reads.changing(change.feature, names(part.feature(change.feature)))
        is Change.Removed -> reads.changing(change.feature, null)
        Change.More -> reads.whole(part.features.associate { it.id to names(it) })
    }

    /** The faces each step of [run] is made after, where it has any ([PartEvaluator.Run.faceMakersOf]); found again only for the feature [change] changed. */
    fun faceMakersOf(run: PartEvaluator.Run, change: Change): Map<FeatureId, List<FeatureId>> = when {
        // What links hold changes the faces a feature reads with no feature changed.
        run.links.isNotEmpty() || change == Change.More -> faceMakers.whole(
            run.part.features.filterNot { it.suppressed }.associate { it.id to run.faceMakersOf(it) }.filterValues { it.isNotEmpty() },
        )
        else -> change.feature?.let { id ->
            val found = run.part.featureOrNull(id)?.takeIf { !it.suppressed }?.let(run::faceMakersOf)
            faceMakers.changing(id, found?.takeIf { it.isNotEmpty() })
        } ?: faceMakers.unchanged()
    }
}

/** What changed of a part between two evaluations: nothing, one feature in its place, the last one made or taken away, or more. */
private sealed interface Change {
    /** The one feature it changed; null where none, or more. */
    val feature: FeatureId? get() = null

    data object None : Change

    data class One(override val feature: FeatureId) : Change

    /** [feature] made after every other. */
    data class Added(override val feature: FeatureId) : Change

    /** [feature], made after every other, taken away. */
    data class Removed(override val feature: FeatureId) : Change

    data object More : Change
}

/**
 * What [now] changed of [was]: nothing, one feature in its place or at the end and nothing else, or more. Each feature is compared by
 * place, the very same one first, so an edit of one feature among many compares no other.
 */
private fun soleChange(was: Part, now: Part): Change = when {
    was === now -> Change.None
    !was.alikeButFeatures(now) -> Change.More
    now.features.size == was.features.size -> changedInPlace(was, now)
    now.features.size == was.features.size + 1 && was.beginsAs(now) -> Change.Added(now.features.last().id)
    now.features.size == was.features.size - 1 && now.beginsAs(was) -> Change.Removed(was.features.last().id)
    else -> Change.More
}

// What [now], with as many features as [was], changed of them ([soleChange]).
private fun changedInPlace(was: Part, now: Part): Change {
    var changed: FeatureId? = null
    for (place in (now.features as? EditedList)?.changedSince(was.features) ?: now.features.indices) {
        val before = was.features[place]
        val after = now.features[place]
        if (before === after || before == after) continue
        if (changed != null || before.id != after.id) return Change.More
        changed = after.id
    }
    return changed?.let(Change::One) ?: Change.None
}

/** Whether [other] is this part in all but its features, and the number the next one made takes, which nothing made reads. */
private fun Part.alikeButFeatures(other: Part): Boolean = copy(features = other.features, nextFeature = other.nextFeature) == other

/** Whether [longer]'s features begin as this part's do. */
private fun Part.beginsAs(longer: Part): Boolean =
    features.indices.all { features[it] === longer.features[it] || features[it] == longer.features[it] }

private fun standingOf(feature: Feature): String? = if (feature.moved) {
    "at ${feature.location} turned ${feature.rotation} about ${feature.origin} scaled ${feature.scale} in ${feature.mirroredIn}"
} else {
    null
}

/** What a feature that makes and changes nothing computes, as an extrusion 0 long or a blend acting on nothing. */
private val NOTHING_MADE = Computed(emptyMap(), emptyList(), FeatureOutcome.Done(modified = emptyList()))

/** Whether [this] runs its distance and that is 0, as [length] reads it. */
private fun ExtrudeFeature.runs0(length: (String, String) -> Double) = extent == Extent.Distance && length(distance, "distance") == 0.0

/** What an extrusion 0 long computes: nothing, and for one of a face the outline it would sweep, for its arrow to stand on. */
private fun nothingOf(extrusion: ExtrudeFeature, bodies: Map<BodyId, Body>, part: Part) =
    outlineOf(extrusion.profile, "an extrusion sweeps", bodies, part)?.let(NOTHING_MADE::sweeping) ?: NOTHING_MADE

/** What one feature does to the model, kept in the cache. */
internal class Computed(
    val bodies: Map<BodyId, Volume>,
    val removed: List<BodyId>,
    val outcome: FeatureOutcome,
    val tool: Body? = null,
    val declared: Map<String, Quantity>? = null,
    val script: Script? = null,
    val handles: List<ScriptHandle>? = null,
    val datum: DatumGeometry? = null,
    val derived: Map<BodyId, Derivation> = emptyMap(),
    /** What is wrong with a result the feature still made, as an imported solid that is not valid to the model's tolerance. */
    val problems: List<Problem> = emptyList(),
    /** The colours its bodies were given, as a file gives its solids theirs. */
    val colours: Map<BodyId, BodyColours> = emptyMap(),
    /** Whether it split a face in pieces, each named after what split it before: names that tell the order of the cuts. */
    val splits: Boolean = false,
) {
    /** The same result with [bodies] in place of those it made. */
    fun withBodies(bodies: Map<BodyId, Volume>) =
        Computed(bodies, removed, outcome, tool, declared, script, handles, datum, derived, problems, colours, splits)

    /** The same result with the parameters a script declared, the script itself and its parameters' handles. */
    fun with(declared: Map<String, Quantity>, script: Script, handles: List<ScriptHandle>) =
        Computed(bodies, removed, outcome, tool, declared, script, handles, datum, derived, problems, colours)

    /**
     * The same result, what its targets say told of the bodies [there] now: a result stands while the bodies it lay clear
     * of come and go, so of what it decided only those still there stand, and a body kept out by name that is there now
     * is told as kept out. What it lay clear of or does not list is not recorded, so this looks at the few it decided.
     */
    fun among(there: Set<BodyId>, feature: Feature): Computed {
        val done = outcome as? FeatureOutcome.Done ?: return this
        val resolution = done.targets ?: return this
        val scope = feature.scope.takeIf { feature.definition.operation != null && feature.definition.operation != Operation.NewBody }
            ?: return this
        val standing = resolution.decisions.filter { it.body in there }
        val decided = standing.mapTo(LinkedHashSet()) { it.body }
        val keptOut = scope.exclude.filter { it in there && it !in decided && it.creator != feature.id }
            .map { TargetDecision(it, TargetReason.EXCLUDED) }
        if (keptOut.isEmpty() && standing.size == resolution.decisions.size) return this
        return ending(done.copy(targets = TargetResolution((standing + keptOut).sortedBy { it.body })))
    }

    /** Whether it says nothing that could name another feature: it neither failed nor found anything wrong. */
    val saysNothing: Boolean get() = outcome !is FeatureOutcome.Failed && problems.isEmpty()

    /**
     * Whether it took from volumes there with a volume of its own and did no more: none made, none emptied, no face
     * split in pieces, nothing wrong.
     */
    val onlyCuts: Boolean
        get() = tool != null && removed.isEmpty() && problems.isEmpty() && !splits &&
            (outcome as? FeatureOutcome.Done)?.let { it.created.isEmpty() && it.removed.isEmpty() } == true

    /**
     * The same result of acting with a volume, noting whether it [splits] a face: whether a volume it changed has a face
     * named as none of that volume was [before], nor any of the volume it acted with.
     */
    fun namingAmong(before: Map<BodyId, Volume>): Computed {
        val own = tool?.faces?.mapTo(LinkedHashSet()) { it.name } ?: return this
        // Names are the same where a solid stands and where it is placed.
        val split = bodies.any { (id, volume) ->
            val had = before[id]?.solid?.faces.orEmpty().mapTo(LinkedHashSet()) { it.name }
            volume.solid.faces.any { it.name !in had && it.name !in own }
        }
        if (!split) return this
        return Computed(bodies, removed, outcome, tool, declared, script, handles, datum, derived, problems, colours, splits = true)
    }

    /** The same result with [outcome] instead of its own. */
    fun ending(outcome: FeatureOutcome) =
        Computed(bodies, removed, outcome, tool, declared, script, handles, datum, derived, problems, colours)

    /** The same result, its outcome saying which outline a linked extrusion swept. */
    fun sweeping(swept: ProfileDefinition.Frozen) = Computed(
        bodies,
        removed,
        (outcome as? FeatureOutcome.Done)?.copy(swept = swept) ?: outcome,
        tool,
        declared,
        script,
        handles,
        datum,
        derived,
        problems,
        colours,
    )

    /** The same result of a plane that takes its place among the features, lying where [plane] says. */
    fun placed(plane: DatumGeometry?) =
        Computed(bodies, removed, outcome, tool, declared, script, handles, plane, derived, problems, colours)
}

/**
 * The same result with each body that came apart into pieces given way to its pieces, each a derived body: a body it
 * made, made as its pieces; one it changed, emptied by them, where it left it in more pieces than it stood in [before].
 * A volume already in pieces that do not touch, as a bearing a file writes as its races and balls, stays one where the
 * feature parted none of it. A feature that failed made nothing to take apart.
 */
private fun Computed.apart(feature: FeatureId, before: Map<BodyId, Body>, tolerance: Tolerance): Computed {
    val done = outcome as? FeatureOutcome.Done ?: return this
    val (kept, pieces) = apart(feature, bodies.laidOutView(), tolerance) { id -> before[id]?.pieces(tolerance)?.size ?: 1 }
    if (pieces.isEmpty()) return this
    val split = pieces.values.map { it.from }.toSet()
    val made = pieces.keys.toList()
    return Computed(
        kept.asVolumes(),
        removed + done.modified.filter { it in split },
        done.copy(
            created = done.created.filterNot { it in split } + made,
            modified = done.modified.filterNot { it in split },
            removed = done.removed + done.modified.filter { it in split },
        ),
        tool,
        declared,
        script,
        handles,
        datum,
        derived + pieces,
        problems,
        colours + pieces.mapNotNull { (piece, how) -> colours[how.from]?.let { piece to it } },
    )
}

/** What [operation] does with its volume, as a verb. */
private fun verbOf(operation: Operation): String = when (operation) {
    Operation.NewBody -> "make"
    is Operation.Cut -> "cut"
    is Operation.Add -> "add"
    is Operation.Intersect -> "intersect"
}

/**
 * What the features of one scope made, with each body's cache identity and the cache keys read, the order the features
 * applied in, and what each element made on its own: a [Ledger]'s record, as values, kept for an element in the cache.
 */
private data class Model(
    val bodies: Map<BodyId, Volume>,
    val identities: Map<BodyId, String>,
    val outcomes: Map<FeatureId, FeatureOutcome>,
    val tools: Map<FeatureId, Body>,
    val declared: Map<FeatureId, Map<String, Quantity>>,
    val scripts: Map<FeatureId, Script>,
    val handles: Map<FeatureId, List<ScriptHandle>>,
    val problems: List<Problem>,
    val used: Set<String>,
    val order: List<FeatureId>,
    val elementBodies: Map<ElementId, Map<BodyId, Volume>>,
    val featureBodies: Map<FeatureId, Map<BodyId, Volume>>,
    val results: Map<FeatureId, String>,
    val derived: Map<BodyId, Derivation>,
    val colours: Map<BodyId, BodyColours>,
    /** What decided each feature's result but the volumes it met, by feature. */
    val givens: Map<FeatureId, String>,
    /** Whether every step applied in its place in the order: not where a drag under way held cuts back. */
    val inOrder: Boolean,
    val leads: Leads = Leads(),
    /** By composite element, the volumes its Combine children made of several, each with those it took in ([Evaluation.joins]). */
    val joins: Map<ElementId, Map<BodyId, Set<BodyId>>> = emptyMap(),
    /** By composite element that acted with its volume, what it did ([Evaluation.acted]). */
    val acted: Map<ElementId, FeatureOutcome> = emptyMap(),
    val inside: Inside? = null,
)

// The steps of an element keeping its children are noted, for one edited inside it to be applied again alone.
private fun Ledger.recordWithin(element: ElementId?, outside: Outside, run: PartEvaluator.Run) {
    if (element != null && outside === Outside.NONE && run.keepsChildren(element)) later = Later()
}

private fun Ledger.keepWithin(ordered: ScopeOrder, run: PartEvaluator.Run) {
    if (inOrder && problems.isEmpty()) later?.let { inside = Inside(this, ordered, it, run) }
}

private fun PartEvaluator.Run.keepsChildren(id: ElementId): Boolean {
    val element = part.element(id)
    val apart = !element.joined && element.operation == Operation.NewBody
    if (!apart || element.parent != null || element.link != null) return false
    if (solving.inert && solving.sketched.isEmpty()) return true
    val inside = part.within(id)
    fun held(feature: FeatureId) = part.featureOrNull(feature)?.element in inside
    return solving.elements.keys.none { it in inside } && solving.placed.keys.none { it in inside } &&
        solving.links.keys.none(::held) && solving.anew.keys.none(::held) && solving.sketched.keys.none(::held)
}

private fun Feature.canReplayIn(scope: ElementId, run: PartEvaluator.Run) =
    element == scope && !solvedFirstHere && (!joinable(this) || id !in run.meeting)

private class Inside(val ledger: Ledger, val order: ScopeOrder, val later: Later, run: PartEvaluator.Run) {
    private val needing = order.neededBy(order.steps, run)

    fun neededBy(feature: FeatureId): List<FeatureId> = needing[feature].orEmpty()
}

/**
 * What the features applied so far in one scope of one evaluation have made, recorded in place, so applying a feature
 * costs what it changes rather than all that came before it, as copying immutable maps would (a benchmark of 1,000
 * blocks spent most of its re-evaluation copying). It lives for one evaluation; [made] hands its record on as it is,
 * never copied. One begun [from] what another had recorded up to a step ([kept]) keeps that apart and records only what
 * comes after ([CarriedMap]).
 */
private class Ledger(val lineage: Lineage, from: Ledger? = null, copying: Boolean = false, lineageKnown: Boolean = true) {
    val bodies: MutableMap<BodyId, Volume> = from.carried(copying) { it.bodies }
    val identities: MutableMap<BodyId, String> = from.carried(copying) { it.identities }
    val outcomes: MutableMap<FeatureId, FeatureOutcome> = from.carried(copying) { it.outcomes }
    private val tools: MutableMap<FeatureId, Body> = from.carried(copying) { it.tools }
    private val declared: MutableMap<FeatureId, Map<String, Quantity>> = from.carried(copying) { it.declared }
    private val scripts: MutableMap<FeatureId, Script> = from.carried(copying) { it.scripts }
    private val handles: MutableMap<FeatureId, List<ScriptHandle>> = from.carried(copying) { it.handles }
    val problems: MutableList<Problem> = from?.problems?.let { if (copying) ArrayList(it) else CarriedList(it) } ?: ArrayList()
    val used: MutableSet<String> = from?.used?.let { if (copying) LinkedHashSet(it) else CarriedSet(it) } ?: LinkedHashSet()
    val order: MutableList<FeatureId> = from?.order?.let { if (copying) ArrayList(it) else CarriedList(it) } ?: ArrayList()
    val elementBodies: MutableMap<ElementId, Map<BodyId, Volume>> = from.carried(copying) { it.elementBodies }
    private val featureBodies: MutableMap<FeatureId, Map<BodyId, Volume>> = from.carried(copying) { it.featureBodies }
    private val results: MutableMap<FeatureId, String> = from.carried(copying) { it.results }
    private val derived: MutableMap<BodyId, Derivation> = from.carried(copying) { it.derived }
    val colours: MutableMap<BodyId, BodyColours> = from.carried(copying) { it.colours }
    val givens: MutableMap<FeatureId, String> = from.carried(copying) { it.givens }
    val met: MutableMap<FeatureId, Set<FeatureId>> = from.carried(copying) { it.met }
    val joins: MutableMap<ElementId, Map<BodyId, Set<BodyId>>> = from.carried(copying) { it.joins }
    val acted: MutableMap<ElementId, FeatureOutcome> = from.carried(copying) { it.acted }

    /**
     * What this has recorded so far, kept as it stands for another evaluation to begin from ([Ledger] from it): copied
     * once here, never again by those that begin from it, and never recorded into.
     */
    fun kept() = Ledger(lineage.copy(), this, copying = true)

    /** Whether every step so far applied in its place in the order. */
    var inOrder = true

    /** What the steps applied from here on saw and touched, where that is noted ([Going]). */
    var later: Later? = null
    var inside: Inside? = null

    // Every map carried on from the ledger this began from, in one order.
    val maps: List<MutableMap<*, *>>
        get() = listOf(
            bodies, identities, outcomes, tools, declared, scripts, handles, elementBodies, featureBodies, results, derived, colours,
            givens, met, joins, acted,
        )

    /** What feature [id] acted with, or the bodies it made: the volume a pattern of it repeats. */
    fun volumesOf(id: FeatureId): List<Volume> = tools[id]?.let { listOf(Volume.of(it)) } ?: featureBodies[id]?.values?.toList().orEmpty()

    /** The bodies around a scope, and theirs with this one's, for an element within it to read links from. */
    fun seen(outside: Outside): Outside = Outside(outside.bodies + bodies, outside.identities + identities)

    /** The cache identity of what feature [id] did, which a pattern of it keys its own result with. */
    fun resultOf(id: FeatureId): String? = results[id]

    /** The box of volumes that are not here and lie about these all the same: those of a part's other chains ([Ahead]). */
    var around: Aabb? = null

    var reach = Reach()
        private set

    /** The box a step taken up again measures, all the volumes as they stood in its turn ([Later.takeUp]); none where it is not one. */
    var measuring: Aabb? = null

    /**
     * The one of [results] that holds of the bodies so far: one last applied to them as they are, which holds as it did;
     * else the first that still does, one that held of them as they were before held against those changed since alone
     * ([Lineage]), and any other against each of them again, [checked] told of each so held.
     */
    fun <T> known(results: List<Remembered<T>>, linear: Double, checked: () -> Unit): Remembered<T>? =
        results.firstOrNull { it.leads.from(state) } ?: results.firstOrNull { result ->
            // A volume it read by its cache identity that is another now fails it, however the states between are told.
            if (result.seen.any { it is Seen.Is && !it.holds(bodies, identities, linear) }) return@firstOrNull false
            val beside = lineage.besideFor(result.leads.source)
            if (beside == null) checked()
            // Taken up as in its turn, a result held elsewhere is held again by what it read by name alone, each looked up.
            val passed = beside == null && lineage.inTurn && result.seen.any { it !is Seen.Is && it !is Seen.Measured }
            !passed && result.seen.all { seen ->
                when {
                    seen is Seen.Measured -> seen.holdsIn(allBox())
                    beside != null -> seen.holdsBeside(bodies, identities, linear, beside)
                    else -> seen.holds(bodies, identities, linear)
                }
            }
        }

    /** The state of the bodies so far, by number: none to begin with, and after each step what that step [Leads] to. */
    var state = 0
        private set

    init {
        if (from != null) {
            inOrder = from.inOrder
            reach = from.reach.copy()
            state = from.state
            if (!copying && lineageKnown) {
                lineage.take(from.lineage)
            } else if (!copying) {
                lineage.pinned()
            }
        }
    }

    /**
     * The bodies so far are as [step] left them by the result that [leads], which [touched] those named: a state told
     * apart from every other by a [fresh] number.
     */
    fun left(step: OrderStep, leads: Leads, touched: () -> Set<BodyId>, fresh: () -> Int) {
        if (lineage.inTurn) {
            state = lineage.appliedInTurn(step, leads, state, touched, fresh)
            return
        }
        val from = state
        state = leads.on(state, fresh)
        lineage.applied(step, leads, from, state, touched)
    }

    /**
     * The volumes [written] were put in as another evaluation made them ([replayOnto]): a state told apart from every
     * other by a [fresh] number, those volumes changed since the state before.
     */
    fun wroteIn(written: Set<BodyId>, fresh: () -> Int) {
        val from = state
        state = fresh()
        lineage.wroteIn(written, from, state)
    }

    /** What feature [feature] did, its bodies identified by the cache key [key] they came from. */
    fun record(feature: FeatureId, computed: Computed, key: String) {
        // A piece of a body made before keeps that body's colours, which go with it.
        computed.derived.forEach { (piece, how) ->
            if (piece !in computed.colours) colours[how.from]?.let { colours[piece] = it }
        }
        computed.bodies.values.forEach(reach::add)
        computed.removed.forEach {
            bodies.remove(it)?.let(reach::remove)
            identities.remove(it)
            colours.remove(it)
        }
        colours.putAll(computed.colours)
        computed.bodies.forEach { (id, body) -> bodies.put(id, body)?.let(reach::remove) }
        computed.bodies.keys.forEach { identities[it] = "$key:$it" }
        outcomes[feature] = computed.outcome
        computed.tool?.let { tools[feature] = it }
        computed.declared?.let { declared[feature] = it }
        computed.script?.let { scripts[feature] = it }
        computed.handles?.let { handles[feature] = it }
        featureBodies[feature] = computed.bodies
        results[feature] = key
        derived.putAll(computed.derived)
        (computed.outcome as? FeatureOutcome.Failed)?.problem?.let { problems += it }
        problems += computed.problems
    }

    /** What [element] made on its own, added to this scope. */
    fun include(element: ElementId, made: Model) {
        made.bodies.values.forEach(reach::add)
        made.bodies.forEach { (id, body) -> bodies.put(id, body)?.let(reach::remove) }
        identities.putAll(made.identities)
        outcomes.putAll(made.outcomes)
        tools.putAll(made.tools)
        declared.putAll(made.declared)
        scripts.putAll(made.scripts)
        handles.putAll(made.handles)
        problems += made.problems
        used += made.used
        // Taken in anew where a step taken up reaches it, it stands in the order where it stood.
        if (element !in elementBodies) order += made.order
        elementBodies.putAll(made.elementBodies)
        elementBodies[element] = made.bodies
        featureBodies.putAll(made.featureBodies)
        results.putAll(made.results)
        derived.putAll(made.derived)
        colours.putAll(made.colours)
        givens.putAll(made.givens)
        joins.putAll(made.joins)
        acted.putAll(made.acted)
        inOrder = inOrder && made.inOrder
    }

    /** What this recorded, handed on as it is: nothing records here after. */
    fun made() = Model(
        bodies,
        identities,
        outcomes,
        tools,
        declared,
        scripts,
        handles,
        problems,
        used,
        order,
        elementBodies,
        featureBodies,
        results,
        derived,
        colours,
        givens,
        inOrder,
        joins = joins,
        acted = acted,
        inside = inside,
    )
}

/** The bodies so far for a feature's computation to read, noting what it reads of them. */
private fun Ledger.watching(linear: Double, input: PreviewBodies.Source? = null) =
    Watched(bodies, identities, linear, around, joins, input) { allBox() }

/**
 * Boxes all the volumes lie between in the turn of a step that [measured] the box they lay in then, where it measures as it
 * did: of the volumes [changed] since, each as it stood then ([stood], else as [before] left it) and stands now in [now],
 * the rest as they were.
 * The box now lies between the box then with those now added and the box their sides reach, a side reached only by one
 * changed stood back to those now; null where those two measure otherwise, so how far they reach is not told.
 */
private fun measuredInTurn(
    measured: List<Seen.Measured>,
    changed: Set<BodyId>,
    before: Ledger,
    now: Ledger,
    stood: (BodyId) -> Stood?,
): Between? {
    val then = measured.first().box ?: return null
    val made = changed.mapNotNull { now.bodies[it]?.bounds }.reduceOrNull(Aabb::union)
    val gone = changed.mapNotNull { id -> stood(id).let { if (it != null) it.bounds else before.bodies[id]?.bounds } }
    val most = made?.let(then::union) ?: then

    // A side's least reach now: as it was, where no volume changed reached it, with those now; else those now alone.
    fun side(was: Double, low: Boolean, of: (Aabb) -> Double): Double? {
        val now = made?.let(of)
        return when {
            gone.any { if (low) of(it) <= was else of(it) >= was } -> now
            now == null -> was
            low -> minOf(was, now)
            else -> maxOf(was, now)
        }
    }
    val sides = listOf(
        side(then.minX, true, Aabb::minX),
        side(then.minY, true, Aabb::minY),
        side(then.minZ, true, Aabb::minZ),
        side(then.maxX, false, Aabb::maxX),
        side(then.maxY, false, Aabb::maxY),
        side(then.maxZ, false, Aabb::maxZ),
    )
    val least = sides.takeIf { null !in it }?.requireNoNulls()?.let { Aabb(it[0], it[1], it[2], it[3], it[4], it[5]) }
    return least?.takeIf { measured.all { it.holdsIn(most) && it.holdsIn(least) } }?.let { Between(most, it) }
}

/**
 * The volumes of this scope that features within [element] link to faces of, each as it is now: what the element's own
 * result reads around it ([Run.reachingOut]); none where it reaches out to none.
 */
private fun Ledger.linkedAround(element: ElementId, run: PartEvaluator.Run): List<Seen> {
    if (element !in run.reachingOut) return emptyList()
    val inside = run.part.within(element)
    return run.part.features.filter { it.element in inside }.flatMap(run::linksRead).map { it.body }.distinct()
        .filter { it in bodies }.map { Seen.Is(it, identities[it]) }
}

/** What the links made by snapping holding [element], or what is within it, read around it: the volumes their places lie on. */
private fun Ledger.snappedAround(element: ElementId, run: PartEvaluator.Run): List<Seen> =
    run.volumesWithin[element].orEmpty().filter { it in bodies }.map { Seen.Is(it, identities[it]) }

/** The box all the volumes so far lie in, with those [Ledger.around]: or the one a step taken up again measures. */
private fun Ledger.allBox(): Aabb? = measuring ?: listOfNotNull(reach.box { bodies.values }, around).reduceOrNull(Aabb::union)

/** The map [of] this ledger reads, copied where [copying], else carried on from it; a map of its own where there is no ledger. */
private fun <K, V : Any> Ledger?.carried(copying: Boolean, of: (Ledger) -> Map<K, V>): MutableMap<K, V> = when {
    this == null -> LinkedHashMap()
    copying -> LinkedHashMap(of(this))
    else -> CarriedMap(of(this))
}

/**
 * Where sketch [id] lies when that is known without the bodies: moved by [offset] in its [parent]'s plane, its frozen
 * plane where its scope stands, or the construction plane it is [lying] on. Null for one on a principal plane, on a
 * face, or in a parent on a face.
 */
private fun placedPlane(
    id: FeatureId,
    sketch: SketchDefinition,
    parent: PartEvaluator.SketchComputed?,
    lying: Lying,
    offset: Vec3,
): Frame? {
    val (on, scope, later) = lying
    val moved = { frame: Frame -> frame.copy(origin = frame.toWorld(offset)) }
    val plane = (on as? DatumGeometry.Plane)?.frame
    val problem = when {
        sketch.parent != null && parent == null -> Problem(
            "the sketch it lies in is not there, or holds it in turn",
            id,
            remedy = "move it into another sketch, or out on its own",
        )
        sketch.parent != null && parent?.solve == null ->
            Problem("the sketch it lies in could not be placed", id, remedy = "fix that sketch first")
        onPlaneAlone(sketch) && plane == null && !later ->
            Problem(
                "the construction plane it is drawn on is not there",
                remedy = "draw it on another plane, or restore that one",
            )
        else -> null
    }
    problem?.let { throw SketchSetupFailure(it) }
    return when {
        sketch.parent != null -> parent?.plane?.let(moved)
        sketch.fixed != null -> moved(sketch.fixed.frame().transformed(scope))
        sketch.faceLink != null || sketch.face != null -> null
        else -> plane?.let(moved)
    }
}

/**
 * What a sketch lies on besides its parent: the construction plane [on], placed [later] where it is on a face, or
 * else a principal plane where its [scope] stands.
 */
private data class Lying(val on: DatumGeometry?, val scope: Transform, val later: Boolean = false)

/** Each of the volumes [ids] as it stands now; none for one not there. */
private fun Ledger.stoodAs(ids: Collection<BodyId>): Map<BodyId, StoodAs?> =
    ids.associateWith { id -> bodies[id]?.let { StoodAs(it, identities[id]) } }

/** What an element taken in saw of the volumes there, the volumes it [touched], and each as it stood just [before]. */
private class Took(val seen: List<Seen>, val touched: Set<BodyId>, val before: Map<BodyId, StoodAs?>)

/** Whether [made] only cuts, splitting no face, and leaves each volume it takes from in the box it lay in. */
private fun Ledger.cutsInPlace(made: Computed): Boolean =
    made.onlyCuts && made.bodies.all { (id, body) -> bodies[id]?.bounds == body.bounds }

/**
 * What [element] made on its own, taken in as the volume it acted with, by the cache key [key] its action came from:
 * all it made inside it kept, as [include] keeps it, but for its volumes, which are no volumes of this scope; and
 * the volumes it [did] change or empty changed so.
 */
private fun Ledger.actedWith(element: ElementId, made: Model, did: Computed, key: String) {
    include(element, made.copy(bodies = emptyMap(), identities = emptyMap(), colours = emptyMap()))
    elementBodies[element] = made.bodies
    did.removed.forEach {
        bodies.remove(it)?.let(reach::remove)
        identities.remove(it)
        colours.remove(it)
    }
    did.bodies.forEach { (id, body) ->
        bodies.put(id, body)?.let(reach::remove)
        reach.add(body)
        identities[id] = "$key:$id"
    }
    (did.outcome as? FeatureOutcome.Failed)?.problem?.let { problems += it }
    acted[element] = did.outcome
}

/**
 * The values a part's expressions read, with those of its document's own, and the problems found evaluating them; and
 * [exact], each value in scope that has one exactly.
 */
private class Scope(
    val inScope: Map<String, Quantity>,
    val ofDocument: Map<String, Quantity>,
    val problems: List<Problem>,
    val exact: Map<String, ExactQuantity>,
)

/**
 * The values [part]'s expressions read: [shared], the document's parameters, evaluated among themselves, then the
 * part's own, which may read the document's. A part's own parameter of the same name as one of the document's gives
 * the value inside the part, and is a problem; one that has no value leaves its name without one there, never with the
 * document's.
 */
private fun scopeOf(part: Part, shared: List<Parameter>): Scope {
    val (ofDocument, documentProblems) = parameterValues(shared, ParameterScope.DOCUMENT)
    val own = part.parameters.mapTo(LinkedHashSet()) { it.name }
    val (inScope, partProblems) = parameterValues(part.parameters, ParameterScope.PART, ofDocument - own)
    val collisions = shared.filter { it.name in own }.map {
        Problem(
            "${it.name} is also a parameter of the document; this part uses its own value",
            parameter = it.name,
            remedy = "rename one of them",
            parameterScope = ParameterScope.PART,
        )
    }
    val ofDocumentExactly = exactValues(shared, ofDocument.keys, emptyMap())
    val exact = exactValues(part.parameters, inScope.keys, ofDocumentExactly - own)
    return Scope(inScope, ofDocument, documentProblems + collisions + partProblems, exact)
}

/**
 * Each of [parameters] exactly, in the order [evaluated] gives their values, each reading those before it and [known]:
 * a parameter whose definition has no exact value is left out, and so is each that reads it.
 */
private fun exactValues(
    parameters: List<Parameter>,
    evaluated: Set<String>,
    known: Map<String, ExactQuantity>,
): Map<String, ExactQuantity> {
    val definitions = parameters.associate { it.name to it.expression }
    return evaluated.filter { it in definitions }.fold(known) { values, name ->
        val exact = parseMaths(definitions.getValue(name)).valueOrNull()?.exactly(values::get)
        if (exact != null) values + (name to exact) else values
    }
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
        val middle = Vec3((box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2, (box.minZ + box.maxZ) / 2)
        val (point, direction) = when (role) {
            ParameterRole.X -> middle to Vec3.X
            ParameterRole.Y -> middle to Vec3.Y
            ParameterRole.Z -> middle to Vec3.Z
            ParameterRole.WIDTH -> Vec3(box.maxX, middle.y, middle.z) to Vec3.X
            ParameterRole.HEIGHT -> Vec3(middle.x, middle.y, box.maxZ) to Vec3.Z
        }
        val literal = (parameter.value as? Expression.Negation)?.operand ?: parameter.value
        ScriptHandle(parameter.name, role, (literal as? Expression.Literal)?.control, point, direction)
    }

/** [this] body, built at its own origin, moved [by] to where it stands. */
private fun Body.placedAt(by: Transform): Body = if (by == Transform.IDENTITY) this else transformed(by)

/**
 * Volume [id], [body], with the edges [definition] blends blended, as wide as [sizeAt] says, by [blend], but on each half a cut divided it
 * into that the blend has unlinked: those are blended after the rest, each its own size, its edges
 * found again on what the rest left, which they never touched (the blend forks at the cut, never
 * split or rewritten).
 */
private fun forkedBlend(
    definition: BlendFeature,
    id: BodyId,
    body: Body,
    sizeAt: (FaceReference?) -> BlendSizes,
    blend: (Body, List<Edge>, BlendSizes) -> Body,
): Body {
    val own = definition.forks.filter { !it.linked }.mapNotNull { fork -> body.shellAt(fork.at)?.let { fork to it } }
        .distinctBy { it.second }
    val apart = own.flatMap { (_, shell) -> shell.flatMap { it.edges } }.toCollection(LinkedHashSet())
    val rest = blendedEdges(definition, id, body).filter { it !in apart }
    var result = if (rest.isEmpty()) body else blend(body, rest, sizeAt(null))
    for ((fork, _) in own) {
        val shell = result.shellAt(fork.at)?.flatMap { it.edges }?.toCollection(LinkedHashSet()) ?: continue
        val its = blendedEdges(definition, id, result).filter { it in shell }
        if (its.isNotEmpty()) result = blend(result, its, sizeAt(fork.at))
    }
    return result
}

private fun applyRimBlend(
    entry: Map.Entry<BodyId, Volume>,
    definition: BlendFeature,
    context: Pair<String, Tolerance>,
    sizeAt: (FaceReference?) -> BlendSizes,
    kernel: (Outcome<Body>) -> Body,
): Computed? {
    val (id, volume) = entry
    val (named, tolerance) = context
    val rim = volume.closed ?: return null
    if (sizeAt(null).first == 0.0 && rim.appliesTo(volume.solid, id, definition)) return NOTHING_MADE
    val rounded = rim.rounded(volume.solid, id, definition, named) { sizeAt(null).first }
    return when {
        rounded != null -> modifiedVolumes(mapOf(id to volume.withSolid(rounded)))
        rim.consumed(id, definition) -> {
            val next = rim.crossed(definition, sizeAt(null).first)
            if (next == null) {
                NOTHING_MADE
            } else {
                val deleted = kernel(Heals.deleteFaces(volume.solid, setOf(next), tolerance))
                modifiedVolumes(mapOf(id to volume.withSolid(deleted)))
            }
        }
        else -> rim.continuedOn(volume.solid, id, definition)?.let { edges ->
            val made = blendContinuedRim(volume.solid, edges, definition to sizeAt(null), named to tolerance, kernel)
            modifiedVolumes(mapOf(id to volume.withSolid(made)))
        }
    }
}

private fun blendContinuedRim(
    solid: Body,
    edges: List<Edge>,
    blend: Pair<BlendFeature, BlendSizes>,
    context: Pair<String, Tolerance>,
    kernel: (Outcome<Body>) -> Body,
): Body {
    val (definition, sizes) = blend
    val (named, tolerance) = context
    val direct = definition.blendOf(solid, edges, sizes, named, tolerance)
    if (direct is Outcome.Done || edges.size <= 1) return kernel(direct)
    val split = edges.fold(solid) { cur, edge ->
        val next = definition.blendOf(cur, listOf(edge), sizes, named, tolerance)
        (next as? Outcome.Done)?.value ?: cur
    }
    return if (split !== solid) split else kernel(direct)
}

/**
 * [body] with [edges] rounded or bevelled as this blend does, [size] wide, its faces named after [name]; [resized] where a
 * file's blend was taken off for it.
 */
private fun BlendFeature.blendOf(
    body: Body,
    edges: List<Edge>,
    size: BlendSizes,
    name: String,
    tolerance: Tolerance,
    resized: Boolean = false,
    preview: PreviewRun.Step? = null,
): Outcome<Body> = when (shape) {
    BlendShape.FILLET -> if (preview != null && edges.isNotEmpty() && edgeFillet) {
        preview.fillet(body, edges, size.first, name, tangentFromOldFile, resized)
    } else {
        Blends.filletMade(body, edges, size.first, name, tolerance, tangentFromOldFile, corner = corner, resized = resized)
    }
    BlendShape.CHAMFER -> Blends.chamfer(
        body,
        edges,
        size.first,
        name,
        tolerance,
        tangentFromOldFile,
        second = size.second,
        along = along?.let { named -> body.faces.map { it.name }.filter { baseOf(it) == named }.toSet() }.orEmpty(),
        corner = corner,
    )
}

private val BlendFeature.edgeFillet: Boolean
    get() = corner == BlendCorner.TOOL_ACCURATE && faces.isEmpty() && bodies.isEmpty() && forks.isEmpty()

/** What a blend is sized by: its radius or first distance, and a chamfer's second distance (the first for a fillet). */
private data class BlendSizes(val first: Double, val second: Double)

private val BlendShape.sizeWord: String get() = if (this == BlendShape.FILLET) "radius" else "distance"

/** The bodies of these that have edges [definition] blends, each with those edges. */
private fun Map<BodyId, Body>.blending(definition: BlendFeature): Map<BodyId, List<Edge>> =
    having("edges of $definition") { id, body -> blendedEdges(definition, id, body).isNotEmpty() }
        .mapValues { (id, body) -> blendedEdges(definition, id, body) }

/**
 * The edges of [body], [id], that [definition] blends: those it names, each of its chains as the body has it, every edge
 * round each face it names, any piece of it, and every sharp edge of the body where it names the volume: the lines
 * where its rounds meet their sides have no corner to blend.
 */
internal fun blendedEdges(definition: BlendFeature, id: BodyId, body: Body): List<Edge> {
    if (definition.on.isNotEmpty() && id !in definition.on) return emptyList()
    if (id in definition.bodies) return Blends.sharp(body, body.edges)
    // Read from the faces it names and those beside them alone, unless it follows chains: kept for a body a move made
    // from this one where it made none of them anew, as each step of a drag elsewhere in the solid does.
    if (definition.chains.isNotEmpty()) return edgesNamed(definition, body)
    return body.keptOrCarried(BlendedEdgesOf(definition)) {
        val names = definition.edges.flatMap { listOf(FaceName(it.first.value), FaceName(it.second.value)) } +
            definition.faces.map { FaceName(it.value) }
        val read = body.facesAnsweringAny(names).flatMapTo(LinkedHashSet()) { body.facesBeside(it) + it }
        edgesNamed(definition, body) to read
    }
}

/** The key a blend's edges ([blendedEdges]) are kept with on a body by. */
private data class BlendedEdgesOf(val definition: BlendFeature)

private fun edgesNamed(definition: BlendFeature, body: Body): List<Edge> {
    val named = definition.edges.flatMap { edgesNamedBy(body, it) }
    val chained = definition.chains.flatMap { chainOn(body, it) }
    val faces = definition.faces.map { FaceName(it.value) }
    val round = body.facesAnsweringAny(faces).flatMap { it.edges }
    return (named + chained + round).distinct()
}

/**
 * Chain [chain] as [body] has it (report 642): found from the first of its edges the body still has, as a double click
 * on that edge with its face [EdgeChain.along] selected finds it, then from any of the others that chain left out, as
 * where an edit broke the chain in two; so a blend of a chain blends what picking the chain on this body would.
 */
private fun chainOn(body: Body, chain: EdgeChain): List<Edge> {
    val along = FaceName(chain.along.value)
    val found = LinkedHashSet<Edge>()
    for (piece in chain.edges.flatMap { edgesNamedBy(body, it) }) {
        if (piece in found) continue
        val reference = body.facesAnswering(along).firstOrNull { face -> piece in face.edges }
        found += reference?.let { EdgeChains.chainOf(body.faces, piece, it) } ?: listOf(piece)
    }
    return found.toList()
}

// By scope, the steps a priority put past one they act with: worked out only where the order put any past another.
private fun Orders.placedOf(part: Part, end: Model): Map<ElementId?, Map<OrderStep, PlacedPast>> =
    (listOf(null) + part.elements.map { it.id }).associateWith { scope ->
        placedPast(flipsOf(scope), stepsOf(scope)) { step ->
            when (step) {
                is OrderStep.Apply -> {
                    val made = end.featureBodies[step.feature].orEmpty()
                    val targets = (end.outcomes[step.feature] as? FeatureOutcome.Done)?.targets?.targets.orEmpty()
                    Reached(made.keys + targets, boxOf(made.values + listOfNotNull(end.tools[step.feature]?.let(Volume::of))))
                }
                is OrderStep.Include -> end.elementBodies[step.element].orEmpty().let { Reached(it.keys, boxOf(it.values)) }
            }
        }
    }.filterValues { it.isNotEmpty() }

/**
 * What an element's level holds less every name in it, and those names: names decide only what is said, so they are
 * kept out of its key, and a result that says something is made anew once one of them is another, naming each as the
 * user now calls it.
 */
private fun unnamedLevel(
    features: List<Feature>,
    elements: List<Element>,
    namesOf: (Feature) -> List<String?>,
): Pair<List<Any>, List<Any?>> = listOf(elements.map { it.copy(name = "") }, features.map { it.copy(name = "") }) to
    features.map { listOf(it.name) + namesOf(it) } + elements.map { it.name }

/** The length [expression] gives with [parameters]; a problem, as [FeatureFailure], where it gives none. */
internal fun measuredLength(expression: String, what: String, parameters: Map<String, Quantity>): Double =
    measured(expression, what, Dimension.LENGTH, parameters)

/** The [dimension] [expression] gives with [parameters], in the model's units; a problem where it gives none. */
internal fun measured(expression: String, what: String, dimension: Dimension, parameters: Map<String, Quantity>): Double {
    val quantity = when (val value = evaluateExpression(expression, parameters)) {
        is Checked.Accepted -> value.value
        is Checked.Rejected -> throw FeatureFailure(Problem("$what '$expression': ${value.diagnostics.first().message}"))
    }
    val problem = when {
        quantity.dimension != dimension -> Problem("$what '$expression' is ${quantity.dimension}, not $dimension")
        !quantity.value.isFinite() -> Problem(notFinite(what, expression), remedy = NOT_FINITE_REMEDY)
        else -> return quantity.value
    }
    throw FeatureFailure(problem)
}

/**
 * Where the faces a code feature's [inputs] read lie among [bodies], each from the script's own zero [at], so what
 * a script places by one lands on it; one whose face is not there is the named problem.
 */
private fun facesOf(inputs: Map<String, FaceLink>, bodies: Map<BodyId, Body>, at: Transform): Map<String, FaceValue> =
    inputs.mapValues { (name, link) ->
        val face = link.faces(bodies).firstOrNull() ?: throw FeatureFailure(
            Problem("the face '$name' reads is not there", remedy = "pick a face of the model for it in the inspector"),
        )
        val frame = planeOf(face) ?: throw FeatureFailure(
            Problem("the face '$name' reads is not flat", remedy = "pick a flat face of the model for it in the inspector"),
        )
        // Read in the script's own coordinates, from where it stands.
        val local = frame.transformed(at.inverse())
        FaceValue(
            Quantity(local.origin.x, Dimension.LENGTH),
            Quantity(local.origin.y, Dimension.LENGTH),
            Quantity(local.origin.z, Dimension.LENGTH),
            FaceNormal(local.z.x, local.z.y, local.z.z),
            Quantity(face.area(), Dimension.AREA),
        )
    }

/** What scripts read of faces, `wall.x`, `wall.area`, `wall.normal.z`, as the value lookup of a build resolves them. */
private fun coordinatesOf(faces: Map<String, FaceValue>): Map<String, Quantity> = faces.entries.flatMap { (name, face) ->
    listOf(
        "$name.x" to face.x,
        "$name.y" to face.y,
        "$name.z" to face.z,
        "$name.area" to face.area,
        "$name.normal.x" to Quantity.number(face.normal.x),
        "$name.normal.y" to Quantity.number(face.normal.y),
        "$name.normal.z" to Quantity.number(face.normal.z),
    )
}.toMap()

/**
 * Fails as a script whose [operation] acts with a volume and makes none does, at the last line of its [source] (report 605); where it
 * ends with a value it named, `val pin = cylinder(...)`, and ending it with that name [makesVolume], that is offered as
 * the fix.
 */
private fun noVolume(operation: Operation, source: String, makesVolume: (String) -> Boolean): Nothing {
    val written = source.trimEnd()
    val line = written.substring(written.lastIndexOf('\n') + 1)
    val edit = LAST_VAL.find(line)?.groupValues?.get(1)?.let {
        SourceEdit(Span(written.length, written.length), "\n$it", "End it with $it")
    }
        ?.takeIf { makesVolume(it.applied(source)) }
    throw FeatureFailure(
        Problem(
            "the script makes no volume, so there is nothing to ${verbOf(operation)} with",
            source = Span(written.length - line.trimStart().length, written.length),
            remedy = "end it with the volume, as cylinder(5.mm, 10.mm), or declare one: val pin by volume(...)",
        ).copy(edit = edit),
    )
}

/** Whether [source] run makes a volume: a fix is offered only where it is known to fix. */
private fun Frontend.makesVolume(source: String, parameters: Map<String, Quantity>, faces: Map<String, FaceValue>): Boolean =
    (run(source, parameters, faces) as? Checked.Accepted)?.value?.declarations?.bodies?.isNotEmpty() == true

/** A line declaring a value, `val pin = …`, and its name. */
private val LAST_VAL = Regex("""^\s*val\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::[^=]*)?=""")

/** Why a feature made nothing, as its [problem]: thrown out of its computation, which says it of the feature. */

internal class FeatureFailure(val problem: Problem, cause: Throwable? = null) : RuntimeException(problem.message, cause)

/** Points round [profile] drawn in [frame]: its loops' points, and the corners of the square round each arc's circle. */
private fun footprintOf(profile: Profile, frame: Frame): List<Vec3> {
    fun round(centre: Vec2, radius: Double) =
        listOf(Vec2(-radius, -radius), Vec2(radius, -radius), Vec2(radius, radius), Vec2(-radius, radius)).map { centre + it }
    val flat = (listOf(profile.outer) + profile.holes).flatMap { loop ->
        when (loop) {
            is ProfileLoop.Round -> round(loop.centre, loop.radius)
            is ProfileLoop.Path -> listOf(loop.start) + loop.segments.flatMap { segment ->
                when (segment) {
                    is Segment.LineTo -> listOf(segment.end)
                    is Segment.ArcTo -> listOf(segment.end) + round(segment.centre, segment.end.distanceTo(segment.centre))
                    // A spline lies within its control points' hull.
                    is Segment.CurveTo -> listOf(segment.end) + segment.curve.points.map { Vec2(it.x, it.y) }
                }
            }
        }
    }
    return flat.map { frame.toWorld(Vec3(it.x, it.y, 0.0)) }
}

/** Whether [profiles] all lie on one side of [axis]: turned about it, regions either side of it come to share volume. */
internal fun onOneSide(profiles: List<Profile>, axis: Axis2): Boolean {
    val sides = profiles.flatMap { it.loops }.flatMap { loop ->
        when (loop) {
            is ProfileLoop.Path -> listOf(loop.start) + loop.segments.map { it.end }
            is ProfileLoop.Round -> listOf(loop.centre)
        }
    }.map { (it - axis.point) cross axis.direction }
    return sides.all { it >= 0.0 } || sides.all { it <= 0.0 }
}

/**
 * [solids] as one body: gathered, in order, into groups whose boxes meet, one to the next, within [tolerance], each group
 * put together with no Boolean where they are [apart], sharing no volume as regions of one sketch swept alike, and share
 * whole walls ([Booleans.abutted]), and else by [union]; groups apart are one body together, as a union of them would be, with no Boolean: a sketch
 * of many shapes side by side costs a union of each one's neighbours at most, never one of every shape with all those
 * before it (performance).
 */
internal fun unitedApart(solids: List<Body>, tolerance: Tolerance, apart: Boolean, union: (Body, Body) -> Body): Body {
    val group = IntArray(solids.size) { it }
    fun root(of: Int): Int {
        var at = of
        while (group[at] != at) at = group[at].also { group[at] = group[group[at]] }
        return at
    }
    meetingBoxes(solids.map { it.bounds }, tolerance.linear) { a, b ->
        val (ra, rb) = root(a) to root(b)
        if (ra != rb) group[maxOf(ra, rb)] = minOf(ra, rb)
    }
    val groups = solids.indices.groupBy(::root).values.map { members -> members.map(solids::get) }
        .map { met -> met.takeIf { apart }?.let { Booleans.abutted(it, tolerance) } ?: met.reduce(union) }
    // Gathered once: adding each group's faces to all before it copied them as many times as there are groups.
    return groups.singleOrNull() ?: Body(groups.flatMap { it.faces })
}

/**
 * Each pair of [boxes] that meet within [margin], to [met], by index: swept along x, each box tried against those that
 * begin before it ends, never every box against every other.
 */
private fun meetingBoxes(boxes: List<Aabb>, margin: Double, met: (Int, Int) -> Unit) {
    val byStart = boxes.indices.sortedBy { boxes[it].minX }
    for ((place, a) in byStart.withIndex()) {
        val end = boxes[a].maxX + margin
        var next = place + 1
        while (next < byStart.size && boxes[byStart[next]].minX <= end) {
            val b = byStart[next++]
            unitedPairsTried++
            if (boxes[a].overlaps(boxes[b], margin)) met(a, b)
        }
    }
}

/** How many pairs of volumes composites have added together, over the process's life: counted, never timed. */
internal var compositeUnions = 0L

/** How many pairs of boxes [unitedApart] has tried, over the process's life: counted, never timed. */
internal var unitedPairsTried = 0L

/**
 * The solid each region of each extrusion swept last, kept while the region, its name and the sweep are as they were:
 * a drag step that moves one shape of a sketch of hundreds extrudes that one alone.
 */
private class Sweeps(private val tolerance: Tolerance) {
    private data class Key(val profile: Profile, val start: Frame, val distance: Double, val named: String)

    private val last = LinkedHashMap<String, Map<Key, Body>>()
    private val now = LinkedHashMap<String, LinkedHashMap<Key, Body>>()

    /** How many regions were swept anew rather than kept. */
    var made = 0L
        private set

    /**
     * [profile] drawn in [frame] swept [distance] along its normal, its faces [named], for extrusion [name]: kept from its
     * last sweep where it can be.
     */
    fun extruded(name: String, profile: Profile, frame: Frame, distance: Double, named: String): Outcome<Body> {
        // A negative distance sweeps the profile, where it is drawn, the other way along the normal.
        val start = if (distance >= 0.0) frame else frame.copy(origin = frame.origin + frame.z * distance)
        val key = Key(profile, start, abs(distance), named)
        val result = last[name]?.get(key)?.let { Outcome.Done(it) }
            ?: Solids.extrude(profile, start, abs(distance), named, tolerance).also { made++ }
        if (result is Outcome.Done) now.getOrPut(name) { LinkedHashMap() }[key] = result.value
        return result
    }

    /** Ends extrusion [name]'s sweep: what it made is what its next keeps. */
    fun done(name: String) {
        last[name] = now.remove(name).orEmpty()
    }
}

/** What was written since this began from another ledger, map by map ([Writes]). */
private fun Ledger.writes(): Writes = Writes(
    maps.map { (it as? CarriedMap<*, *>)?.changedKeys().orEmpty() },
    (problems as? CarriedList)?.addedCount ?: 0,
)

/** The volumes written since this began from another ledger. */
private fun Ledger.bodiesWritten(): Set<BodyId> = (bodies as? CarriedMap<BodyId, Volume>)?.changedKeys().orEmpty()

/**
 * Writes into [target] what was written here since this began from another ledger: each volume's box taken out of
 * what [target] reaches and the new one's put in, each map's changes made in its.
 */
private fun Ledger.replayOnto(target: Ledger) {
    bodiesWritten().forEach { id ->
        target.bodies[id]?.let(target.reach::remove)
        bodies[id]?.let(target.reach::add)
    }
    maps.zip(target.maps).forEach { (mine, theirs) ->
        @Suppress("UNCHECKED_CAST")
        (mine as? CarriedMap<Any?, Any>)?.replayOnto(theirs as MutableMap<Any?, Any>)
    }
    (used as? CarriedSet)?.addedInto(target.used)
}

/**
 * The path the lines [curves] picks make among [bodies] for a profile on [frame], within [linear], where any of them
 * leaves the sketch's plane: end to end from an end on the profile's plane, through each point where it is solved, free
 * points at their heights. Null where every point of them is flat, for the sketch's own path to make.
 */
private fun PartEvaluator.Run.freePath(
    curves: PathReference.Curves,
    frame: Frame?,
    bodies: Map<BodyId, Body>,
    linear: Double,
    local: Transform = Transform.IDENTITY,
): SweepPath? {
    val drawn = (part.featureOrNull(curves.sketch)?.definition as? SketchFeature)?.sketch
    val leaving = drawn?.let { sketch ->
        curves.curves.mapNotNull { sketch.curvesById[it] }.any { curve -> curve.points.any { sketch.pointsById[it]?.free == true } }
    } == true
    val geometry = if (leaving) uses.solveOf(curves.sketch, bodies)?.geometry else null
    val plane = geometry?.let { frameOf(curves.sketch, bodies) }
    if (drawn == null || geometry == null || plane == null) return null
    return freePathOf(drawn, curves, frame, linear) { point -> geometry.at(point)?.let(plane::toWorld)?.let(local::point) }
        ?: throw FeatureFailure(
            if (frame == null) {
                Problem("the lines it runs along do not meet end to end in one path", remedy = "pick lines that meet end to end")
            } else {
                Problem(
                    "the lines it runs along do not meet end to end in one path from the profile's plane",
                    remedy = "run it along straight lines that meet end to end, one end on the plane its profile is drawn on",
                )
            },
        )
}

/** How many a pattern holds with its source: a whole number from 2 to [Repeats.MAX_COPIES]. */
private fun copiesOf(expression: String, parameters: Map<String, Quantity>): Int {
    val count = measured(expression, "count", Dimension.NONE, parameters)
    if (!Repeats.isCount(count)) {
        throw FeatureFailure(
            Problem(
                "the count '$expression' is not a whole number from 2 to ${Repeats.MAX_COPIES}",
                remedy = "count the source and its copies, 2 or more",
            ),
        )
    }
    return count.toInt()
}

/** The path of the curves [step] of [code] names, of its sketch's drawn curves where it names none, from [at], the script's zero. */
private fun PartEvaluator.Run.scriptPath(
    code: CodeFeature,
    step: Solid.Pattern.Step.Path,
    bodies: Map<BodyId, Body>,
    linear: Double,
    at: Transform,
): SweepPath {
    val sketch = code.sketches[step.input]
        ?: throw FeatureFailure(Problem("no sketch is picked for '${step.input}': pick one in the inspector"))
    val curves = step.curves.map(::SketchCurveId).ifEmpty {
        val drawn = (part.featureOrNull(sketch)?.definition as? SketchFeature)?.sketch
        drawn?.curves.orEmpty().filterNot { it.construction }.map { it.id }
    }
    return patternPath(PathReference.Curves(sketch, curves), bodies, linear, at.inverse())
}

private fun PartEvaluator.Run.patternPath(
    curves: PathReference.Curves,
    bodies: Map<BodyId, Body>,
    linear: Double,
    local: Transform = Transform.IDENTITY,
): SweepPath = freePath(curves, null, bodies, linear, local)
    ?: pathOf(curves, bodies, linear).let { (path, frame) -> path.swept(frame.transformed(local)) }

private const val UP_TO_GONE = "bring the face back, or run up to another"
private const val UP_TO_FLAT = "run up to a flat face"
private const val CURVED_UP_TO = "running up to a curved face is not built yet"

private fun Map<Edge, Feature>.earlierOutside(pairs: List<Pair<Edge, Edge>>, current: Feature): Set<Edge> =
    pairs.mapNotNullTo(LinkedHashSet()) { (outside, inside) ->
        val a = getValue(outside)
        val b = getValue(inside)
        outside.takeIf { a !== b && (a === current || (b !== current && compareValuesBy(a, b, { it.priority }, { it.id }) < 0)) }
    }

/** The fillets of [radii] on [body], made together round corners of this kind; an even corner has one radius and holds no earlier round. */
private fun BlendCorner.filletsTogether(body: Body, radii: Map<Edge, Double>, held: Set<Edge>, name: String, tolerance: Tolerance): Body? =
    when (this) {
        BlendCorner.TOOL_ACCURATE -> Blends.filletEach(body, radii, name, tolerance, held).orNull()
        BlendCorner.EVEN -> radii.values.distinct().singleOrNull()?.takeIf { held.isEmpty() }?.let { radius ->
            Blends.filletMade(body, radii.keys.toList(), radius, name, tolerance, corner = this).orNull()
        }
    }

private fun Body.namedAfterFillets(stock: Body, owner: Map<Edge, Feature>, named: String, first: String): Body {
    val keys = owner.entries.associate { (edge, row) ->
        stock.facesOn(edge).map { it.name.value }.sorted().joinToString("|", "$named[", "]") to row.id.value
    }
    return renamed { name ->
        val value = name.value
        when {
            !value.startsWith("$named[") -> name
            else -> (keys.entries.firstOrNull { value.startsWith(it.key) }?.value ?: first)
                .let { FaceName(it + value.removePrefix(named)) }
        }
    }
}

private fun PartEvaluator.Run.driven(feature: Feature): Boolean =
    feature.link != null || feature.id in links || feature.id in solving.links || feature.id in solving.anew
