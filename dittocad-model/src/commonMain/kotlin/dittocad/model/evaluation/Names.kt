package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartFace
import dittocad.numbers.Message

/**
 * What the user calls things, for every message and row that names them: features, volumes and faces by the names the
 * user gave, never by their ids (owner report 262).
 */
object Names {
    /** What a user calls feature [id]: its name, or null where the part no longer has it. */
    fun of(part: Part, id: FeatureId): String? = part.featureOrNull(id)?.name

    /** Feature [id]'s name after [kind], as `the sketch "lid"`, or the kind alone where the part no longer has it. */
    fun quoted(part: Part, kind: String, id: FeatureId): String = of(part, id)?.let { "$kind \"$it\"" } ?: kind

    /**
     * What a user calls volume [id]: a piece of a split by what it came from and its side, `block behind`, `block in
     * front 2` where that side has more pieces, as [derived] counts them; a volume a script declared by the name it was
     * declared under; any other by the feature that made it.
     */
    fun ofBody(part: Part, id: BodyId, derived: Map<BodyId, Derivation> = emptyMap()): String {
        val declared = id.value.substringAfter(BODY, "")
        val piece = declared.substringAfterLast(PIECE, "")
        if (piece.isNotEmpty()) {
            val from = BodyId(declared.substringBeforeLast(PIECE))
            val (side, index) = piece.substringBefore('.') to piece.substringAfter('.').toIntOrNull()
            val count = derived[id]?.count
            val numbered = index != null && (count ?: index) > 1
            val word = if (side == APART) "" else " ${side.replace('-', ' ')}"
            return "${ofBody(part, from, derived)}$word${if (numbered || side == APART) " $index" else ""}"
        }
        return declared.ifEmpty { of(part, id.creator) ?: VOLUME_GONE }
    }

    /** Volume [id] as a message names it: its name in quotes. */
    fun quotedBody(part: Part, id: BodyId, derived: Map<BodyId, Derivation> = emptyMap()): String = "\"${ofBody(part, id, derived)}\""

    /**
     * What a user calls the face [made] names: its place on the feature that made it, as `top of "block"`, `side 2 of
     * "block"` or `cut of "plane"`; a face of a volume a script declared on that volume, by the name it was declared
     * under, never by the script's own names for its primitives (`top of "block"` for `F1/block.box0.top`); a face
     * whose feature is gone by its place alone.
     */
    fun ofFace(part: Part, made: String): String {
        val face = FaceName(made)
        val maker = makerOf(face)
        val rest = baseOf(face).value.removePrefix(maker.value)
        val declared = rest.takeIf { it.startsWith(BODY) }?.drop(1)?.substringBefore('.')
        // A script's face: what follows its last primitive's name, `top` of `block.box0.top`.
        val place = if (declared !=
            null
        ) {
            rest.split('.').let { words -> words.drop(words.indexOfLast(PRIMITIVE::matches) + 1) }
        } else {
            rest.removePrefix(".").split('.')
        }
        val role = place.filter { it.isNotEmpty() }.joinToString(" ") { word ->
            SIDE.matchEntire(word)?.let { "${it.groupValues[1].replace(Regex("^r$"), "region")} ${it.groupValues[2].toInt() + 1}" } ?: word
        }
        val owner = (declared ?: of(part, maker))?.let { "\"$it\"" }
        return listOfNotNull(role.ifEmpty { null }, owner).joinToString(" of ").ifEmpty { FACE }
    }

    /**
     * An end of a joint as a user calls it, on [part]: a face with the element that made it, `top of "plate" in "Base"`;
     * or an origin, `origin of "Base"`, `origin of the part`.
     */
    fun ofEnd(part: Part, end: PartFace): String {
        fun element(id: ElementId) = part.elements.firstOrNull { it.id == id }?.let { "\"${it.name}\"" } ?: id.value
        if (end.isOrigin) return end.originOf?.let { "origin of ${element(it)}" } ?: "origin of the part"
        val maker = makerOf(FaceName(end.face.value))
        val within = part.features.firstOrNull { it.id == maker }?.element?.let { " in ${element(it)}" }.orEmpty()
        return ofFace(part, end.face.value) + within
    }

    /** The face [link] finds, as a user calls it, with the volume it lies on where another feature made the volume. */
    fun onLink(part: Part, link: FaceLink): String {
        val face = ofFace(part, link.made)
        return if (makerOf(FaceName(link.made)) == link.body.creator) face else "$face on ${quotedBody(part, link.body)}"
    }

    /**
     * [said] with every face it names by its name in the model, as the kernel says them, `F1.side0~[F3.side1]#0`, named
     * as a user calls it instead: those [faces] lists, then any other written so.
     */
    fun inMessage(part: Part, said: Message, faces: List<FaceName> = emptyList()): Message {
        val listed = faces.map { it.value }.distinct().sortedByDescending { it.length }
        val named = { text: String ->
            listed.fold(text) { written, face -> written.replace(face, ofFace(part, face)) }
                .replace(FACE_NAME) { ofFace(part, it.value) }
        }
        return said.copy(texts = said.texts.map(named))
    }

    /** [problem] with every face it names named as a user calls it, in what it says and in how to fix it. */
    fun inProblem(part: Part, problem: Problem): Problem = problem.copy(
        said = inMessage(part, problem.said, problem.faces),
        fix = problem.fix?.let { inMessage(part, it, problem.faces) },
    )

    private const val BODY = '/'
    private const val PIECE = '@'
    private const val VOLUME_GONE = "a volume no longer there"
    private const val FACE = "a face"

    // A face as the model names it: its feature's id, its place there, and the cuts that split it, `F1.top~[F3.side0]#0`.
    private val FACE_NAME = Regex("""\b[A-Z]\d+(?:/[\w-]+)?(?:\.[\w-]+)+(?:~\[[^\]]*](?:#\d+)?|#\d+)*""")

    // A script's primitive as its faces' names stem from it, `box0`, and what builds on one, `pattern1`.
    private val PRIMITIVE = Regex("""(box|cylinder|revolve|pattern|mirror|cut)\d+|\d+""")

    // A side or a hole counted from 0 in its name, said counted from 1: side0 is side 1.
    private val SIDE = Regex("""(side|hole|r)(\d+)""")
}
