package dittocad.ui

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.UsedEdge
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.outlineOf
import dittocad.model.evaluation.usedEdgeOf
import dittocad.model.evaluation.using

/** The edges round the face a sketch lies on that it does not use yet, and the plane it lies in, [frame]. */
class OutlineToUse(val edges: List<Pair<UsedEdge, Edge>>, val frame: Frame)

/**
 * The edges round the face [sketch] lies on that it does not use yet, as the part has them now: none where it lies on no
 * face, is not solved yet, or uses every edge round it.
 */
fun Session.outlineToUse(sketch: FeatureId): OutlineToUse? {
    val definition = sketchOf(this, sketch) ?: return null
    val link = definition.faceLink ?: return null
    val solved = evaluation.sketches[sketch] ?: return null
    val taken = definition.constraints.filterIsInstance<SketchConstraint.UsesEdge>().map { it.edge }.toSet()
    return outlineOf(link, evaluation.bodies.laidOutView()).filter {
        it.first !in taken
    }.takeIf { it.isNotEmpty() }?.let { OutlineToUse(it, solved.frame) }
}

/**
 * Adds a curve along each edge round the face [sketch] lies on that it does not use yet, held there as the model changes
 * (report 352); returns how many edges it could not use, being seen end on.
 */
fun Session.useOutline(sketch: FeatureId): Int {
    val use = outlineToUse(sketch) ?: return 0
    var unusable = 0
    editSketch(sketch) { definition -> definition.using(use.edges, use.frame).also { unusable = it.unusable }.sketch }
    return unusable
}

/**
 * Adds a curve along [edge] of [body] to [sketch], the curve it is seen square to the sketch's plane, held on it as the
 * model changes; or, where it cannot, says why and what to do instead, at [at], where the edge was clicked.
 */
fun Session.useEdge(sketch: FeatureId, body: BodyId, edge: Edge, at: Vec3) {
    val definition = sketchOf(this, sketch) ?: return
    val frame = evaluation.sketches[sketch]?.frame
        ?: return refuse(
            Problem(EDGE_NOT_USED + "the sketch has not solved yet", at = listOf(at), remedy = Language.spoken.fixWhatTheSketchSaysFirst()),
        )
    val used = usedEdgeOf(body, edge, evaluation.bodies.laidOutView()) ?: return refuse(
        Problem(
            EDGE_NOT_USED + "it is not between two faces of a solid",
            at = listOf(at),
            remedy = Language.spoken.clickAnEdgeWhereTwoFaces(),
        ),
    )
    val taken = definition.constraints.filterIsInstance<SketchConstraint.UsesEdge>().any { it.edge == used }
    if (taken) {
        return refuse(
            Problem(
                EDGE_NOT_USED + "the sketch uses it already",
                at = listOf(at),
                remedy = Language.spoken.clickAnotherEdgeOrUnlinkIts(),
            ),
        )
    }
    val using = definition.using(listOf(used to edge), frame)
    if (using.unusable > 0) {
        return refuse(
            Problem(
                EDGE_NOT_USED + "it is seen end on from the sketch's plane, so it would be only a point",
                at = listOf(at),
                remedy = Language.spoken.clickAnEdgeThatRunsAlong(),
            ),
        )
    }
    // Used, what an earlier click said is said no more.
    view.refused = null
    editSketch(sketch) { using.sketch }
}

/** Says, by [at], where the Use edge tool was clicked, that there is no edge there, and what to click instead. */
fun Session.noEdgeToUse(at: Vec3?) =
    refuse(Problem(Language.spoken.thereIsNoEdgeOfThe(), at = listOfNotNull(at), remedy = Language.spoken.clickOnAnEdgeOfThe()))

/**
 * What a sketch started on a face asks while it has drawn nothing yet (docs/ux-standards.md §9): whether to use the
 * face's outline; [told] hears of edges it could not use.
 */
internal fun Session.outlineQuestion(told: (Notice) -> Unit): Question? {
    val sketch = view.outlineOffer?.takeIf { it == view.sketch.feature } ?: return null
    if (sketchOf(this, sketch)?.curves?.isNotEmpty() != false || outlineToUse(sketch) == null) return null
    return Question(
        USE_OUTLINE_QUESTION,
        OUTLINE_QUESTION,
        listOf(
            Answer(USE_OUTLINE, default = true) {
                view.outlineOffer = null
                val unusable = useOutline(sketch)
                if (unusable > 0) {
                    val edges = if (unusable == 1) Language.spoken.t1EdgeOfTheFaceIs2() else Language.spoken.edgesOfTheFaceAre(unusable)
                    told(Notice(Language.spoken.seenEndOnSoTheSketch(edges), failed = false))
                }
            },
            Answer(NO, escape = true) { view.outlineOffer = null },
        ),
    )
}

private const val EDGE_NOT_USED = "That edge was not used: "

/** Marks the question a sketch started on a face asks. */
const val OUTLINE_QUESTION = "outline-question"
private val USE_OUTLINE_QUESTION: String get() = Language.spoken.useTheFaceSOutline()
private val USE_OUTLINE: String get() = Language.spoken.useOutline()
private const val NO = "&No"
