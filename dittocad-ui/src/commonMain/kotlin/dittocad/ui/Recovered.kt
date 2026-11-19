package dittocad.ui

import dittocad.model.document.AssemblyId
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * What a recovery keeps of a session besides its document (the app made again after its window failed): every step to
 * undo and to redo, what was hidden at each, and where the user was, the part, the element and the feature open, and what
 * was picked, so undo and redo walk the same steps as before and the view picks up where it was. Written as text.
 */
fun Session.recoveryState(): String = buildJsonObject {
    val (past, future) = history
    put(KEPT_PAST, JsonArray(past.map(::stepOf)))
    put(KEPT_FUTURE, JsonArray(future.map(::stepOf)))
    put(KEPT_HIDING, hidingOf(view.hiding))
    put(KEPT_IN_PART, JsonPrimitive(view.inPart))
    put(KEPT_SEEN_AS, JsonPrimitive(seenAs.value))
    view.editing?.let { put(KEPT_EDITING, JsonPrimitive(it.value)) }
    view.operation?.let { put(KEPT_OPERATION, JsonPrimitive(it.value)) }
    put(KEPT_PICKED, selectionOf(view.selection))
}.toString()

/** Gives [this] session back the history, the view and the picks [state] holds, as [recoveryState] wrote them. */
fun Session.restoreRecovery(state: String) {
    val kept = Json.parseToJsonElement(state).jsonObject
    fun steps(key: String) = kept[key]?.jsonArray.orEmpty().map(::stepFrom)
    history = steps(KEPT_PAST) to steps(KEPT_FUTURE)
    kept[KEPT_HIDING]?.let { view.hiding = hidingFrom(it) }
    val inPart = kept[KEPT_IN_PART]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true
    val seen = kept[KEPT_SEEN_AS]?.jsonPrimitive?.contentOrNull?.let(::PartId)?.takeIf { id -> document.parts.any { it.id == id } }
    if (!inPart) view.enterPart(null) else seen?.let(view::enterPart)
    val editing = kept[KEPT_EDITING]?.jsonPrimitive?.contentOrNull?.let(::ElementId)?.takeIf { id -> part.elements.any { it.id == id } }
    val operation = kept[KEPT_OPERATION]?.jsonPrimitive?.contentOrNull?.let(::FeatureId)?.takeIf { id -> part.features.any { it.id == id } }
    if (editing != null || operation != null) view.enter(editing, operation)
    kept[KEPT_PICKED]?.let { selectionFrom(this, it) }?.let(view::select)
}

private fun stepOf(step: Pair<Document, Hiding>): JsonElement = buildJsonObject {
    put(KEPT_DOCUMENT, JsonPrimitive(DocumentFormat.encode(step.first)))
    put(KEPT_HIDING, hidingOf(step.second))
}

private fun stepFrom(step: JsonElement): Pair<Document, Hiding> {
    val kept = step.jsonObject
    val document = DocumentFormat.decode(checkNotNull(kept[KEPT_DOCUMENT]?.jsonPrimitive?.contentOrNull) { "a step with no document" })
    return document to (kept[KEPT_HIDING]?.let(::hidingFrom) ?: Hiding())
}

private fun hidingOf(hiding: Hiding): JsonElement = buildJsonObject {
    put(KEPT_BODIES, JsonArray(hiding.bodies.map { JsonPrimitive(it.value) }))
    put(KEPT_DATUMS, JsonArray(hiding.datums.map { JsonPrimitive(it.value) }))
    put(KEPT_BEFORE, hiding.beforeIsolating?.let(::hidingOf) ?: JsonNull)
}

private fun hidingFrom(element: JsonElement): Hiding {
    val kept = element.jsonObject
    fun names(key: String) = kept[key]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
    val before = kept[KEPT_BEFORE]?.takeIf { it !is JsonNull }?.let(::hidingFrom)
    return Hiding(names(KEPT_BODIES).map(::BodyId).toSet(), names(KEPT_DATUMS).map(::FeatureId).toSet(), before)
}

/**
 * [selection] as text: what is picked by its id; a face by its volume and name, an edge and a corner by their volume and
 * the names of the faces they bound, as a pick is found again after an edit.
 */
