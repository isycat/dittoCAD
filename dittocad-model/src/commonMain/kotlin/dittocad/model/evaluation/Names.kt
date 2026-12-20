package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceLink
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.PartFace
import dittocad.numbers.Message

/**
 * What the user calls things, for every message and row that names them: features, volumes and faces by the names the
 * user gave, never by their ids (regression case 262).
 */
object Names {
    /** What a user calls feature [id]: its name, or null where the part no longer has it. */
    fun of(part: Part, id: FeatureId): String? = part.featureOrNull(id)?.name

    /** Feature [id]'s name after [kind], as `the sketch "lid"`, or the kind alone where the part no longer has it. */
    fun quoted(part: Part, kind: String, id: FeatureId): String = of(part, id)?.let { "$kind \"$it\"" } ?: kind

    /**
     * What a user calls volume [id]: a piece of a split by what it came from and its side, `block behind`, `block in
     * front 2` where that side has more pieces, as [derived] counts them; a volume a script declared by the name it was
     * declared under; any other by the feature that made it. With [evaluation], as the elements panel names what it is:
     * the volume a composite element's Combine children made by that element's name, and the one volume a script
     * declares by its element's name as it is now, a copy's or a renamed one's alike, never the name in its script.
     */
    fun ofBody(part: Part, id: BodyId, derived: Map<BodyId, Derivation> = emptyMap(), evaluation: Evaluation? = null): String {
        evaluation?.joins?.entries?.firstOrNull { id in it.value.keys }?.key
            ?.let { element -> part.elementsById[element]?.name }?.let { return it }
        val declared = id.value.substringAfter(BODY, "")
        val piece = declared.substringAfterLast(PIECE, "")
        if (piece.isNotEmpty()) {
            val from = BodyId(declared.substringBeforeLast(PIECE))
            val (side, index) = piece.substringBefore('.') to piece.substringAfter('.').toIntOrNull()
            val count = derived[id]?.count
            val numbered = index != null && (count ?: index) > 1
            val word = if (side == APART) "" else " ${side.replace('-', ' ')}"
            return "${ofBody(part, from, derived, evaluation)}$word${if (numbered || side == APART) " $index" else ""}"
        }
        val alone = evaluation?.featureBodies?.get(id.creator)?.keys
            ?.count { it.creator == id.creator && PIECE !in it.value } == 1
        return declared.takeUnless { it.isEmpty() || alone } ?: of(part, id.creator) ?: declared.ifEmpty { VOLUME_GONE }
    }

    /** Volume [id] as a message names it: its name in quotes. */
    fun quotedBody(part: Part, id: BodyId, derived: Map<BodyId, Derivation> = emptyMap()): String = "\"${ofBody(part, id, derived)}\""

    /**
     * What a user calls the face [made] names: its place on the feature that made it, as `top of "block"`, `side 2 of
     * "block"` or `cut of "plane"`; a face of a volume a script declared on that volume, by the name it was declared
     * under, never by the script's own names for its primitives (`top of "block"` for `F1/block.box0.top`); a face
     * whose feature is gone by its place alone. With [evaluation], a face of the one volume a script declares is on
     * that script's element, by its name now, as the elements panel names it.
     */
    fun ofFace(part: Part, made: String, evaluation: Evaluation? = null): String {
        val face = FaceName(made)
        val maker = makerOf(face)
        val rest = baseOf(face).value.removePrefix(maker.value)
        val feature = part.featureOrNull(maker)
        if (feature?.definition is ImportedFeature && rest.startsWith(BODY)) return ofFileFace(feature.name, rest.drop(1))
        ofBlendFace(part, feature, rest)?.let { return it }
        // A script's volume name may hold dots of its own, `lid.v2`: it runs up to the first of its primitives' names.
        val words = rest.split('.')
        val declared = if (rest.startsWith(BODY)) {
            val first = words.indexOfFirst { NAMED_PRIMITIVE.matches(it) }.takeIf { it > 0 } ?: 1
            words.take(first).joinToString(".").drop(1)
        } else {
            null
        }
        // A script's face: what follows its last primitive's name, `top` of `block.box0.top`.
        val place = if (declared != null) {
            words.drop(words.indexOfLast(PRIMITIVE::matches) + 1)
        } else {
            rest.removePrefix(".").split('.')
        }
        val role = place.filter { it.isNotEmpty() }.joinToString(" ") { word ->
            SIDE.matchEntire(word)?.let { "${it.groupValues[1].replace(Regex("^r$"), "region")} ${it.groupValues[2].toInt() + 1}" } ?: word
        }
        val alone = evaluation?.featureBodies?.get(maker)?.keys?.count { it.creator == maker && PIECE !in it.value } == 1
        val owner = (declared?.takeUnless { alone } ?: of(part, maker) ?: declared)?.let { "\"$it\"" }
        return listOfNotNull(role.ifEmpty { null }, owner).joinToString(" of ").ifEmpty { FACE }
    }

