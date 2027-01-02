package dittocad.model.evaluation

import dittocad.code.ControlId
import dittocad.code.ExactQuantity
import dittocad.code.ParameterRole
import dittocad.code.Script
import dittocad.code.Span
import dittocad.code.parseMaths
import dittocad.code.readNames
import dittocad.code.units.Quantity
import dittocad.exchange.picture.Picture
import dittocad.exchange.step.Colour
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import dittocad.model.document.BodyId
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImageFeature
import dittocad.model.document.Material
import dittocad.model.document.Parameter
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.numbers.Message

/** Why a body is or is not a target of an operation. */
enum class TargetReason(val included: Boolean) {
    /** The operation's volume overlaps the body. */
    OVERLAPS(true),

    /** A cutting plane crosses the body, leaving some of it on each side. */
    CROSSES(true),

    /** The body is listed as a target. */
    LISTED(true),

    /** The body is kept as a target by an explicit include, whatever the geometry. */
    FORCED_IN(true),

    /** An explicit exclude keeps the body out, whatever the geometry. */
    EXCLUDED(false),

    /** The operation lists its targets and this body is not among them. */
    NOT_LISTED(false),

    /** The body's bounds do not meet the operation's volume. */
    APART(false),

    /** An add's volume shares a face with the body without overlapping it, as a boss standing on a plate. */
    SHARES_FACE(true),

    /** The body meets the operation's volume without sharing any of it, or for an add, any face either. */
    TOUCHES_ONLY(false),
    ;

    /**
     * Whether a decision for this reason is kept in a [TargetResolution]: not a body the operation lay clear of or does
     * not list, of which a part has as many as it has volumes, each told again as volumes come and go.
     */
    val recorded: Boolean get() = this != APART && this != NOT_LISTED
}

/** One body considered as a target, with the decision and the evidence for it. */
data class TargetDecision(val body: BodyId, val reason: TargetReason, val overlapVolume: Double? = null) {
    val included: Boolean get() = reason.included
}

/**
 * The bodies an operation met, listed or was kept from when it applied, in body order: every body it considered but
 * those it lay clear of or does not list ([TargetReason.recorded]).
 */
data class TargetResolution(val decisions: List<TargetDecision>) {
    val targets: List<BodyId> get() = decisions.filter { it.included }.map { it.body }
}

/** Where a parameter is defined: in the part being evaluated, or in its document, where every part can read it. */
enum class ParameterScope { PART, DOCUMENT }

/**
 * A problem found while evaluating: what failed, [said], which feature or parameter, where in model space and on which
 * faces, where in a program's source, and what change would fix it, [fix], where that is known. What is said keeps its
 * sizes as sizes, for the window to write in the user's units. A problem with a parameter says in [parameterScope]
 * whether the part's own parameter of that name or the document's is meant. [instead] names the faces the edit can be
 * made on instead, where that was found: for a face that cannot be deleted alone, it and what it is part of. [fault] is
 * what a fault of dittoCAD's own said where one stopped it, for a bug report, never shown as the reason. [edit] is a
 * change to the program's source that fixes it, where one is known to. [short] is how far short of fitting a size
 * fell, where that was measured ([dittocad.kernel.diagnostics.Failure.short]).
 */
data class Problem(
    val said: Message,
    val feature: FeatureId? = null,
    val parameter: String? = null,
    val at: List<Vec3> = emptyList(),
    val faces: List<FaceName> = emptyList(),
    val source: Span? = null,
    val fix: Message? = null,
    val parameterScope: ParameterScope? = null,
    val instead: List<FaceName> = emptyList(),
    val fault: String? = null,
    val edit: SourceEdit? = null,
    val short: Double? = null,
) {
    constructor(
        message: String,
        feature: FeatureId? = null,
        parameter: String? = null,
        at: List<Vec3> = emptyList(),
        faces: List<FaceName> = emptyList(),
        source: Span? = null,
        remedy: String? = null,
        parameterScope: ParameterScope? = null,
    ) : this(Message.of(message), feature, parameter, at, faces, source, remedy?.let(Message::of), parameterScope)

    /** What failed, its sizes in millimetres. */
    val message: String get() = said.toString()

    /** What would fix it, its sizes in millimetres. */
    val remedy: String? get() = fix?.toString()

    companion object {
        /** A fault of dittoCAD's own stopped the work, as [thrown] says: no cause in what the user made is known. */
        fun ofFault(thrown: Throwable, what: String = "it could not be computed"): Problem = Problem(
            "$what: dittoCAD stopped on a fault of its own, not on anything known to be wrong in what you made",
            remedy = "report it with Report bug / feedback, so it can be fixed; until then, change it or suppress it",
        ).copy(fault = thrown.message ?: thrown::class.simpleName)
    }
}