private fun selectionOf(selection: Selection): JsonElement = when (selection) {
    is Selection.Feature -> picked(KEPT_FEATURE, selection.id.value)
    is Selection.Element -> picked(KEPT_ELEMENT, selection.id.value)
    is Selection.Part -> picked(KEPT_PART, selection.id.value)
    is Selection.Assembly -> picked(KEPT_ASSEMBLY, selection.id.value)
    is Selection.Body -> picked(KEPT_BODY, selection.id.value)
    is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed -> selection.picks.let { picks ->
        fun named(body: String, names: List<String>) = JsonArray((listOf(body) + names).map(::JsonPrimitive))
        buildJsonObject {
            put(KEPT_KIND, JsonPrimitive(KEPT_PICKS))
            put(KEPT_FACES, JsonArray(picks.faces.map { named(it.body, listOf(it.face.name.value)) }))
            put(KEPT_EDGES, JsonArray(picks.edges.map { named(it.body, it.faces.map { name -> name.value }.sorted()) }))
            put(KEPT_VERTICES, JsonArray(picks.vertices.map { named(it.body, it.faces.map { name -> name.value }.sorted()) }))
            put(KEPT_DATUMS, JsonArray(picks.datums.map { JsonPrimitive(it.value) }))
        }
    }
    is Selection.Rows -> buildJsonObject {
        put(KEPT_KIND, JsonPrimitive(KEPT_ROWS))
        put(KEPT_ROWS, JsonArray(selection.rows.map(::selectionOf)))
    }
    else -> JsonNull
}

private fun picked(kind: String, id: String): JsonElement = buildJsonObject {
    put(KEPT_KIND, JsonPrimitive(kind))
    put(KEPT_ID, JsonPrimitive(id))
}

private fun selectionFrom(session: Session, element: JsonElement): Selection? {
    val kept = element as? JsonObject
    val id = kept?.get(KEPT_ID)?.jsonPrimitive?.contentOrNull
    return when (kept?.get(KEPT_KIND)?.jsonPrimitive?.contentOrNull) {
        KEPT_FEATURE -> id?.let { Selection.Feature(FeatureId(it)) }
        KEPT_ELEMENT -> id?.let { Selection.Element(ElementId(it)) }
        KEPT_PART -> id?.let { Selection.Part(PartId(it)) }
        KEPT_ASSEMBLY -> id?.let { Selection.Assembly(AssemblyId(it)) }
        KEPT_BODY -> id?.let { Selection.Body(BodyId(it)) }
        KEPT_PICKS -> picksFrom(session, kept)
        KEPT_ROWS -> kept[KEPT_ROWS]?.jsonArray.orEmpty().mapNotNull { selectionFrom(session, it) }.let(Selection::Rows)
        else -> null
    }
}

/**
 * The faces, edges, corners and construction [kept] names, as the session shows them now: a face by its volume and
 * name, an edge and a corner by their volume and the faces they bound; one no longer there is left out.
 */
private fun picksFrom(session: Session, kept: JsonObject): Selection {
    fun named(key: String) = kept[key]?.jsonArray.orEmpty().map { names -> names.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }
    val pickables by lazy { Pickables(session.view.shown) }
    val faces = named(KEPT_FACES).mapNotNull { (body, name) ->
        session.scene.faces.firstOrNull { it.body == body && it.face.name.value == name }
    }
    val edges = named(KEPT_EDGES).mapNotNull { names ->
        pickables.edges.firstOrNull {
            it.key.body == names.first() && it.key.faces.map { name -> name.value }.sorted() == names.drop(1)
        }?.key
    }
    val vertices = named(KEPT_VERTICES).mapNotNull { names ->
        pickables.vertices.keys.firstOrNull { it.body == names.first() && it.faces.map { name -> name.value }.sorted() == names.drop(1) }
    }
    val datums = kept[KEPT_DATUMS]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull?.let(::FeatureId) }
    return picked(faces, edges, vertices, datums)
}

private const val KEPT_PAST = "past"
private const val KEPT_FUTURE = "future"
private const val KEPT_DOCUMENT = "document"
private const val KEPT_HIDING = "hiding"
private const val KEPT_BODIES = "bodies"
private const val KEPT_DATUMS = "datums"
private const val KEPT_BEFORE = "before"
private const val KEPT_IN_PART = "inPart"
private const val KEPT_SEEN_AS = "seenAs"
private const val KEPT_EDITING = "editing"
private const val KEPT_OPERATION = "operation"
private const val KEPT_PICKED = "picked"
private const val KEPT_KIND = "kind"
private const val KEPT_ID = "id"
private const val KEPT_FEATURE = "feature"
private const val KEPT_ELEMENT = "element"
private const val KEPT_PART = "part"
private const val KEPT_ASSEMBLY = "assembly"
private const val KEPT_BODY = "body"
private const val KEPT_FACES = "faces"
private const val KEPT_ROWS = "rows"
private const val KEPT_PICKS = "picks"
private const val KEPT_EDGES = "edges"
private const val KEPT_VERTICES = "vertices"