    /**
     * A face a fillet or a chamfer made, [rest] of its name after the blend's id holding the two faces whose edge it
     * blends, `[F1.top|F1.side0]`, as a user calls it: `round of "Fillet 2" between top of "block" and side 1 of
     * "block"`, a corner it rounded `corner of ...`; null for any other face (report 651: the raw names were shown).
     */
    private fun ofBlendFace(part: Part, feature: Feature?, rest: String): String? {
        if (!rest.startsWith('[')) return null
        val close = closingOf(rest) ?: return null
        val sides = topLevel(rest.substring(1, close), '|').takeIf { it.size >= 2 } ?: return null
        val word = when ((feature?.definition as? BlendFeature)?.shape) {
            BlendShape.CHAMFER -> "bevel"
            else -> "round"
        }
        // Where three or more faces meet, the blend's corner there.
        val after = rest.substring(close + 1).split('.').filter { it.isNotEmpty() }.joinToString(" ")
            .ifEmpty { if (sides.size > 2) CORNER else "" }
        val what = listOf(after, word).filter { it.isNotEmpty() }.joinToString(" of the ")
        val owner = feature?.let { " of \"${it.name}\"" }.orEmpty()
        val named = sides.map { ofFace(part, it) }
        return "$what$owner between ${named.dropLast(1).joinToString(", ")} and ${named.last()}"
    }

    // Where the bracket [text] opens with closes, those within it passed over; null where it never does.
    private fun closingOf(text: String): Int? {
        var depth = 0
        text.forEachIndexed { index, char ->
            if (char == '[') depth++
            if (char == ']' && --depth == 0) return index
        }
        return null
    }

    // [text] split at each [separator] outside brackets.
    private fun topLevel(text: String, separator: Char): List<String> {
        val parts = mutableListOf<String>()
        var depth = 0
        var start = 0
        text.forEachIndexed { index, char ->
            when {
                char == '[' -> depth++
                char == ']' -> depth--
                char == separator && depth == 0 -> parts += text.substring(start, index).also { start = index + 1 }
            }
        }
        return parts + text.substring(start)
    }

    /**
     * A face of a file's solid, [named] as the file names it under feature [feature]: `face 49 of "Enlèv. mat.-Extru.19"`
     * where the file named it after its solid and its place, counted from 1; the file's own name for it, on the feature,
     * where the file gave it one. Names in files hold any characters, dots and spaces among them (report 400).
     */
    private fun ofFileFace(feature: String, named: String): String {
        val counted = FILE_FACE.matchEntire(named)
            ?: return "\"$named\" of \"$feature\""
        val (solid, index, half) = counted.destructured
        return "${if (half.isEmpty()) "" else "other half of "}face ${index.toInt() + 1} of \"$solid\""
    }

