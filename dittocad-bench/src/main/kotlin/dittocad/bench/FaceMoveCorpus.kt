package dittocad.bench

import dittocad.model.document.Yaml
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * A face-move corpus (tools/face-move-corpus/<file>.yaml): the drags of one STEP file that dittoCAD refused when it was
 * made, each with what the reference kernels did, grouped by refusal class, face surface, direction and the reference's
 * outcome, with one representative a group. Read by [FaceMoveCorpusRun] and [FaceMoveCorpusReport]; its format is in
 * tools/face-move-corpus/README.md.
 */
internal class FaceMoveCorpus(val file: File) {
    private val tree = Yaml.read(file.readText()).jsonObject

    /** The STEP file's name: where it is kept is the runner's to be told, as owners' files never enter the repository. */
    val step: String = tree.getValue("step").jsonPrimitive.content

    val classes: List<String> = tree.getValue("classes").jsonArray.map { it.jsonPrimitive.content }

    val groups: List<String> = tree.getValue("groups").jsonArray.map { it.jsonPrimitive.content }

    val references: Map<String, String> =
        tree["references"]?.jsonObject.orEmpty().mapValues { (_, value) -> value.jsonPrimitive.content }

    val cases: List<Case> = tree.getValue("cases").jsonArray.mapIndexed { index, element -> Case.of(index, element.jsonObject) }

    /** What a reference kernel did with a drag: made it or not, and where made, the volume and face count before and after. */
    data class Reference(val made: Boolean, val volume: Pair<Double, Double>?, val faces: Pair<Int, Int>?, val changed: List<String>)

    /**
     * One case: [face] of [part] dragged [by] millimetres along its normal where [op] is a drag; for a fillet, the edge
     * between [face] and [other] rounded at radius [by] ([CREATE]), the Fillet element holding [face] set to radius [by]
     * ([RESIZE]), or [face] deleted ([REMOVE]), each as the app does it. [ours] is the class it was refused with when last
     * run, or null where it is made; [group] its group, [representative] whether it stands for the group. Where [face]
     * and [other] meet along more than one edge, [near] is a point on the edge meant, in the part's own coordinates.
     */
    data class Case(
        val index: Int,
        val part: String,
        val face: String,
        val surface: String,
        val by: Double,
        val ours: Int?,
        val group: Int,
        val representative: Boolean,
        val references: Map<String, Reference>,
        val op: String = DRAG,
        val other: String? = null,
        val near: List<Double>? = null,
    ) {
        companion object {
            fun of(index: Int, tree: JsonObject): Case = Case(
                index,
                tree.text("part"),
                tree.text("face"),
                tree.text("surface"),
                tree.getValue("by").jsonPrimitive.doubleOrNull ?: error("case $index: by is not a number"),
                tree.getValue("ours").jsonPrimitive.intOrNull,
                tree.getValue("group").jsonPrimitive.intOrNull ?: error("case $index: group is not a number"),
                tree["rep"]?.jsonPrimitive?.booleanOrNull == true,
                tree.filterKeys { it.length == 1 && it[0].isUpperCase() }.mapValues { (_, value) -> reference(value.jsonObject) },
                tree["op"]?.jsonPrimitive?.content ?: DRAG,
                tree["other"]?.jsonPrimitive?.content,
                tree["near"]?.jsonPrimitive?.content?.split(',')?.map(String::toDouble),
            )

            private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

            private fun reference(tree: JsonObject) = Reference(
                tree.getValue("made").jsonPrimitive.booleanOrNull == true,
                tree["volume"]?.pair { it.doubleOrNull },
                tree["faces"]?.pair { it.intOrNull },
                (tree["changed"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
            )

            private fun <T> kotlinx.serialization.json.JsonElement.pair(read: (JsonPrimitive) -> T?): Pair<T, T>? =
                jsonArray.mapNotNull { read(it.jsonPrimitive) }.takeIf { it.size == 2 }?.let { it[0] to it[1] }
        }
    }

    /**
     * The corpus text with each case of [made] written as made: only a case's `ours` changes, and only from a class to
     * made, so the list of refusals only shrinks.
     */
    fun withMade(made: Set<Int>): String {
        val lines = file.readLines()
        val caseLines = lines.indices.filter { lines[it].startsWith(CASE_LINE) }
        val madeLines = made.map { caseLines[it] }.toSet()
        return lines.mapIndexed { at, line -> if (at in madeLines) line.replaceFirst(OURS, "ours: $MADE") else line }
            .joinToString("\n", postfix = "\n")
    }

    companion object {
        /** How each case starts its line: one case a line, in order. */
        const val CASE_LINE = "  - {part: "

        const val MADE = "made"

        /** A face dragged along its normal. */
        const val DRAG = "drag"

        /** A fillet put on an edge. */
        const val CREATE = "create"

        /** A fillet's radius changed. */
        const val RESIZE = "resize"

        /** A fillet's face deleted. */
        const val REMOVE = "remove"

        private val OURS = Regex("""ours: \d+""")
    }
}
