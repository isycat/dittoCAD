package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Prompt
import com.isycat.compose.ditto.Answer as PromptAnswer

/**
 * One answer to a question over the model (docs/ux-standards.md §4): Escape gives it where [escape] says, and Enter
 * where it is the [default], the main one; one that [deletes] is red.
 */
class Answer(
    val label: String,
    val escape: Boolean = false,
    val default: Boolean = false,
    val deletes: Boolean = false,
    val give: () -> Unit,
)

/** A question asked over the model, [tag] marking it: what it asks, more [about] it, and its [answers], the likely one last. */
class Question(val text: String, val tag: String, val answers: List<Answer>, val about: String = "", val icon: ImageVector? = null) {
    init {
        require(answers.count { it.escape } == 1 && answers.last().default) { "one answer is Escape's, and the last is Enter's" }
    }

    /** The answer [keys], as the keymap writes them, give: Escape's or Enter's; null for any other keys. */
    fun answerFor(keys: String): Answer? = when (keys) {
        ESCAPE -> answers.first { it.escape }
        ENTER -> answers.last()
        else -> null
    }
}

/**
 * The question [Session]'s heads-up place asks now, if it asks one: a snap's "Create link?", a joint offered where a
 * part was let go, or whether a sketch on a face uses its outline, [told] hearing what an answer has to say. Null while an interaction under way holds the place ([HeadsUp]), so keys answer only what shows.
 */
fun Session.question(told: (Notice) -> Unit = {}): Question? {
    val view = view
    val joint = view.jointOffer
    return when {
        view.holdsHeadsUp -> null
        view.deleteOffer?.takeIf { it.from === part } != null -> deleteQuestion(checkNotNull(view.deleteOffer))
        linkOffer != null -> linkQuestion()
        view.unlockOffer != null -> unlockQuestion(checkNotNull(view.unlockOffer))
        joint != null -> Question(
            Language.spoken.makeAJoint(joint.holds.word),
            JOINT_QUESTION,
            listOf(
                Answer(NOT_NOW, escape = true) { view.jointOffer = null },
                Answer(MAKE_JOINT, default = true) { acceptJointOffer() },
            ),
        )
        else -> outlineQuestion(told)
    }
}

private fun Session.linkQuestion() = Question(
    CREATE_LINK,
    LINK_QUESTION,
    LinkAnswer.entries.map { answer ->
        Answer(answer.label, escape = answer == LinkAnswer.NO, default = answer == LinkAnswer.YES) { answerLink(answer) }
    },
)

private fun Session.unlockQuestion(offer: Unlocking) = Question(
    Language.spoken.isLocked(offer.name),
    UNLOCK_QUESTION,
    listOf(
        Answer(Language.spoken.dismiss(), escape = true) { view.unlockOffer = null },
        Answer(Language.spoken.unlock(), default = true) { unlock(offer) },
    ),
    about = UNLOCK_DETAIL,
    icon = Icons.Outlined.Lock,
)

/** Whether an interaction under way holds the heads-up place, or a tool waits there for its picks. */
private val PartView.holdsHeadsUp: Boolean
    get() = listOf(
        sketch.typed,
        sketch.arming,
        pickingCurves,
        pickingFace,
        dragging,
        reaching,
        waiting,
    ).any { it != null } || sketch.placing || cut?.let { it.cutter == null } == true ||
        construct?.let { it.made == null } == true || tool?.waiting == true

/** Answers the question the front part's heads-up place asks with [keys], where they answer it; returns whether they did. */
fun Workspace.answerQuestion(keys: String): Boolean = front?.let { part ->
    part.question { notices.notify(Tab.Part(part), it) }
}?.answerFor(keys)?.let { answer ->
    answer.give()
    true
} ?: false

/** [question] over the model, its answers beneath it; the keyboard goes back to the window's own home once it is answered. */
@Composable
fun HeadsUpQuestion(question: Question, modifier: Modifier) {
    val home = LocalHome.current
    DisposableEffect(question.tag) { onDispose { home?.requestFocus() } }
    Prompt(
        question.text,
        question.answers.map { PromptAnswer(it.label, it.deletes, it.give) },
        // Escape gives the answer that changes nothing, which need not be the first one.
        modifier.testTag(question.tag).onPreviewKeyEvent { event ->
            (event.type == KeyEventType.KeyDown && event.key == Key.Escape).also { if (it) question.answers.first(Answer::escape).give() }
        },
        question.about,
        question.icon,
    )
}

/** Marks the question a handle of a locked parameter let go asks. */
const val UNLOCK_QUESTION = "unlock-question"

/** What every unlock question says under its title. */
val UNLOCK_DETAIL: String get() = Language.spoken.unlockItToChangeIt()

/** Marks the question a part let go near a matching face asks, and the question a snap asks. */
const val JOINT_QUESTION = "joint-question"
const val LINK_QUESTION = "link-question"

val MAKE_JOINT: String get() = Language.spoken.makeJoint()
val NOT_NOW: String get() = Language.spoken.notNow()
private val CREATE_LINK: String get() = Language.spoken.createLink()
private const val ESCAPE = "Escape"
private const val ENTER = "Enter"