    /**
     * An end of a joint as a user calls it, on [part]: a face with the element that made it, `top of "plate" in "Base"`;
     * or an origin, `origin of "Base"`, `origin of the part`.
     */
    fun ofEnd(part: Part, end: PartFace): String {
        fun element(id: ElementId) = part.elementsById[id]?.let { "\"${it.name}\"" } ?: id.value
        if (end.isOrigin) return end.originOf?.let { "origin of ${element(it)}" } ?: "origin of the part"
        val maker = makerOf(FaceName(end.face.value))
        val within = part.featureOrNull(maker)?.element?.let { " in ${element(it)}" }.orEmpty()
        return ofFace(part, end.face.value) + within
    }

    /** The face [link] finds, as a user calls it, with the volume it lies on where another feature made the volume. */
    fun onLink(part: Part, link: FaceLink): String {
        val face = ofFace(part, link.made)
        return if (makerOf(FaceName(link.made)) == link.body.creator) face else "$face on ${quotedBody(part, link.body)}"
    }

    /**
     * [said] with every face it names by its name in the model, as the kernel says them, `F1.side0~[F3.side1]#0`, named
     * as a user calls it instead: those [faces] lists, a file's face named after its solid, whatever that name holds
     * (`F31/Enlèv. mat.-Extru.19.face47`), then any other written so. One pass: a name put in is never read again, so a
     * volume's name that looks like a face's, `"P1.2"`, stays as it is.
     */
    fun inMessage(
        part: Part,
        said: Message,
        faces: List<FaceName> = emptyList(),
        blend: BlendShape? = null,
        lettered: MutableList<FaceName>? = null,
    ): Message {
        val listed = faces.map { it.value }.distinct().sortedByDescending { it.length }.map(Regex::escape)
        val files = part.features.filter { it.definition is ImportedFeature }.map { fileFace(Regex.escape(it.id.value)) }
        val faceNames = Regex((listed + files + FACE_NAME.pattern).joinToString("|"))
        val named = { text: String -> inWords(text.replace(faceNames) { inFailure(part, it.value, lettered) }, blend) }
        return said.copy(texts = said.texts.map(named))
    }

    /** A face of the file read by feature [id], as the import names it after its solid: `F31/<solid>.face47`, split or not. */
    private fun fileFace(id: String): String = """\b$id/[^/"\n]+?\.face\d+(?:\.half)?$SPLITS"""

    /**
     * The face [made] as a failure says it, where [lettered] gathers the faces it letters: by its name where that is
     * words alone, `top of "block"`; else by a letter, `face A`, that the viewport shows on the face itself, never by a
     * number the user cannot find (`face 124 of "Plateau rond"`, `side 3 of "plate"`) nor by a fillet's long name
     * (UX-33). Without [lettered], by its name.
     */
    private fun inFailure(part: Part, made: String, lettered: MutableList<FaceName>?): String {
        val name = ofFace(part, made)
        if (lettered == null || !FaceLetters.needsLetter(part, made, name)) return name
        val face = FaceName(made)
        val index = lettered.indexOf(face).takeIf { it >= 0 } ?: lettered.size.also { lettered += face }
        return "face ${FaceLetters.letterOf(index)}"
    }

    /**
     * [problem] with every face it names named as a user calls it, and in the words a user knows, in what it says and in
     * how to fix it: a fillet's or a chamfer's problem by that word.
     */
    fun inProblem(part: Part, problem: Problem): Problem {
        val blend = (part.featureOrNull(problem.feature)?.definition as? BlendFeature)?.shape
        // The faces it letters first, in the order of their letters, then the rest it lights.
        val lettered = mutableListOf<FaceName>()
        val said = inMessage(part, problem.said, problem.faces, blend, lettered)
        val fix = problem.fix?.let { inMessage(part, it, problem.faces, blend, lettered) }
        return problem.copy(said = said, fix = fix, faces = lettered + problem.faces.filter { it !in lettered })
    }

