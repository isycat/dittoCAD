package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.LocalQuestions
import com.isycat.compose.ditto.Prompt
import com.isycat.compose.ditto.Questions
import dittocad.model.document.LockedThing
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
 * Every question [Session] has unanswered: a delete's "these build on it", a snap's "Create link?", a locked parameter's
 * unlock, a joint offered where a part was let go, or whether a sketch on a face uses its outline, [told] hearing what
 * an answer has to say. Which of them shows is for the view's shared [Questions] to say ([AskedQuestions]).
 */
fun Session.questions(told: (Notice) -> Unit = {}): List<Question> {
    val view = view
    val joint = view.jointOffer
    return listOfNotNull(
        view.deleteOffer?.takeIf { it.from === part }?.let(::deleteQuestion),
        linkOffer?.let { linkQuestion() },
        view.unlockOffer?.let(::unlockQuestion),
        joint?.let {
            Question(
                Language.spoken.makeAJoint(it.holds.word),
                JOINT_QUESTION,
                listOf(
                    Answer(NOT_NOW, escape = true) { view.jointOffer = null },
                    Answer(MAKE_JOINT, default = true) { acceptJointOffer() },
                ),
            )
        },
        outlineQuestion(told),
    )
}

/** The question [Session] asks, where it asks one and no interaction under way holds the heads-up place. */
fun Session.question(told: (Notice) -> Unit = {}): Question? = if (view.holdsHeadsUp) null else questions(told).firstOrNull()

private fun Session.linkQuestion() = Question(
    CREATE_LINK,
    LINK_QUESTION,
    LinkAnswer.entries.map { answer ->
        Answer(answer.label, escape = answer == LinkAnswer.NO, default = answer == LinkAnswer.YES) { answerLink(answer) }
    },
)

private fun Session.unlockQuestion(offer: Unlocking) = Question(
    if ((offer as? Unlocking.OfThing)?.thing is LockedThing.OfContents) {
        Language.spoken.contentsAreLocked(offer.name)
    } else {
        Language.spoken.isLocked(offer.name)
    },
    UNLOCK_QUESTION,
    listOf(
        Answer(Language.spoken.dismiss(), escape = true) { view.unlockOffer = null },
        Answer(Language.spoken.unlock(), default = true) { unlock(offer) },
    ),
    about = if (offer is Unlocking.OfDimension) Language.spoken.unlockInSketch() else UNLOCK_DETAIL,
    icon = Icons.Outlined.Lock,
)

/** Whether an interaction under way holds the heads-up place, or a tool waits there for its picks. */
internal val PartView.holdsHeadsUp: Boolean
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

/**
 * Answers the question that shows in the front part's heads-up place with [keys], where they answer it, for keys that
 * reach the window rather than the question itself; returns whether they did. A question no view has taken up yet is
 * answered as it is asked.
 */
fun Workspace.answerQuestion(keys: String): Boolean {
    val part = front ?: return false
    val shared = part.view.sharedQuestions?.takeIf { it.stands }
    val answer = if (shared != null) {
        when (keys) {
            ESCAPE -> shared.standing?.let { it::dismiss }
            ENTER -> shared.standing?.let { it::accept }
            else -> null
        }
    } else {
        part.question { notices.notify(Tab.Part(part), it) }?.answerFor(keys)?.give
    }
    answer?.invoke()
    return answer != null
}

/**
 * Every one of [session]'s [questions], asked of the view's shared [Questions], which show one at a time, the first asked
 * first. An interaction under way holds them all back, each keeping its place in line.
 */
@Composable
internal fun AskedQuestions(session: Session, modifier: Modifier, told: (Notice) -> Unit) {
    val view = session.view
    val shared = LocalQuestions.current
    val held by remember(view) { derivedStateOf { view.holdsHeadsUp || view.partDragSays != null } }
    // Before the questions, so none shows for a frame of the interaction that holds them.
    if (shared != null && shared.held != held) shared.held = held
    DisposableEffect(view, shared) {
        view.sharedQuestions = shared
        onDispose { if (view.sharedQuestions === shared) view.sharedQuestions = null }
    }
    session.questions(told).forEach { question -> key(question.tag) { HeadsUpQuestion(question, modifier) } }
}

/**
 * [question] over the model, its answers beneath it, asked of the view's shared [Questions], which give Enter and Escape
 * their answers; the keyboard goes back to the window's own home once it is answered.
 */
@Composable
fun HeadsUpQuestion(question: Question, modifier: Modifier) {
    val home = LocalHome.current
    DisposableEffect(question.tag) { onDispose { home?.requestFocus() } }
    Prompt(
        question.text,
        // Escape gives the answer that changes nothing, which need not be the first one.
        question.answers.map { PromptAnswer(it.label, it.deletes, escapes = it.escape, onClick = it.give) },
        modifier.testTag(question.tag),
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
