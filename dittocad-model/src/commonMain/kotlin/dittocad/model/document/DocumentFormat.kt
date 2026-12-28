package dittocad.model.document

import dittocad.model.evaluation.LocationsResolved
import dittocad.model.evaluation.placesWhole
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The native file format: YAML ([Yaml]), never JSON, written deterministically, so one model always saves to the same
 * bytes. The model's serializers work on kotlinx's element tree in memory; only the text a file holds is YAML.
 */
object DocumentFormat {
    private val json = Json {
        classDiscriminator = KIND_KEY
        encodeDefaults = false
        ignoreUnknownKeys = false
    }

    fun encode(document: Document): String = Yaml.write(treeOf(document))

    /** [document] as the tree [encode] writes. */
    fun treeOf(document: Document): JsonObject = json.encodeToJsonElement(Document.serializer(), document).jsonObject

    /** [tree] written as [encode] writes a document: a document's tree is written to the bytes [encode] gives it. */
    internal fun textOf(tree: JsonElement): String = Yaml.write(tree)

    /** [text] read as the tree of a document, or of a piece of a project, as [decode] reads it before anything else. */
    fun parse(text: String): JsonObject = Yaml.read(text) as? JsonObject ?: throw IllegalArgumentException("not a dittoCAD document")

    /** Whether [tree], as [parse] reads it, is a document's: it names its format, as every document's file does. */
    fun isDocument(tree: JsonObject): Boolean = FORMAT_KEY in tree

    /**
     * Reads a document, brought up to this build's version: every field a version adds has a default that reads an
     * older file as it was meant, and a file from before version 11 is one part, the first, with the parameters it
     * held as the part's own. One written by a newer version of the format is refused with the versions named, and
     * one from before version 5 with code features: their programs are in the first slice's language, which no longer
     * runs. Files before version 5 named their version only where it was not their build's default, so a file that
     * names none is from before version 5.
     */
    fun decode(text: String): Document = decodeTree(parse(text))

    /** The document [tree] holds, read as [parse] gives it: as [decode] reads its file. */
    fun decodeTree(tree: JsonObject): Document {
        require(tree[PROJECT_KEY]?.jsonPrimitive?.booleanOrNull != true) { "a project's own file: it opens with its project" }
        val written = tree[VERSION_KEY]?.jsonPrimitive?.int ?: (SCRIPTS - 1)
        // The version is checked before the rest is read: a newer file may hold kinds this build does not know.
        require(written <= Document.VERSION) {
            "the document was saved by format version $written; this build reads up to ${Document.VERSION}"
        }
        val format = tree[FORMAT_KEY]?.jsonPrimitive?.content ?: Document.FORMAT
        require(format == Document.FORMAT) { "not a dittoCAD document (format '$format')" }
        val unread = if (written < Document.VERSION) unreadConstruction(tree) else emptyList()
        require(unread.isEmpty()) {
            "it was saved by format version $written, which stored ${unread.joinToString { "'$it'" }} in a way dittoCAD no longer reads. " +
                "The file has not been changed; the version that saved it still opens it"
        }
        val read = migrated(tree, written)
        // An instance was a feature of its own before version LINKED; it is an element linked to its source now.
        val instances = if (written < LINKED) OldInstances.taken(read) else null
        // Things stood by an origin, angles and a placement before version LOCATIONS; each by its location and rotation now.
        val located = if (written < LOCATIONS) LocationsFolded.of(instances?.json ?: read) else null
        val unlinked = located?.json ?: instances?.json ?: read
        val decoded = if (written < PARTS) {
            Document.of(json.decodeFromJsonElement(Part.serializer(), JsonObject(unlinked - VERSION_KEY - FORMAT_KEY)))
        } else {
            json.decodeFromJsonElement(Document.serializer(), unlinked)
        }
        val document =
            instances?.let { decoded.copy(parts = decoded.parts.mapIndexed { index, part -> it.linked(index, part) }) } ?: decoded
        val apart = tidied(document, written)
        // A place a link reaches is named by whole faces where a cut that split one does not move it, as one made now is.
        val resolved = (located?.let { LocationsResolved.of(apart, it.turns, it.partOrigins) } ?: apart).placesWhole()
        // A document never shows fewer places than the fewest a document may set, whatever a file says (report 353).
        return resolved.copy(
            version = Document.VERSION,
            decimals = resolved.decimals.coerceIn(Document.DECIMALS, Document.MOST_DECIMALS),
            // Loops picked before chains were kept, turns about lines in numbers written before they were read in their
            // element's coordinates, and faces constrained to faces before those were links, are made as they were once
            // the document is evaluated, as are features saved inside a composite that act on its joined solid, and the
            // edges a blend's old tangent switch took.
            upgradeFrom = written.takeIf { upgrades(it, resolved) },
        )
    }