/** A change to a program's source that fixes a problem found in it: [span] replaced by [text], offered as [says]. */
data class SourceEdit(val span: Span, val text: String, val says: String) {
    /** [source] with the change made. */
    fun applied(source: String): String = source.replaceRange(span.start, span.end, text)
}

/** What evaluating one feature did. */
sealed interface FeatureOutcome {
    /** [swept] is the outline an extrusion linked to a face swept, as unlinking it would keep it. */
    data class Done(
        val created: List<BodyId> = emptyList(),
        val modified: List<BodyId> = emptyList(),
        val removed: List<BodyId> = emptyList(),
        val targets: TargetResolution? = null,
        val swept: ProfileDefinition.Frozen? = null,
        /** The outline of each profile a loft ran through, in its order, as unlinking one keeps it. */
        val profiles: List<ProfileDefinition.Frozen> = emptyList(),
        /** The axis a revolve turns about, a point on it and its direction, where its turn handle reads it. */
        val turn: Pair<Vec3, Vec3>? = null,
        /** The length of the whole path a sweep is carried along, where its portion handle reads it (regression case 275). */
        val path: Double? = null,
        /** Where each copy a pattern makes stands from its source, the first copy's first, as unlinking one keeps it. */
        val moves: List<Transform>? = null,
        /** Where a face move took its face, as what it made says: out, in, or out on one side and in on the other. */
        val way: FaceWay? = null,
        /**
         * The faces of a file's solid a blend row holds as the file made them, at the file's size ([Evaluation.heldBlends]),
         * each with a face beside it on either side, the two it blends.
         */
        val held: Map<FaceName, Pair<FaceName, FaceName>> = emptyMap(),
        /** What tells the run of each fillet among those faces ([Evaluation.filletRunOf]). */
        val runs: FilletRuns? = null,
    ) : FeatureOutcome

    data class Failed(val problem: Problem) : FeatureOutcome

    data object Suppressed : FeatureOutcome
}

/** A change in an operation's targets between two evaluations, to show the user what an upstream edit did. */
data class TargetChange(val feature: FeatureId, val gained: List<BodyId>, val lost: List<BodyId>)

/**
 * Parameter values: [inScope], those the part's expressions read, its own and its document's, its own where both have
 * a name; [ofDocument], the document's own as the document's expressions read them; and those programs declare, by the
 * feature whose program declares them. [exact] holds, for each parameter in scope that has one, its value exactly, as
 * its definition gives it: what the window writes it from, and what resolving it keeps.
 */
data class ParameterValues(
    val inScope: Map<String, Quantity>,
    val ofDocument: Map<String, Quantity>,
    val declaredByCode: Map<FeatureId, Map<String, Quantity>>,
    val exact: Map<String, ExactQuantity> = emptyMap(),
)

/** What is said of a size whose expression has no finite value. */
internal fun notFinite(what: String, expression: String) = "$what '$expression' has no finite value"

internal const val NOT_FINITE_REMEDY = "keep square roots to sizes that are not negative, and values to ones a number can hold"

/** Construction geometry as evaluated: unbounded, placed where its expressions put it. */
sealed interface DatumGeometry {
    /**
     * A plane without bounds: its frame's origin lies on it, and the frame's z is its normal. Where an image lies in it,
     * [image] is what is seen of it there, about the frame's origin.
     */
    data class Plane(val frame: Frame, val image: LaidImage? = null) : DatumGeometry

    /** A line without bounds through [origin] along the unit [direction]; a [ray] starts at [origin] and runs along [direction] only. */
    data class Line(val origin: Vec3, val direction: Vec3, val ray: Boolean = false) : DatumGeometry

