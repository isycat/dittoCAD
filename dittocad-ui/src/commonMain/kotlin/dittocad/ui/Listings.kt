package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluation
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

    private fun kept(part: Part, evaluation: Evaluation, key: Any?, list: () -> List<Selection>): List<Selection> {
        if (part !== this.part || evaluation !== this.evaluation) {
            byLevel.clear()
            this.part = part
            this.evaluation = evaluation
        }
        return byLevel[key] ?: list().also {
            work.add()
            byLevel[key] = it
        }
    }
}