    /**
     * [text] in the words a user knows, as the kernel's own say it otherwise: a volume, never a body or a solid; a fillet
     * or a chamfer, as [blend] is, never a blend, which is either; what stands in quotes, a name, as it is.
     */
    fun inWords(text: String, blend: BlendShape?): String = text.split('"').mapIndexed { index, part ->
        if (index % 2 == 1) part else inWordsUnquoted(part, blend)
    }.joinToString("\"")

    private fun inWordsUnquoted(text: String, blend: BlendShape?): String = WORDS.fold(text) { written, (word, said) ->
        written.replace(word) { found -> cased(found.value, said(blend)) }
    }

    /** [said] with its first letter a capital where [found] began with one. */
    private fun cased(found: String, said: String): String =
        if (found.first().isUpperCase()) said.replaceFirstChar { it.uppercase() } else said

    private const val BODY = '/'
    private const val PIECE = '@'
    private const val VOLUME_GONE = "a volume no longer there"
    private const val FACE = "a face"
    private const val CORNER = "corner"

    // A face as the model names it: its feature's id, its place there, and the cuts that split it, `F1.top~[F3.side0]#0`.
    private const val SPLITS = """(?:~\[[^\]]*](?:#\d+)?|#\d+)*"""

    // A face a blend made names the two it lies between in brackets, `F3[F1.top|F2[F1.side0|F1.side1]]`: one level of
    // brackets within them is read whole.
    private const val BETWEEN = """\[(?:[^\[\]\s"]|\[[^\[\]\s"]*])*](?:\.[\w-]+)*"""
    private val FACE_NAME = Regex("""\b[A-Z]\d+(?:$BETWEEN|(?:/[\w-]+)?(?:\.[\w-]+)+)$SPLITS""")

    // A script's primitive as its faces' names stem from it, `box0`, and what builds on one, `pattern1`.
    private val PRIMITIVE = Regex("""(box|cylinder|prism|revolve|pattern|mirror|cut)\d+|\d+""")

    // A primitive by its kind's name, where a script's volume name ends: never a bare number, which a name may hold.
    private val NAMED_PRIMITIVE = Regex("""(box|cylinder|prism|revolve|pattern|mirror|cut)\d+""")

    // A file's face named after its solid and its place there, counted from 0, as a STEP file's import names it.
    private val FILE_FACE = Regex("""(.+)[. ]face(\d+)(\.half)?""")

    // The kernel's words and the user's: a blend is a fillet or a chamfer, as the feature that failed is, or either.
    private fun blendWord(blend: BlendShape?, one: (String) -> String): String =
        blend?.let { one(it.word) } ?: "${one("fillet")} or ${one("chamfer")}"

    private val WORDS: List<Pair<Regex, (BlendShape?) -> String>> = listOf(
        Regex("""\bblends of both kinds\b""", RegexOption.IGNORE_CASE) to { _ -> "fillets and chamfers" },
        Regex("""\b(?:bodies|solids)\b""", RegexOption.IGNORE_CASE) to { _ -> "volumes" },
        Regex("""\b(?:body|solid)\b""", RegexOption.IGNORE_CASE) to { _ -> "volume" },
        Regex("""\bblends\b""", RegexOption.IGNORE_CASE) to { blend -> blendWord(blend) { "${it}s" } },
        Regex("""\bblended\b""", RegexOption.IGNORE_CASE) to { blend -> blendWord(blend) { "${it}ed" } },
        Regex("""\bblending\b""", RegexOption.IGNORE_CASE) to { blend -> blendWord(blend) { "${it}ing" } },
        Regex("""\bblend\b""", RegexOption.IGNORE_CASE) to { blend -> blendWord(blend) { it } },
    )

    // A side or a hole counted from 0 in its name, said counted from 1: side0 is side 1.
    private val SIDE = Regex("""(side|hole|r)(\d+)""")
}