    /** A point, [at]. */
    data class Point(val at: Vec3) : DatumGeometry
}

/** An image as it lies in its plane: its [picture], [width] along the plane's x and [height] along its y, its middle at the origin. */
data class LaidImage(val picture: Picture, val width: Double, val height: Double)

/** This image as large as its width or its height makes it with [parameters]; a problem where that is no size. */
internal fun ImageFeature.laid(parameters: Map<String, Quantity>): LaidImage {
    val measured = measuredLength(size, if (width.isBlank()) "height" else "width", parameters)
    if (measured <= 0.0) throw FeatureFailure(Problem("the image has no size", remedy = "give it a width or a height above nothing"))
    val pixel = measured / if (width.isBlank()) picture.high else picture.wide
    return LaidImage(picture, picture.wide * pixel, picture.high * pixel)
}

/**
 * The colours a body was given: its own, and its faces' where they differ, by the face's name. A body or face without
 * one is drawn in the colour the view gives it.
 */
data class BodyColours(val body: Colour?, val faces: Map<FaceName, Colour> = emptyMap()) {
    fun isNotEmpty(): Boolean = body != null || faces.isNotEmpty()
}

/**
 * What a body is made to look like: its own material, and its faces' where they differ, by the face's name. A body or
 * face without one is drawn as the view draws it. A colour a file gave is the material of that base.
 */
data class BodyMaterials(val body: Material?, val faces: Map<FaceName, Material> = emptyMap()) {
    fun isNotEmpty(): Boolean = body != null || faces.isNotEmpty()
}