    /** [document], read from a file of format version [written], as one written now holds it once read. */
    private fun tidied(document: Document, written: Int): Document {
        val features = document.parts.flatMap { it.features }
        val programs = features.filter { it.definition is CodeFeature }.takeIf { written < SCRIPTS }.orEmpty()
        require(programs.isEmpty()) {
            "the code features ${programs.joinToString { "'${it.name}' (${it.id})" }} are programs in the first slice's language, " +
                "which format version $SCRIPTS replaced with Kotlin scripts; they have to be written again as scripts"
        }
        val scripted = if (ScriptTypeNames.renames(written)) document.withScripts { ScriptTypeNames.renamed(it, written) } else document
        // An element saved before Combine children kept its volumes apart, and goes on doing so.
        val typed = if (written < COMBINE_CHILDREN) scripted.copy(parts = scripted.parts.map { it.withElementsApart() }) else scripted
        // Circles and arcs shared a centre point for good where one was drawn on another's centre, until files of
        // version 85 written before that ended: each now has its own, held concentric by a constraint.
        val centred = typed.copy(parts = typed.parts.map { it.withCentresApart() })
        // A face's rotation was an element of its own before version ROTATIONS; it is an attribute of what made it now.
        return if (written < ROTATIONS) centred.copy(parts = centred.parts.map(RotationsFolded::of)) else centred
    }

    /** [tree], written by format version [written], with what older files wrote as JSON read as files write it now. */
    private fun migrated(tree: JsonObject, written: Int): JsonObject {
        // An add was called a join before version ADDS; no other kind was ever named "join".
        val named = if (written < ADDS) renamed(tree, "join", "add") as JsonObject else tree
        // A cut by a plane first named its construction plane alone; it names any plane now.
        val planed = planesReferenced(named) as JsonObject
        // A turn of a face first named the face whose shared edge it turns about; it names the line now.
        val turned = if (written < TURN_AXES) turnsAboutEdges(planed) as JsonObject else planed
        // A feature kept a colour for its volumes and its faces before version MATERIALS; each is a material of that base.
        val coloured = if (written < MATERIALS) materialsOf(turned) as JsonObject else turned
        // A face's rotation was a kind of its own before version ROTATIONS: each is an extension or cut of the face now.
        val rotated = if (written < ROTATIONS) rotationsAsAttributes(coloured) as JsonObject else coloured
        // A sweep's path was a sketch's curves alone before version EDGE_PATHS; it says which it is now.
        val paths = if (written < EDGE_PATHS) pathsOfCurves(rotated) as JsonObject else rotated
        // Move elements and spheres were kinds of their own before; each is folded into what it is now.
        return folded(paths, written)
    }

    /** The names of the construction elements in [element] stored as anything but a plain plane, line or point. */
    private fun unreadConstruction(element: JsonElement): List<String> = when (element) {
        is JsonObject -> {
            val definition = element[DEFINITION] as? JsonObject
            val datum = (definition?.get(DATUM) as? JsonObject)?.get(KIND_KEY)
            val unread = definition?.get(KIND_KEY) == JsonPrimitive(CONSTRUCTION) && datum != null && datum !in PLAIN_CONSTRUCTION
            if (unread) {
                listOf((element["name"] ?: element["id"])?.jsonPrimitive?.content.orEmpty())
            } else {
                element.values.flatMap(::unreadConstruction)
            }
        }
        is JsonArray -> element.flatMap(::unreadConstruction)
        else -> emptyList()
    }

    /** [this] with the source of every code feature of every part made by [rewrite]. */
    private fun Document.withScripts(rewrite: (String) -> String): Document = copy(
        parts = parts.map { part ->
            part.copy(
                features = part.features.map { feature ->
                    val code = feature.definition as? CodeFeature
                    code?.let { feature.copy(definition = it.copy(source = rewrite(it.source))) } ?: feature
                },
            )
        },
    )

    private fun Part.withElementsApart(): Part = copy(elements = elements.map { it.copy(joined = false) })

