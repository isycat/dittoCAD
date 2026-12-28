package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.code.kotlin.KotlinScripts
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.nearFillets
import dittocad.model.evaluation.sourceOf
import dittocad.model.evaluation.withFilletsMade
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** An edge of volume [body] of [part] that a file rounds with free-form [faces], up to [deviation] millimetres off a true fillet. */
class RoundedEdge(val part: PartId, val body: String, val faces: Set<FaceName>, val deviation: Double)

/** A [document] with rounded edges made Fillets, and how many of those asked for are [left] as they were. */
class RoundedEdgesMade(val document: Document, val left: Int)

/**
 * The [edges] of a file just opened that are nearly Fillets, off by more than the project's precision, and how a document
 * has them made Fillets ([made]), worked out away from the window. Asked about once for them all
 * ([Session.nearFillets]) and never kept in the document: left, or the document closed, they are the faces they are.
 */
class NearFillets(val edges: List<RoundedEdge>, private val made: (Document) -> RoundedEdgesMade) {
    init {
        require(edges.isNotEmpty()) { "nothing to ask about" }
    }

    /** Whether they are being made Fillets, as asked. */
    var making: Boolean by mutableStateOf(false)
        private set

    /** Whether they were made of a document changed since, or being changed: to be made again once it is free. */
    internal var again: Boolean by mutableStateOf(false)
        private set

    /** What the user is asked: how many edges, and how far off the furthest is, never said to be less than it is. */
    val question: String
        get() {
            val off = Units.shown.length(toOneDigitUp(edges.maxOf { it.deviation }))
            return if (edges.size == 1) {
                Language.spoken.oneRoundedEdgeIsOff(length = off)
            } else {
                Language.spoken.roundedEdgesAreOff(count = edges.size.toString(), length = off)
            }
        }

    /**
     * Makes them Fillets in [session], one step to undo; asked no more. The window goes on meanwhile. What cannot be made
     * one stays as it was, and [tell] is told so.
     */
    fun make(session: Session, tell: (String) -> Unit) {
        val document = session.document
        making = true
        again = false
        session.evaluations.runOpeningBehind({ ended { made(document) } }) { result ->
            making = false
            val done = result.getOrThrow()
            if (session.document !== document || !session.answersFree) {
                making = true
                again = true
                return@runOpeningBehind
            }
            session.nearFillets = null
            session.changeDocument(done.document)
            if (done.left > 0) tell(saidLeft(done.left))
        }
    }

    private fun saidLeft(left: Int): String = if (edges.size == 1) {
        Language.spoken.oneRoundedEdgeLeft()
    } else {
        Language.spoken.roundedEdgesLeft(all = edges.size.toString(), count = left.toString())
    }

    /** Picks those of their faces still there in [session], in each copy of their part, which highlights them; the question stands. */
    fun highlight(session: Session) {
        val copies = session.document.parts.groupBy({ session.document.sourceOf(it.id) }, { it.id })
        val faces = edges.groupBy { it.part to it.body }.flatMap { (at, rounded) ->
            val names = rounded.flatMapTo(HashSet()) { it.faces }
            copies[at.first].orEmpty().flatMap { part ->
                session.view.shown.facesOf(session.drawnId(part, at.second)).filter { it.name in names }
            }
        }
        session.view.select(if (faces.isEmpty()) Selection.Empty else Selection.Faces(faces))
    }
}

/** Whether an answer that picks or changes the document can be given: an open tool, or a drag, does so itself till it is done. */
private val Session.answersFree: Boolean get() = openTool() == null && loading == null && !gesturing

/**
 * Looks, behind the window, for the edges of this document, just opened from a file, that are nearly Fillets, and asks
 * about them where there are any. [read] holds the file's solids as it was read. Where nothing runs beside the window, as
 * in the browser yet, nothing is looked for: trying each edge takes the kernel up to half a minute on a large file.
 */
internal fun Session.askAboutNearFillets(read: Evaluator?) {
    if (!evaluations.hasBesides) return
    val opened = document
    // Its own evaluator and script language: the engine works with the session's meanwhile.
    val solids = Evaluator(scripts = KotlinScripts())
    read?.lendFiles(solids, opened)
    evaluations.runOpeningBehind({ opened.nearFillets(solids) }) { found ->
        if (found.isEmpty()) return@runOpeningBehind
        val edges = found.map { RoundedEdge(it.part, it.body.value, it.faces.toSet(), it.off) }
        nearFillets = NearFillets(edges) { document ->
            val made = document.withFilletsMade(found, solids)
            RoundedEdgesMade(made.document, made.left)
        }
    }
}

/** The id the scene draws [part]'s volume [body] under: its own in the part being edited, else [placedAmongOthers]'. */
private fun Session.drawnId(part: PartId, body: String): String = if (part == seenAs) body else "$OTHER_PART${part.value}$PART_MARK$body"

/** [length] to one significant digit, up where it is not one: how far off "up to" may say. */
internal fun toOneDigitUp(length: Double): Double {
    if (length <= 0.0) return 0.0
    val digit = 10.0.pow(floor(log10(length)))
    return ceil(length / digit - WHOLE) * digit
}

/**
 * What [session]'s tab has to tell, over its model: its notice ([NoticeBanner]) and, under it, the question whether the
 * edges nearly Fillets become them ([NearFillets]), each standing without the other.
 */
@Composable
fun PartNotices(workspace: Workspace, session: Session, modifier: Modifier = Modifier) {
    Column(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        NoticeBanner(workspace, Tab.Part(session))
        NearFilletsNotice(workspace, session)
    }
}

/** The question of [session]'s [NearFillets] as a floating notice, its answers links; it waits, and nothing waits for it. */
@Composable
private fun NearFilletsNotice(workspace: Workspace, session: Session) {
    val asked = session.nearFillets ?: return
    val one = asked.edges.size == 1
    val free = session.answersFree
    val make = { asked.make(session) { left -> workspace.notices.notify(Tab.Part(session), Notice(left, failed = false)) } }
    LaunchedEffect(asked, free, asked.again) { if (free && asked.again) make() }
    val answers = listOf(
        NoticeAction(if (one) Language.spoken.makeItAFillet() else Language.spoken.makeThemFillets(), free, make),
        NoticeAction(if (one) Language.spoken.highlightIt() else Language.spoken.highlightThem(), free) { asked.highlight(session) },
        NoticeAction(if (one) Language.spoken.leaveIt() else Language.spoken.leaveThem()) { session.nearFillets = null },
    )
    val said = if (asked.making) Language.spoken.makingFillets() else asked.question
    SeeThroughSurface(Modifier.widthIn(max = QUESTION_WIDTH).testTag(NEAR_FILLETS)) {
        NoticeLine(said, failed = false, answers.takeUnless { asked.making }.orEmpty(), Modifier.padding(start = 12.dp, end = 8.dp))
    }
}

/** Marks the question whether edges nearly Fillets become them. */
const val NEAR_FILLETS = "near-fillets"

private val QUESTION_WIDTH = 860.dp

/** What a quotient may stand over a whole number and still be it: a double's error. */
private const val WHOLE = 1e-9