/** The evaluated model. */
class Evaluation(
    /** Features in the order they applied: each element's before its parent's, each scope's from dependencies, effects and priority. */
    val order: List<FeatureId>,
    /** Each volume of the part: a solid where it stands and the motion that carries it into the part ([Volume]). */
    val bodies: Map<BodyId, Volume>,
    val parameters: ParameterValues,
    val outcomes: Map<FeatureId, FeatureOutcome>,
    /** The volume each cutting, adding or intersecting feature acts with, kept as part of the feature. */
    val tools: Map<FeatureId, Body>,
    val problems: List<Problem>,
    /** Each element's own result: the bodies it ends with, before the features around it act on them. */
    val elementBodies: Map<ElementId, Map<BodyId, Volume>> = emptyMap(),
    /** Each sketch as solved, by the feature it is, conflicts included so they can be shown. */
    val sketches: Map<FeatureId, SolvedSketch> = emptyMap(),
    /** What each code feature's script declared when it ran, with its controls. */
    val scripts: Map<FeatureId, Script> = emptyMap(),
    /**
     * Each feature's own result: the bodies it made or changed, as it left them, before the features after it acted on
     * them. With [tools], what an operation's edit context shows of it.
     */
    val featureBodies: Map<FeatureId, Map<BodyId, Volume>> = emptyMap(),
    /** Each construction plane and line, without bounds, as its expressions place it. */
    val datums: Map<FeatureId, DatumGeometry> = emptyMap(),
    /** For each code feature, where its parameters of a role act on the model, a drag handle's place each. */
    val scriptHandles: Map<FeatureId, List<ScriptHandle>> = emptyMap(),
    /**
     * How each body derived from another came to be, by the body it is: a piece a cutting plane left, which the edits of
     * what it came from reach, and which edits of its own act on alone.
     */
    val derived: Map<BodyId, Derivation> = emptyMap(),
    /** Where each scope stands in the part: the part's own under null, each element where its location and rotation put it. */
    val frames: Map<ElementId?, Transform> = emptyMap(),
    /** The parameter names each feature's expressions or script read. */
    val reads: Map<FeatureId, Set<String>> = emptyMap(),
    /**
     * What bodies are shown as, by the body: the materials the user chose for them, over [givenColours]; a body without
     * any has none here.
     */
    val materials: Map<BodyId, BodyMaterials> = emptyMap(),
    /** The colours bodies were given before any material the user chose, as a file gives its solids theirs. */
    val givenColours: Map<BodyId, BodyColours> = emptyMap(),
    /**
     * What each feature comes after besides what it names: the makers of the faces and planes its sketches lie on and
     * use, and what it reads through links. With the part, what decides its order ([orderOf]).
     */
    val faceMakers: Map<FeatureId, List<FeatureId>> = emptyMap(),
    /**
     * By scope, the steps a priority put past a step they act with, against what dependencies and kinds alone would do
     * ([PlacedPast]): their rows say so.
     */
    val placed: Map<ElementId?, Map<OrderStep, PlacedPast>> = emptyMap(),
    /**
     * The order each scope went in, by scope ([orderOf] for the part evaluated): the very same one from evaluation to
     * evaluation while nothing that decides it changed, as while a size is dragged, so what is read from it is read once.
     */
    val orders: Map<ElementId?, ScopeOrder> = emptyMap(),
    /**
     * Whether every step applied in its place in the order. A passing evaluation, as of a drag under way, may apply a
     * cut the drag changes after later cuts that lie clear of it: the volumes are the same, their faces listed in
     * another order, until an evaluation that is not passing puts every step in its place.
     */
    val inOrder: Boolean = true,
    /**
     * By composite element, the volumes its Combine children made of several: each exists only once the element is
     * made, so what acts on one comes after the element, as on one normal solid. Each is kept under the first of their
     * ids, with the ids of those it took in.
     */
    val joins: Map<ElementId, Map<BodyId, Set<BodyId>>> = emptyMap(),
    /** The links made by snapping the evaluation solved as it went, and what it changed to hold them. */
    val links: LinksSolved = LinksSolved.NONE,
    /**
     * By composite element that acts with its volume as a cut, an add or an intersection, what it did: the volumes it
     * changed and its targets, told as a feature's are ([Element.operation]).
     */
    val acted: Map<ElementId, FeatureOutcome> = emptyMap(),
    /** This evaluation includes a refit or a result made from one and may only be shown during a drag. */
    val provisional: Boolean = false,
    /** Local sketch marks leave other regions usable and never make an edit fail. */
    val regionProblems: List<Problem> = emptyList(),
) {
    /**
     * Each feature a link made by snapping holds that the evaluation solved, as it was applied: its numbers written as
     * the window writes a drag of the handle the link holds. The window writes them into the document as part of the
     * edit it showed, so the link holds there too without another evaluation.
     */
    val solved: Map<FeatureId, Feature> get() = links.features

    /**
     * The blend row that holds each face of a file's solid it holds as the file made it: that face is the row's, sized
     * by the row, though its name is the solid's. Read once from the outcomes, for the evaluation as it stands.
     */
    val heldBlends: Map<FaceName, FeatureId> by lazy {
        buildMap { outcomes.forEach { (id, outcome) -> (outcome as? FeatureOutcome.Done)?.held?.keys?.forEach { put(it, id) } } }
    }

    /** This evaluation with [more] problems found after it, as faces the view could not draw. */
    fun withProblems(more: List<Problem>): Evaluation = if (more.isEmpty()) {
        this
    } else {
        Evaluation(
            order, bodies, parameters, outcomes, tools, problems + more, elementBodies, sketches, scripts, featureBodies, datums,
            scriptHandles, derived, frames, reads, materials, givenColours, faceMakers, placed, orders, inOrder, joins,
            links, acted, provisional, regionProblems,
        )
    }

    /** This evaluation with each link it held that [written] reads as another, a link to another part, held as written. */
    internal fun heldAsWritten(written: Map<SnapLink, SnapLink>): Evaluation = if (written.isEmpty()) {
        this
    } else {
        Evaluation(
            order, bodies, parameters, outcomes, tools, problems, elementBodies, sketches, scripts, featureBodies, datums,
            scriptHandles, derived, frames, reads, materials, givenColours, faceMakers, placed, orders, inOrder, joins,
            LinksSolved(links.features, links.held.mapTo(LinkedHashSet()) { written[it] ?: it }, links.elements, links.parameters),
            acted, provisional, regionProblems,
        )
    }

    /**
     * This evaluation moved by [transform], as a mirror image of a part shows it: its bodies, each element's, each
     * feature's and each operation's volume (each its solid under [transform] after its own motion, nothing laid out),
     * its sketches, and its construction geometry. A
     * sketch keeps its own coordinates in its plane moved so, which a reflection turns over.
     */
    fun movedBy(transform: Transform): Evaluation {
        fun Map<BodyId, Volume>.moved() = mapValues { it.value.carriedBy(transform) }
        val movedSketches = sketches.mapValues { (_, sketch) ->
            with(sketch) {
                SolvedSketch(frame.transformed(transform), geometry, freedom, redundant, conflicting, regions, unsettled, regionFailures)
            }
        }
        return Evaluation(
            order, bodies.moved(), parameters, outcomes, tools.mapValues { it.value.transformed(transform) }, problems,
            elementBodies.mapValues { it.value.moved() }, movedSketches, scripts, featureBodies.mapValues { it.value.moved() },
            datums.mapValues { it.value.transformedBy(transform) }, scriptHandles, derived, frames, reads, materials, givenColours,
            faceMakers, placed, orders, inOrder, joins, links, acted, provisional,
            regionProblems.map { problem -> problem.copy(at = problem.at.map(transform::point)) },
        )
    }

    /**
     * This evaluation with the sketches [sketched] solved over its own: as a drag in an open
     * sketch shows it, the sketch solved anew and the volumes it is swept into as they were until the drag ends.
     */
    fun withSketchesOf(sketched: Evaluation): Evaluation = Evaluation(
        order, bodies, parameters, outcomes, tools, problems, elementBodies, sketches + sketched.sketches, scripts, featureBodies,
        datums, scriptHandles, derived, frames, reads, materials, givenColours, faceMakers, placed, orders, inOrder = false,
        joins = joins,
        links = links,
        acted = acted,
        provisional = provisional || sketched.provisional,
        regionProblems = regionProblems.filterNot { it.feature in sketched.sketches } + sketched.regionProblems,
    )

    /**
     * Whether parameter [name] is [feature]'s own: a parameter of the part that feature alone reads, no other feature
     * and no other parameter, so a drag of what it sizes may set it without changing anything else (report 281).
     */
    fun owns(feature: FeatureId, name: String, part: Part): Boolean = part.parameters.any { it.name == name } &&
        reads.all { (other, names) -> other == feature || name !in names } &&
        part.parameters.none { it.name != name && it.reads(name) }

    /** Where the scope [element] stands in the part, which what it places by its own numbers is placed from; null for the part. */
    fun frameOf(element: ElementId?): Transform = frames[element] ?: Transform.IDENTITY

    /** The axis revolve [feature] turns about, a point on it and its direction; null for any other, or one that failed. */
    fun turnOf(feature: FeatureId): Pair<Vec3, Vec3>? = (outcomes[feature] as? FeatureOutcome.Done)?.turn

    /** The length of the whole path sweep [feature] is carried along; null for any other, or one that failed. */
    fun pathLengthOf(feature: FeatureId): Double? = (outcomes[feature] as? FeatureOutcome.Done)?.path

    fun targetsOf(feature: FeatureId): TargetResolution? = (outcomes[feature] as? FeatureOutcome.Done)?.targets

    fun targetChangesSince(previous: Evaluation): List<TargetChange> = outcomes.keys.sorted().mapNotNull { feature ->
        val now = targetsOf(feature)?.targets.orEmpty()
        val before = previous.targetsOf(feature)?.targets.orEmpty()
        if (now == before) null else TargetChange(feature, now - before.toSet(), before - now.toSet())
    }
}

/**
 * Where a script's parameter of [role] acts on the model, for a drag handle there (regression case 88): at [point], along
 * [direction], on the bodies whose instructions read it, the way an extrusion's size handle sits on the face it moves.
 * A position sits at the middle of those bodies along its axis; a width on their side towards +X, a height on their
 * top. Dragging it rewrites [control], the literal the parameter is declared with, when it is declared with one.
 */
data class ScriptHandle(val parameter: String, val role: ParameterRole, val control: ControlId?, val point: Vec3, val direction: Vec3)

/** Whether this parameter's expression, min or max reads parameter [name]; nothing made to ask it. */
internal fun Parameter.reads(name: String): Boolean =
    name in namesOf(expression) || min?.let { name in namesOf(it) } == true || max?.let { name in namesOf(it) } == true

/** The parameter names [expression] reads. */
internal fun namesOf(expression: String): Set<String> = parseMaths(expression).valueOrNull()?.readNames().orEmpty()
