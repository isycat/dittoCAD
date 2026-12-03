package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.FaceLink
import dittocad.model.document.Part

/**
 * How a failure says where it is (UX-33): a face it cannot name in words, `side 3 of "plate"` or `face 124 of "Plateau
 * rond"`, by a letter, `face A`, that the viewport shows on the face itself ([Names.inProblem]); a face no longer there,
 * which nothing can show, by its name where that is words alone, and not at all otherwise.
 */
object FaceLetters {
    /** The letter of the [index]th face a failure letters, from 0: A to Z, then AA, AB and on. */
    fun letterOf(index: Int): String =
        if (index < LETTERS) ('A' + index).toString() else letterOf(index / LETTERS - 1) + letterOf(index % LETTERS)

    /** The letters a failure's words name faces by, outside the names it quotes, in the order they first appear. */
    fun lettersIn(text: String): List<String> {
        val unquoted = text.split('"').filterIndexed { index, _ -> index % 2 == 0 }.joinToString(" ")
        return LETTERED.findAll(unquoted).map { it.groupValues[1] }.distinct().toList()
    }

    /** Each face [problem], named by [Names.inProblem], letters, by its letter: those it names first among its faces, in turn. */
    fun letteredFaces(problem: Problem): List<Pair<String, FaceName>> =
        lettersIn(listOfNotNull(problem.message, problem.remedy).joinToString(" ")).zip(problem.faces)

    /**
     * The face [made], no longer there, set off as a failure says it after what it was to it, `the face it moves, top of
     * "block", is not there`: its name where that is words alone; nothing where only a number would say it.
     */
    fun gone(part: Part, made: String): String =
        Names.ofFace(part, made).takeUnless { needsLetter(part, made, it) }?.let { ", $it," }.orEmpty()

    /** As [gone], the faces [made], each named only where all are named in words. */
    fun gone(part: Part, made: List<String>): String {
        val names = made.map { Names.ofFace(part, it) }
        val worded = made.zip(names).none { (face, name) -> needsLetter(part, face, name) }
        return if (worded && names.isNotEmpty()) ", ${names.joinToString()}," else ""
    }

    /** As [gone], the face [link] found, with the volume it lay on where another feature made that. */
    fun gone(part: Part, link: FaceLink): String =
        Names.onLink(part, link).takeUnless { needsLetter(part, link.made) }?.let { ", $it," }.orEmpty()

    /**
     * Whether the face [made], called [name] (its [Names.ofFace]), is said by a letter in a failure: where its name says
     * a number outside its quotes, or it is a fillet's or a chamfer's face, named at length by the faces it lies between.
     */
    internal fun needsLetter(part: Part, made: String, name: String = Names.ofFace(part, made)): Boolean {
        val face = FaceName(made)
        val blended = baseOf(face).value.removePrefix(makerOf(face).value).startsWith('[')
        return blended || name.split('"').filterIndexed { index, _ -> index % 2 == 0 }.any { words -> words.any(Char::isDigit) }
    }

    // The letters A to Z.
    private val LETTERS = ('A'..'Z').count()

    // A face a failure names by its letter.
    private val LETTERED = Regex("""\bface ([A-Z]+)\b""")
}
