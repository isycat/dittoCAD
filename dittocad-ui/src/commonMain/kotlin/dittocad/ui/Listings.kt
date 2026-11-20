package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.Part
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.buildsOn
import dittocad.model.evaluation.solvedFirst
import dittocad.viewport.Work

/**
 * Each level's rows in the order the elements panel lists them, worked out once for the part and its evaluation as they
 * are: the list, the arrow keys, Move up and Move down and carrying a row all ask for them, the commands each time the
 * selection changes, and on a part of a thousand volumes each ask went through every step of its order.
 */
internal class Listings {
    /** The levels listed. */
    val work = Work()

    /** Whether rows that build on nothing listed stand at the top of their level, as the user may choose; off at first. */
    var freeFirst: Boolean = false
        set(value) {
            if (field != value) byLevel.clear()
            field = value
        }

    private var part: Part? = null
    private var evaluation: Evaluation? = null
    private val byLevel = HashMap<Any?, List<Selection>>()

    /** Level [scope]'s rows, every one listed there. */
    fun of(part: Part, evaluation: Evaluation, scope: ElementId?, list: () -> List<Selection>): List<Selection> =
        kept(part, evaluation, scope, list)

    /** The rows that stand at [level] alone, a sketch's own inside it apart, as a row moved up or down passes them. */
    fun of(part: Part, evaluation: Evaluation, level: Into, list: () -> List<Selection>): List<Selection> =
        kept(part, evaluation, level, list)

    private fun listsAsBefore(part: Part, evaluation: Evaluation): Boolean {
        val was = this.part ?: return false
        val then = this.evaluation ?: return false
        return listsAlike(was, part) && sameOrders(then, evaluation)
    }

    private fun kept(part: Part, evaluation: Evaluation, key: Any?, list: () -> List<Selection>): List<Selection> {
        if (part !== this.part || evaluation !== this.evaluation) {
            // An edit of what nothing listed reads, as each step of a size's drag, lists every level as it was: the
            // part edited's rows were listed anew at each step (the RC buggy's chamfer, 2026-11-20). A level whose
            // order the evaluation did not hold was found from its faces, and is listed again.
            if (listsAsBefore(part, evaluation)) {
                byLevel.keys.retainAll { scope -> (if (scope is Into) scope.element else scope as ElementId?) in evaluation.orders }
            } else {
                byLevel.clear()
            }
            this.part = part
            this.evaluation = evaluation
        }
        return byLevel[key] ?: list().also {
            work.add()
            byLevel[key] = it
        }
    }
}

/**
 * Whether [was] and [now] list their rows alike: the same elements, and each feature at the same level, priority and
 * place among what it builds on, a sketch in the same sketch. A feature the edit left as it was is asked nothing.
 */
private fun listsAlike(was: Part, now: Part): Boolean = was.elements == now.elements && was.features.size == now.features.size &&
    was.features.indices.all { at ->
        val one = was.features[at]
        val two = now.features[at]
        one === two || (
            one.id == two.id && one.element == two.element && one.priority == two.priority &&
                one.solvedFirst == two.solvedFirst && sketchParentOf(one) == sketchParentOf(two) &&
                (one.definition is SketchFeature) == (two.definition is SketchFeature) && one.buildsOn() == two.buildsOn()
            )
    }

private fun sketchParentOf(feature: Feature) = (feature.definition as? SketchFeature)?.sketch?.parent

/** Whether [was] and [now] apply the same steps, and order each level alike. */
private fun sameOrders(was: Evaluation, now: Evaluation): Boolean = was.order == now.order && was.orders.size == now.orders.size &&
    was.orders.all { (scope, order) ->
        now.orders[scope]?.let { it === order || (it.steps == order.steps && it.cyclic == order.cyclic && it.needs == order.needs) } == true
    }
