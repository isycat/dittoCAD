package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/**
 * One answer to a heads-up question (docs/ux-standards.md §4): [marked] is its label with the letter that answers it
 * marked by an `&` before it ("Ne&ver"), so a translation marks its own; Escape gives it where [escape] says, and
 * Enter where it is the [default], drawn filled.
 */
class Answer(val marked: String, val escape: Boolean = false, val default: Boolean = false, val give: () -> Unit) {
    /** The label as it reads, without its mark. */
    val label: String = marked.replace(MARK, "")

    /** The letter that answers it, upper case; null where its label marks none, as Cancel, which Escape gives. */
    val letter: Char? = marked.indexOf(MARK).takeIf { it >= 0 && it + 1 < marked.length }?.let { marked[it + 1].uppercaseChar() }

    /** The label with its letter underlined. */
    val underlined: AnnotatedString = underlinedMark(marked)
}

/** [marked] as it reads, the letter after its `&` underlined, as every answer's and menu row's key is shown. */
fun underlinedMark(marked: String): AnnotatedString = buildAnnotatedString {
    val at = marked.indexOf(MARK)
    if (at < 0 || at + 1 >= marked.length) {
        append(marked.replace(MARK, ""))
    } else {
        append(marked.substring(0, at))
        withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append(marked[at + 1]) }
        append(marked.substring(at + 2))
    }
}

/** A question asked at the heads-up place, [tag] marking it, with [answers] in a row beneath, each by its own letter. */
class Question(val text: String, val tag: String, val answers: List<Answer>, val detail: (@Composable () -> Unit)? = null) {
    init {
        val letters = answers.mapNotNull { it.letter }
        require(letters.size == letters.toSet().size) { "two answers to \"$text\" share a letter: $letters" }
        require(answers.count { it.escape } <= 1 && answers.count { it.default } <= 1) { "one answer at most for Escape and Enter" }
    }

    /** The answer [keys], as the keymap writes them, give: its letter alone, Escape or Enter; null for any other keys. */
    fun answerFor(keys: String): Answer? = when (keys) {
        ESCAPE -> answers.firstOrNull { it.escape }
        ENTER -> answers.firstOrNull { it.default }
        else -> keys.singleOrNull()?.let { key -> answers.firstOrNull { it.letter == key } }
    }
}

/**
 * The question [Session]'s heads-up place asks now, if it asks one: a snap's "Create link?", a joint offered where a
 * part was let go, or whether a sketch on a face uses its outline, [told] hearing what an answer has to say. Null while an interaction under way holds the place ([HeadsUp]), so keys answer only what shows.
 */
fun Session.question(told: (Notice) -> Unit = {}): Question? {
    val view = view
    val busy = view.sketch.typed != null || view.sketch.placing || view.sketch.arming != null || view.pickingCurves != null ||
        view.pickingFace != null || view.dragging != null || view.reaching != null || view.cut?.let { it.cutter == null } == true ||
        view.construct?.let { it.made == null } == true || view.waiting != null
    val joint = view.jointOffer
    return when {
        busy -> null
        view.deleteOffer?.takeIf { it.from === part } != null -> deleteQuestion(checkNotNull(view.deleteOffer))
        linkOffer != null -> Question(
            CREATE_LINK,
            LINK_QUESTION,
            LinkAnswer.entries.map { answer ->
                Answer(answer.marked, escape = answer == LinkAnswer.NO, default = answer == LinkAnswer.YES) { answerLink(answer) }
            },
        )
        view.unlockOffer != null -> checkNotNull(view.unlockOffer).let { offer ->
            Question(
                Language.spoken.isLocked(offer.name),
                UNLOCK_QUESTION,
                listOf(
                    Answer(UNLOCK_MARKED, default = true) { unlock(offer) },
                    Answer(DISMISS_MARKED, escape = true) { view.unlockOffer = null },
                ),
                detail = { LockedDetail() },
            )
        }
        joint != null -> Question(
            Language.spoken.makeAJoint(joint.holds.word),
            JOINT_QUESTION,
            listOf(
                Answer(MAKE_JOINT_MARKED, default = true) { acceptJointOffer() },
                Answer(NOT_NOW_MARKED, escape = true) { view.jointOffer = null },
            ),
        )
        else -> outlineQuestion(told)
    }
}

/** Answers the question the front part's heads-up place asks with [keys], where they answer it; returns whether they did. */
fun Workspace.answerQuestion(keys: String): Boolean = front?.let { part ->
    part.question { notices.notify(Tab.Part(part), it) }
}?.answerFor(keys)?.let { answer ->
    answer.give()
    true
} ?: false

/** [question] in the accent colour, large, with its answers beneath, each its letter underlined and the default filled. */
@Composable
fun HeadsUpQuestion(question: Question, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    FloatingSurface(modifier.testTag(question.tag)) {
        // Room round it and between its lines, the answers spaced apart, as every floating card has (owner, 2026-11-19).
        Column(
            Modifier.padding(horizontal = QUESTION_PADDING_X, vertical = QUESTION_PADDING_Y),
            verticalArrangement = Arrangement.spacedBy(QUESTION_GAP),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(question.text, style = MaterialTheme.typography.headlineMedium, color = colors.primary)
            question.detail?.invoke()
            Row(horizontalArrangement = Arrangement.spacedBy(ANSWER_GAP), verticalAlignment = Alignment.CenterVertically) {
                question.answers.forEach { answer ->
                    val tagged = Modifier.testTag(answer.label).pointerTarget()
                    if (answer.default) {
                        Button(onClick = answer.give, modifier = tagged) { Text(answer.underlined) }
                    } else {
                        TextButton(onClick = answer.give, modifier = tagged) { Text(answer.underlined) }
                    }
                }
            }
        }
    }
}

/** Marks the question a handle of a locked parameter let go asks, and its answers, each marked by its letter. */
const val UNLOCK_QUESTION = "unlock-question"
const val UNLOCK_MARKED = "&Unlock"
const val DISMISS_MARKED = "&Dismiss"

/** What every unlock question says under its title. */
val UNLOCK_DETAIL: String get() = Language.spoken.unlockItToChangeIt()

/** Under the unlock question: the closed lock, and what unlocking does. */
@Composable
private fun LockedDetail() {
    Row(horizontalArrangement = Arrangement.spacedBy(DETAIL_GAP), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Lock, null, Modifier.size(DETAIL_ICON), tint = MaterialTheme.colorScheme.onSurface)
        Text(
            UNLOCK_DETAIL,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Marks the question a part let go near a matching face asks, and the question a snap asks. */
const val JOINT_QUESTION = "joint-question"
const val LINK_QUESTION = "link-question"

val MAKE_JOINT: String get() = Language.spoken.makeJoint()
val NOT_NOW: String get() = Language.spoken.notNow()
private val MAKE_JOINT_MARKED: String get() = Language.spoken.makeJoint2()
private val NOT_NOW_MARKED: String get() = Language.spoken.notNow2()
private val CREATE_LINK: String get() = Language.spoken.createLink()
private val QUESTION_PADDING_X = 24.dp
private val QUESTION_PADDING_Y = 16.dp
private val QUESTION_GAP = 12.dp
private val ANSWER_GAP = 8.dp
private val DETAIL_GAP = 8.dp
private val DETAIL_ICON = 18.dp
private const val MARK = "&"
private val ESCAPE: String get() = Language.spoken.escape()
private val ENTER: String get() = Language.spoken.enter()
