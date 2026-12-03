package dittocad.desktop

import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.evaluation.FeatureOutcome
import dittocad.ui.FACE_LETTER
import dittocad.ui.Selection
import dittocad.ui.change
import dittocad.ui.failures
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

internal const val FAILURE_LETTERS_CHECK = "failure-letters"

/**
 * `failure-letters` (UX-33): a new document's box, its side pushed in past the side across from it, which fails, and
 * the move picked. What its card says names no face by a number: each face it names that has no name in words is
 * `face A` and on, and the letter is drawn on that face in the viewport.
 */
internal fun UiRun.failureLetters(): String {
    val (session, box) = boxDocument()
    val moved = step("the side pushed in past the far side") {
        val (next, id) = session.part.adding("push", FaceMoveFeature(FaceReference("${box.value}.side0"), PAST))
        session.change(next)
        id
    }
    settled(session, "the push evaluated")
    if (step("the push's outcome") { session.evaluation.outcomes[moved] } !is FeatureOutcome.Failed) {
        fail("$name: pushing a side $PAST in did not fail, so there is nothing to say")
    }
    step("picking the push") { session.view.select(Selection.Feature(moved)) }
    val said = step("what the failure says") { session.failures().first { it.feature == moved }.let { listOfNotNull(it.why, it.hint) } }
    said.firstOrNull { NUMBERED.containsMatchIn(it) }?.let { fail("$name: the failure names a face by a number: $it") }
    val letters = step("the letters the failure names faces by") { session.failures().first { it.feature == moved }.lettered }
    if (letters.isEmpty()) fail("$name: the failure letters no face: $said")
    val shown = letters.map { (letter, _) -> letter }.filter { letter ->
        settles("face $letter lettered on the model") { nodesTagged("$FACE_LETTER:$letter").isNotEmpty() }
    }
    if (shown.isEmpty()) fail("$name: no letter of ${letters.map { it.first }} is drawn on the model")
    val picture = pictured("the failure with its letters")
    val saved = File(System.getProperty(PICTURES_PROPERTY) ?: System.getProperty("java.io.tmpdir")).also { it.mkdirs() }
        .resolve("$FAILURE_LETTERS_CHECK.png")
    saved.writeBytes(checkNotNull(picture.encodeToData(EncodedImageFormat.PNG)) { "no PNG encoder" }.bytes)
    return "a side pushed in too far fails saying \"${said.first()}\"; ${shown.joinToString()} drawn on the faces: $saved"
}

private const val PAST = "-70 mm"

// A face named by a number, as only the kernel knows it.
private val NUMBERED = Regex("""\b(?:face|side|hole|region|edge)s? \d""")