    /** [element] with every cut by a plane that names its construction plane alone naming it as a plane reference. */
    private fun planesReferenced(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.mapValues { (key, value) ->
                val bare = element[KIND_KEY] == JsonPrimitive(PLANE_CUT) && key == PLANE && value is JsonPrimitive
                if (bare) JsonObject(mapOf(KIND_KEY to JsonPrimitive(CONSTRUCTION), FEATURE to value)) else planesReferenced(value)
            },
        )
        is JsonArray -> JsonArray(element.map(::planesReferenced))
        else -> element
    }

    /** [element] with every turn of a face that names a face to turn about naming the edge the two share. */
    private fun turnsAboutEdges(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> if (element[KIND_KEY] == JsonPrimitive(TURN_FACE) && element[ABOUT] is JsonPrimitive) {
            val edge = JsonObject(mapOf(FIRST to checkNotNull(element[FACE]), SECOND to checkNotNull(element[ABOUT])))
            JsonObject(element + (ABOUT to JsonObject(mapOf(KIND_KEY to JsonPrimitive(EDGE), EDGE to edge))))
        } else {
            JsonObject(element.mapValues { (_, value) -> turnsAboutEdges(value) })
        }
        is JsonArray -> JsonArray(element.map(::turnsAboutEdges))
        else -> element
    }

    /** [element] with every sweep's path, a sketch's curves, saying so by its kind. */
    private fun pathsOfCurves(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> if (element[KIND_KEY] == JsonPrimitive(SWEEP) && element[PATH] is JsonObject) {
            JsonObject(element + (PATH to JsonObject(mapOf(KIND_KEY to JsonPrimitive(CURVES)) + checkNotNull(element[PATH] as JsonObject))))
        } else {
            JsonObject(element.mapValues { (_, value) -> pathsOfCurves(value) })
        }
        is JsonArray -> JsonArray(element.map(::pathsOfCurves))
        else -> element
    }

    /** [element] with every feature's colour, and its faces' colours, the base of a material each. */
    private fun materialsOf(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> if (DEFINITION in element) {
            fun material(colour: JsonElement) = JsonObject(mapOf(BASE to colour))
            val faces = (element[FACE_COLOURS] as? JsonObject)?.let { colours -> JsonObject(colours.mapValues { material(it.value) }) }
            JsonObject(
                element - COLOUR - FACE_COLOURS +
                    listOfNotNull(element[COLOUR]?.let { MATERIAL to material(it) }, faces?.let { FACE_MATERIALS to it }),
            )
        } else {
            JsonObject(element.mapValues { (_, value) -> materialsOf(value) })
        }
        is JsonArray -> JsonArray(element.map(::materialsOf))
        else -> element
    }

    /**
     * [tree], written at version [written], with what was a kind of its own folded in: move elements into their makers'
     * placements before version PLACEMENTS, spheres into solids made as spheres before version SPHERE_SOLIDS.
     */
    private fun folded(tree: JsonObject, written: Int): JsonObject {
        val placed = if (written < PLACEMENTS) MovesFolded.of(tree) else tree
        return if (written < SPHERE_SOLIDS) SpheresFolded.of(placed) as JsonObject else placed
    }

    /**
     * [element] with each face rotation an attribute: `faceTurns` read as `faceRotations`, and each rotation of a face
     * that was a kind of its own an extension or cut of the face, moved by nothing and rotated as it was.
     */
    private fun rotationsAsAttributes(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> if (element[KIND_KEY] == JsonPrimitive(TURN_FACE)) {
            val rotation = JsonObject(element - KIND_KEY)
            JsonObject(
                listOfNotNull(
                    KIND_KEY to JsonPrimitive(PRESS_PULL),
                    FACE to checkNotNull(element[FACE]),
                    DISTANCE to JsonPrimitive(UNMOVED),
                    element[BODY]?.let { BODY to it },
                    ROTATIONS_KEY to JsonArray(listOf(rotation)),
                ).toMap(),
            )
        } else {
            JsonObject(
                element.entries.associate { (key, value) ->
                    (
                        if (key ==
                            FACE_TURNS
                        ) {
                            FACE_ROTATIONS
                        } else {
                            key
                        }
                        ) to rotationsAsAttributes(value)
                },
            )
        }
        is JsonArray -> JsonArray(element.map(::rotationsAsAttributes))
        else -> element
    }

    /** [definition] with every text it holds, the names of the faces and volumes it reads among them, made by [rewrite]. */
    fun rewritingNames(definition: FeatureDefinition, rewrite: (String) -> String): FeatureDefinition = json.decodeFromJsonElement(
        FeatureDefinition.serializer(),
        texts(json.encodeToJsonElement(FeatureDefinition.serializer(), definition), rewrite),
    )

    private fun texts(element: JsonElement, rewrite: (String) -> String): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { (key, value) -> if (key == KIND_KEY) value else texts(value, rewrite) })
        is JsonArray -> JsonArray(element.map { texts(it, rewrite) })
        is JsonPrimitive -> if (element.isString) JsonPrimitive(rewrite(element.content)) else element
    }

    /** [element] with every object of kind [from] made of kind [to]. */
    private fun renamed(element: JsonElement, from: String, to: String): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.mapValues { (key, value) ->
                if (key == KIND_KEY && value == JsonPrimitive(from)) JsonPrimitive(to) else renamed(value, from, to)
            },
        )
        is JsonArray -> JsonArray(element.map { renamed(it, from, to) })
        else -> element
    }

    private const val VERSION_KEY = "version"
    private const val FORMAT_KEY = "format"

    /** The header a project's own file carries (decision 16), true there and absent in every other file. */
    const val PROJECT_KEY = "project"

    /** The version whose code features are Kotlin scripts, and the first to name its version in every file. */
    private const val SCRIPTS = 5

    /** The version whose documents hold parts. */
    private const val PARTS = 11

    /** The version whose adds were no longer called joins. */
    private const val ADDS = 26

    /** The version whose turns of a face name the line they turn about. */
    private const val TURN_AXES = 55

    /** The version whose features keep materials where they kept colours. */
    private const val MATERIALS = 70

    /** The version whose instances are elements linked to their source. */
    private const val LINKED = 85

    /** The version whose elements add their volumes together, unless turned off. */
    private const val COMBINE_CHILDREN = 71

    /** The version whose volumes stand where their maker's placement puts them, with no move elements. */
    private const val PLACEMENTS = 82

    /** The version whose spheres are solids made as spheres, no kind of their own. */
    private const val SPHERE_SOLIDS = 84

    /** The version whose things stand by one location and one rotation, each with an origin of its own. */
    private const val LOCATIONS = 113
    private const val ROTATIONS = 123
    private const val AFTER_COMPOSITES = 128

    /** The version from which a blend names each edge that runs on smoothly, never a switch that takes them. */
    private const val TANGENTS_NAMED = 134

    // Whether [document], written at version [written], has what only its evaluation can write as files write it now.
    private fun upgrades(written: Int, document: Document) =
        written < AFTER_COMPOSITES || (written < TANGENTS_NAMED && document.switchesTangents)

    // Whether a blend in it has the switch that took the edges its own run on into smoothly.
    private val Document.switchesTangents: Boolean
        get() = parts.any { part -> part.features.any { (it.definition as? BlendFeature)?.tangentFromOldFile == true } }

    // A sweep's path says whether it is a sketch's curves or the part's edges.
    private const val EDGE_PATHS = 131

    private const val DEFINITION = "definition"
    private const val COLOUR = "colour"
    private const val FACE_COLOURS = "faceColours"
    private const val MATERIAL = "material"
    private const val FACE_MATERIALS = "faceMaterials"
    private const val BASE = "base"
    private const val KIND_KEY = "kind"
    private const val TURN_FACE = "turn-face"
    private const val PRESS_PULL = "press-pull"
    private const val DISTANCE = "distance"
    private const val BODY = "body"
    private const val ROTATIONS_KEY = "rotations"
    private const val FACE_TURNS = "faceTurns"
    private const val FACE_ROTATIONS = "faceRotations"
    private const val ABOUT = "about"
    private const val FACE = "face"
    private const val EDGE = "edge"
    private const val FIRST = "first"
    private const val SECOND = "second"
    private const val PLANE_CUT = "plane-cut"
    private const val PLANE = "plane"
    private const val CONSTRUCTION = "construction"
    private const val DATUM = "datum"
    private val PLAIN_CONSTRUCTION = listOf("plane", "line", "point").map(::JsonPrimitive)
    private const val FEATURE = "feature"
    private const val SWEEP = "sweep"
    private const val PATH = "path"
    private const val CURVES = "curves"
}
