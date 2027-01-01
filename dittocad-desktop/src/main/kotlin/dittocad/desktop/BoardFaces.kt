package dittocad.desktop

import dittocad.exchange.step.StepEntity
import dittocad.exchange.step.StepFile
import dittocad.exchange.step.StepValue
import dittocad.exchange.step.StepWriter
import dittotrace.geometry.Point
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.math.roundToInt

internal const val NANOMETRES_PER_MM = 1_000_000.0

/** A change of hole count must never renumber the faces of the slab. Keep any name the board already supplies. */
internal fun namedBoardFaces(step: String, drills: Map<Point, String> = emptyMap()): String {
    val file = StepFile.parse(step)
    val names = SlabNames(file)
    val faces = file.ofType("ADVANCED_FACE").sortedBy { it.source.first }
    val pads = if (drills.isEmpty()) emptyMap() else file.namedDrills(faces, drills)
    val used = mutableSetOf<String>()
    return buildString {
        val tail = faces.fold(0) { start, face ->
            val (label, bounds, surface, sense) = face.attributes()
            val loops = (bounds as StepValue.Items).values
            val given = (label as StepValue.Text).value
            val name = given.ifBlank { pads[face.id]?.let(names::pad) ?: names.face(loops, surface, sense) }
            require(used.add(name)) { "Two board faces have the same name" }
            append(step, start, face.source.first)
            if (given == name) {
                append(file.source(face))
            } else {
                val rim = StepWriter.list(loops.map(::reference))
                val side = (sense as StepValue.Enumeration).value
                append("#${face.id}=ADVANCED_FACE(${StepWriter.text(name)},$rim,${reference(surface)},.$side.);")
            }
            face.source.last + 1
        }
        append(step, tail, step.length)
    }
}

private fun reference(value: StepValue) = "#${(value as StepValue.Reference).id}"

private fun StepFile.namedDrills(faces: List<StepEntity>, drills: Map<Point, String>): Map<Int, String> =
    faces.mapNotNull { face -> drillCentre(face)?.let { it to face.id } }
        .groupBy({ it.first }, { it.second })
        .mapNotNull { (at, ids) -> ids.singleOrNull()?.let { id -> drills[at]?.let { id to it } } }
        .toMap()

/** Only a full inward cylinder has the same seam twice. A slot end must keep its own trim. */
private fun StepFile.drillCentre(face: StepEntity): Point? {
    val (_, bounds, surface, sense) = face.attributes()
    val cylinder = this[surface]
    if (cylinder.type != "CYLINDRICAL_SURFACE" || (sense as StepValue.Enumeration).value != "F") return null
    if (!hasSeam(bounds)) return null
    val axis = this[cylinder.attributes()[1]]
    val origin = this[axis.attributes()[1]]
    val (x, y) = (origin.attributes()[1] as StepValue.Items).values
    return Point(x.nanometres(), -y.nanometres())
}

private fun StepFile.hasSeam(bounds: StepValue): Boolean {
    val rim = this[(bounds as StepValue.Items).values.singleOrNull() ?: return false]
    val loop = this[rim.attributes()[1]]
    val edges = (loop.attributes()[1] as StepValue.Items).values.map { this[it].attributes()[3] }
    return edges.toSet().size != edges.size
}

private fun StepValue.nanometres(): Int {
    val millimetres = if (this is StepValue.Integer) value.toDouble() else (this as StepValue.Number).value
    return (millimetres * NANOMETRES_PER_MM).roundToInt()
}

/** On an unnamed slab only the supporting surface, sense and outer trim define the face. Interior holes are independent. */
private class SlabNames(private val file: StepFile) {
    private val keys = mutableMapOf<Int, String>()
    private val digest = MessageDigest.getInstance("SHA-256")

    fun pad(id: String): String = "board-" + key("pad", listOf(StepValue.Text(id)))

    fun face(loops: List<StepValue>, surface: StepValue, sense: StepValue): String {
        val outside = loops.single { file[it].type == "FACE_OUTER_BOUND" }
        return "board-" + key("face", listOf(surface, sense, outside))
    }

    private fun entity(item: StepEntity): String = keys.getOrPut(item.id) { key(item.type, item.attributes()) }

    private fun key(type: String, values: List<StepValue>): String {
        val text = type + values.joinToString(",", "(", ")", transform = ::value)
        return HexFormat.of().formatHex(digest.digest(text.encodeToByteArray()))
    }

    private fun value(item: StepValue): String = when (item) {
        is StepValue.Reference -> entity(file[item])
        is StepValue.Items -> key("items", item.values)
        is StepValue.Text -> StepWriter.text(item.value)
        is StepValue.Number -> StepWriter.real(item.value)
        is StepValue.Integer -> item.value.toString()
        is StepValue.Enumeration -> ".${item.value}."
        is StepValue.Typed -> key(item.type, listOf(item.value))
        StepValue.Derived -> "*"
        StepValue.Unset -> "$"
    }
}
