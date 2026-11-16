package dittocad.ui

import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Edge
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.UsedEdge
import dittocad.model.evaluation.outlineOf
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
    return outlineOf(link, evaluation.bodies).filter {
        it.first !in taken
    }.takeIf { it.isNotEmpty() }?.let { OutlineToUse(it, solved.frame) }
}

/**
 * Adds a curve along each edge round the face [sketch] lies on that it does not use yet, held there as the model changes
 * (report 352); returns how many edges it could not use, being neither straight nor round.
 */
fun Session.useOutline(sketch: FeatureId): Int {
    val use = outlineToUse(sketch) ?: return 0
    var unusable = 0
    editSketch(sketch) { definition -> definition.using(use.edges, use.frame).also { unusable = it.unusable }.sketch }
    return unusable
}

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
                    val edges = if (unusable == 1) "1 edge of the face is" else "$unusable edges of the face are"
                    told(Notice("$edges neither straight nor round, so the sketch does not use them", failed = false))
                }
            },
            Answer(NO, escape = true) { view.outlineOffer = null },
        ),
    )
}

/** Marks the question a sketch started on a face asks. */
const val OUTLINE_QUESTION = "outline-question"
private const val USE_OUTLINE_QUESTION = "Use the face's outline?"
private const val USE_OUTLINE = "&Use outline"
private const val NO = "&No"
