package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PriorityHigh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Action
import com.isycat.compose.ditto.ActionRow
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.Tooltip
import com.isycat.compose.ditto.floating
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.SnapLink
import dittocad.model.evaluation.FaceLetters
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.TangentEdges
import dittocad.model.evaluation.makerOf
import dittocad.viewport.Camera
import kotlin.math.roundToInt
import com.isycat.compose.ditto.Text as SharedText

/**
 * One thing that went wrong, however it came about (a feature that failed, an edit refused, a sketch over-constrained):
 * [what] failed, [why] where that is known, [faces] and points [at] where it is on the model, a [hint] of what may
 * help where only words can say it, and [fixes] to click; [fault] where a fault of dittoCAD's own stopped it, which its
 * card offers to report. Every failure is shown this one way (owner brief: failures explained in the viewport).
 */
data class Failure(
    val what: String,
    val why: String?,
    val faces: Set<FaceName> = emptySet(),
    val at: List<Vec3> = emptyList(),
    val hint: String? = null,
    val fixes: List<Fix> = emptyList(),
    val feature: FeatureId? = null,
    val pressing: Boolean = false,
    val fault: Boolean = false,
    /** Only paused, waiting on a face gone ([isPaused]): its card is a warning, not a failure (regression case 693). */
    val paused: Boolean = false,
    /** The faces its words name by a letter, `face A`, each by its letter: shown on the face itself (UX-33). */
    val lettered: List<Pair<String, FaceName>> = emptyList(),
)

/**
 * A change that may mend a failure, by its [label], and what it does; its [role] says where its card shows it: the first
 * of the fixes proper as the card's main button, the others beside it, and editing, suppressing or deleting what failed
 * as small icons by the card's title.
 */
class Fix(
    val label: String,
    val role: FixRole = FixRole.FIX,
    /** What its button says instead while the fix it started works aside; null while it does not. */
    val working: () -> String? = { null },
    val apply: () -> Unit,
) {
    override fun toString() = label
}

/** What a [Fix] is: a change that mends what failed, or one of the actions any feature has. */
enum class FixRole(val icon: ImageVector?) {
    FIX(null),
    EDIT(Icons.Outlined.Edit),
    SUPPRESS(Icons.Outlined.Block),
    DELETE(Icons.Outlined.Delete),
}

/**
 * Every failure of the part being edited, those that ask to be answered first: an edit just refused, a constraint just
 * added that over-constrains its sketch, an evaluation a fault stopped; then each problem evaluating the part found;
 * and, with the document looked at whole, each joint that cannot hold.
 */
fun Session.failures(): List<Failure> =
    listOfNotNull(view.refused?.let { refusedFailure(it) }, letGoFailure(), conflictFailure(), stopping?.let { failureOf(it) }) +
        failedProblems().map { failureOf(it) } + jointFailures()

/** The faces the part's failures name: those a failing operation was working on. */
fun Session.failedFaces(): Set<FaceName> = failing.flatMap { it.faces }.toSet()

/**
 * [problem], one evaluating part [of] found, as a failure: the feature or parameter it is in, why, and, where [fixing],
 * what may mend it in the part being edited.
 */
fun Session.failureOf(found: Problem, of: Part = part, fixing: Boolean = true): Failure {
    // Every face it names by the name a user knows, whichever check found it.
    val problem = Names.inProblem(of, found)
    val feature = of.featureOrNull(problem.feature)
    val paused = of === part && isPaused(problem)
    val what = when {
        feature != null && paused -> Language.spoken.isPaused(feature.name)
        // Made, but what it made has a problem: it did not fail, so its card does not say it did.
        feature != null && of === part && evaluation.outcomes[feature.id] is FeatureOutcome.Done -> Language.spoken.problemIn(feature.name)
        feature != null -> "${feature.name} failed"
        problem.parameter != null -> Language.spoken.parameterHasNoValue(problem.parameter!!)
        else -> Language.spoken.thePartFailed()
    }
    val place = placeOf(problem, of)
    // A sketch whose constraints cannot all hold names them, and offers to open it or to delete each.
    val conflicted = conflictedSketchOf(problem).takeIf { of === part }
    return Failure(
        what,
        conflicted?.let(::conflictWhy) ?: Units.written(problem.said),
        place.faces,
        place.at,
        hintFor(problem, feature),
        if (fixing) conflicted?.let(::conflictFixes).orEmpty() + fixesOf(problem) else emptyList(),
        problem.feature,
        fault = problem.fault != null,
        paused = paused,
        lettered = FaceLetters.letteredFaces(problem),
    )
}

/**
 * Where [problem], one of part [of], is on the model: the faces it names and the points it names on the part, else, in
 * the part being edited, where the element it is about is at work ([workOf]); nowhere for one about no element there.
 * A point off the part (Wabeco: a fillet too large refused where its round would reach, far past the Plateau) is not.
 */
private fun Session.placeOf(problem: Problem, of: Part = part): Work {
    if (of !== part) return Work(problem.faces.toSet(), problem.at)
    val on = problem.at.filter(::onThePart)
    if (problem.faces.isNotEmpty() || on.isNotEmpty()) return Work(problem.faces.toSet(), on)
    return part.featureOrNull(problem.feature)?.let(::workOf) ?: Work(at = problem.at)
}

/** Whether [point] is within the box of what the part being edited draws. */
private fun Session.onThePart(point: Vec3): Boolean =
    view.shown.bodies.any { !ofAnotherPart(it.id) && it.bounds.contains(point, Tolerance.DEFAULT.linear) }

/**
 * What [feature]'s row says failed: why it failed, or why the first problem found in what it made is one, though it
 * was made (a volume a check found unsound).
 */
internal fun Session.rowProblem(feature: Feature): String? =
    (evaluation.outcomes[feature.id] as? FeatureOutcome.Failed)?.let { Units.written(it.problem.said) }
        ?: problemsOf(feature.id).firstOrNull()?.let { failureOf(it, fixing = false).why }

/** What [element]'s row says failed within it: the first of what it holds that did, named before what it says. */
internal fun Session.rowProblem(element: ElementId): String? {
    if (evaluation.problems.isEmpty()) return null
    val inside = part.within(element)
    return failedProblems().firstNotNullOfOrNull { problem ->
        part.featureOrNull(problem.feature)?.takeIf {
            it.element in inside
        }?.let { "${it.name}: ${failureOf(problem, fixing = false).why}" }
    }
}

/**
 * What may mend [problem], the likeliest first: bring back what made the faces it reads, or pick faces in place of
 * those gone with what made them; move or turn a face as far as it goes, or size a blend as large as fits; take in the
 * tangent edges; edit the parameter it reads. Then what any feature offers: edit, suppress or delete it. Editing opens
 * it with the value it is made around ready to type over, so no fix only changes that value; undo is the title bar's.
 */
private fun Session.fixesOf(problem: Problem): List<Fix> {
    val feature = part.featureOrNull(problem.feature)
    val parameter = problem.parameter?.let { name -> Fix("Edit $name") { goToParameter(name) } }
    if (feature == null) return listOfNotNull(parameter)
    // A face it reads gone with the feature that made it suppressed comes back with that feature.
    val makers = feature.definition.facesRead.map { makerOf(FaceName(it.value)) }.distinct()
        .mapNotNull { part.featureOrNull(it) }.filter { it.suppressed }
    val restore = makers.map { maker -> Fix(Language.spoken.applyAgain(maker.name)) { update(maker.id) { it.copy(suppressed = false) } } }
    // Every one opens in full, its picks and values there to change (report 637), the value it is made around open to
    // type over.
    val edit = Fix("Edit ${feature.name}", FixRole.EDIT) { openFeatureEditor(feature.id) }
    val suppress = Fix("Suppress ${feature.name}", FixRole.SUPPRESS) { update(feature.id) { it.copy(suppressed = true) } }
    val delete = Fix("Delete ${feature.name}", FixRole.DELETE) { delete(feature.id) }
    val farthest = farthestMoveFix(feature) ?: farthestTurnFix(feature) ?: largestBlendFix(feature)
    // A blend of edges picked alone may end where the edge it runs on into smoothly starts: naming those too mends it,
    // each edge added as a pick of it adds it, in one edit.
    val tangent = (feature.definition as? BlendFeature)?.takeIf { it.edgesNamed.isNotEmpty() }?.let { blend ->
        TangentEdges.of(part, evaluation, feature, blend).takeIf { it.isNotEmpty() }?.let { more ->
            Fix(ADD_TANGENT) { update(feature.id) { it.copy(definition = blend.copy(edges = blend.edges + more)) } }
        }
    }
    // Each once, however many of what it reads are gone (report 588).
    return (restore + replaceFaceFixes(feature) + listOfNotNull(farthest, tangent, parameter, edit, suppress, delete))
        .distinctBy { it.label }
}

/** The fix that adds to a blend the edges its edges run on into smoothly, each named. */
val ADD_TANGENT: String get() = Language.spoken.addTheTangentEdges()

/** Refuses an edit the model cannot take: [problem] says why, until the next pick. */
fun Session.refuse(problem: Problem) {
    view.refused = problem
}

/** An edit the model refused and so was not kept: what it was, why, and where, said until the next pick. */
private fun Session.refusedFailure(refused: Problem): Failure {
    // Its faces named as a user calls them, those with no name in words by a letter shown on the face.
    val problem = Names.inProblem(part, refused)
    val place = placeOf(problem)
    return Failure(
        Language.spoken.thatWasNotDone(),
        Units.written(problem.said),
        place.faces,
        place.at,
        hintFor(problem, part.featureOrNull(problem.feature)),
        listOfNotNull(Fix(Language.spoken.dismiss()) { view.refused = null }),
        problem.feature,
        pressing = true,
        lettered = FaceLetters.letteredFaces(problem),
    )
}

/** The links made by snapping an edit just let go: what each held, the place it followed, and a way to keep them. */
private fun Session.letGoFailure(): Failure? {
    val links = view.letGo.takeIf { it.isNotEmpty() } ?: return null
    return Failure(
        if (links.size == 1) Language.spoken.aLinkWasLetGo() else Language.spoken.linksWereLetGo(links.size),
        links.joinToString("; ") { Language.spoken.noLongerFollows(heldBy(it), describe(it)) },
        fixes = listOf(
            Fix(
                if (links.size ==
                    1
                ) {
                    Language.spoken.keepTheLink()
                } else {
                    Language.spoken.keepTheLinks()
                },
            ) { keepLinks(links) },
            Fix(Language.spoken.dismiss()) { view.letGo = emptyList() },
        ),
        pressing = true,
    )
}

/** What [link] held, as the list names it: the numbers it set, and whose they are. */
private fun Session.heldBy(link: SnapLink): String {
    val whose = when (val owner = link.handle.of) {
        is HandleOwner.Feature -> document.partsById[link.handle.part]?.featureOrNull(owner.feature)?.name
        is HandleOwner.Element -> document.partsById[link.handle.part]?.elementsById?.get(owner.element)?.name
        is HandleOwner.Face -> document.partsById[link.handle.part]?.let { Names.ofFace(it, owner.face.value) }
        HandleOwner.Part -> document.partsById[link.handle.part]?.name
    }.orEmpty()
    return "$whose's ${link.handle.names.joinToString(", ") { it.lowercase() }}"
}

/** The constraint just added to the open sketch, where it over-constrains it: what it cannot hold with, and the ways out. */
private fun Session.conflictFailure(): Failure? {
    val feature = view.sketch.feature ?: return null
    val sketch = sketchOf(this, feature) ?: return null
    val solved = evaluation.sketches[feature] ?: return null
    val added = view.sketch.added?.takeIf { it in solved.conflicting } ?: return null
    val others = (solved.conflicting - added).sorted()
    val names = SketchNames(sketch, solved)
    val with = others.mapNotNull { index -> sketch.constraints.getOrNull(index)?.let { "${index + 1}. ${names.constraint(it)}" } }
    val settle = { change: (Int) -> Boolean ->
        editSketch(feature) { it.copy(constraints = it.constraints.filterIndexed { index, _ -> !change(index) }) }
        view.sketch.added = null
    }
    return Failure(
        Language.spoken.thisConstraintOverConstrainsTheSketch(),
        "It cannot hold together with: ${with.joinToString("; ")}",
        fixes = listOf(
            Fix(Language.spoken.deleteThose()) { settle { it in others } },
            Fix(Language.spoken.keepTheConflict()) { view.sketch.added = null },
            Fix(Language.spoken.cancel()) { settle { it == added } },
        ),
        feature = feature,
        pressing = true,
    )
}

/** Marks each place a failure is drawn on the model, its card, and each of its fixes by its label. */
const val FAILURE_MARKER = "failure-marker"
const val FAILURE_CARD = "failure-card"

/**
 * Every failure on the model: its faces lit in the error colour (by the viewport), a marker where it is, at its points
 * or among its faces, and the card of each that asks to be answered beside its marker, kept inside the view and clear of
 * the marker; one with nowhere on the model has its card at the top of the viewport. Any other failure is said once,
 * where its feature is, on its row and in the inspector, never by a card over the model too (regression case 587). A
 * marker's click picks its feature.
 */
@Composable
fun FailureOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    SideEffect { PanelWork.seen("FailureOverlay") }
    // Where on the model each failure is, worked out again only where the failures or what they lie on changed, never
    // for a pick; where that shows, worked out as it is laid out, so a turn of the view lays the markers out again and
    // composes nothing.
    val failures by remember(session) { derivedStateOf { session.failing.map { failure -> failure to anchorOf(session, failure) } } }
    // The faces each failure whose card shows names by a letter, each where it is on the model, its letter on it.
    val letters by remember(session) { derivedStateOf { session.failing.map { lettersShown(session, it) } } }
    // Laid out as composed: a drag that changes the failures between composing and laying out (regression case 593, "Index 1
    // out of bounds" dragging a hole's radius past the block's edge) must never place what was not composed.
    val anchored = failures
    val tagged = letters.takeIf { it.size == anchored.size } ?: anchored.map { emptyList() }
    if (anchored.isEmpty()) return
    val carded = anchored.map { (failure, _) -> failure.pressing }
    Layout(
        content = {
            anchored.forEachIndexed { index, (failure, anchor) ->
                if (anchor != null) Marker(session, failure)
                if (carded[index]) FailureCard(failure)
                tagged[index].forEach { (letter, _) -> FaceLetter(letter) }
            }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val seen = camera()
        val placeables = measurables.map { it.measure(loose) }
        // Placed in the order composed, a marker then its card, with no list of places made: a turning frame lays out
        // every failure of a large file (motor encoder, a face picked: about 37 KB a frame, BenchFrameProbe 2026-11-17).
        layout(constraints.maxWidth, constraints.maxHeight) {
            var top = CARD_TOP.roundToPx()
            var next = 0
            anchored.forEachIndexed { index, (_, anchor) ->
                val at = anchor?.let { seen.project(it, width, height)?.pixel ?: OFF_VIEW }
                if (at != null) {
                    val marker = placeables[next++]
                    marker.place(IntOffset((at.x - marker.width / 2.0).roundToInt(), (at.y - marker.height / 2.0).roundToInt()))
                }
                if (carded[index]) {
                    val card = placeables[next++]
                    if (at != null) {
                        card.place(
                            besideMarker(at, card.width to card.height, constraints.maxWidth to constraints.maxHeight, MARKER.roundToPx()),
                        )
                    } else {
                        card.place((constraints.maxWidth - card.width) / 2, top)
                        top += card.height + CARD_GAP.roundToPx()
                    }
                }
                tagged[index].forEach { (_, middle) ->
                    val tag = placeables[next++]
                    val on = seen.project(middle, width, height)?.pixel ?: OFF_VIEW
                    // On the face the marker stands on, beside the marker, never under it.
                    val aside = if (middle == anchor) MARKER.roundToPx() / 2 + LETTER_GAP.roundToPx() + tag.width / 2 else 0
                    tag.place(IntOffset((on.x + aside - tag.width / 2.0).roundToInt(), (on.y - tag.height / 2.0).roundToInt()))
                }
            }
        }
    }
}

/**
 * Where a card [size] goes beside its marker at [at], in a view [within] in size: right of the marker, else left of it
 * where the right has no room, never over it, and wholly in the view.
 */
internal fun besideMarker(at: Vec2, size: Pair<Int, Int>, within: Pair<Int, Int>, marker: Int): IntOffset {
    val (width, height) = size
    val right = (at.x + marker).roundToInt()
    val x = if (right + width <= within.first) right else (at.x - marker - width).roundToInt()
    val y = (at.y - marker).roundToInt()
    return IntOffset(x.coerceIn(0, maxOf(0, within.first - width)), y.coerceIn(0, maxOf(0, within.second - height)))
}

/**
 * Each face [failure] names by a letter, where its card shows (over the model, or in the inspector with its element
 * picked): the letter, and the middle of the face as the scene draws it; none for a face not drawn.
 */
private fun lettersShown(session: Session, failure: Failure): List<Pair<String, Vec3>> {
    if (failure.lettered.isEmpty()) return emptyList()
    val picked = failure.feature?.let { session.view.selection == Selection.Feature(it) } == true
    if (!failure.pressing && !picked) return emptyList()
    val drawn = session.view.shown.faces.filter { !ofAnotherPart(it.body) }.groupBy { it.name }
    return failure.lettered.mapNotNull { (letter, face) -> drawn[face]?.firstOrNull()?.let { letter to faceMiddle(it) } }
}

/** A face's letter, as a failure's words name it ([Failure.lettered]), on the face: the error's colour, as its marker. */
@Composable
private fun FaceLetter(letter: String) = Surface(
    shape = RoundedCornerShape(4.dp),
    color = MaterialTheme.colorScheme.error,
    modifier = Modifier.testTag("$FACE_LETTER:$letter"),
) {
    Text(
        letter,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onError,
        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/** Marks a face's letter on the model, as a failure names it: `face-letter:A`. */
const val FACE_LETTER = "face-letter"

/** Where on the model [failure] is: its first point, else the middle of the first of its faces the scene draws. */
private fun anchorOf(session: Session, failure: Failure): Vec3? =
    failure.at.firstOrNull() ?: session.view.shown.faces.firstOrNull { !ofAnotherPart(it.body) && it.name in failure.faces }
        ?.let(::faceMiddle)

// Hovered, it says the failure in full; clicked, it picks what failed, whose inspector shows its card.
@Composable
private fun Marker(session: Session, failure: Failure) = Tooltip(failure.said()) {
    Surface(
        onClick = { failure.feature?.let { session.view.select(Selection.Feature(it)) } },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.size(MARKER).testTag(FAILURE_MARKER),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.PriorityHigh, failure.what, Modifier.size(MARKER_ICON), tint = MaterialTheme.colorScheme.onError)
        }
    }
}

/**
 * [failure] said, as compact as it reads: what failed, why, where known, and what may help where it says more than why;
 * then its fixes as buttons, the likeliest first and filled; then editing, suppressing or deleting what failed. Over the
 * model it floats, as a card; in a panel, [inline], it stands on a ground of the error's colour. Where the panel offers
 * its feature's actions already, [actions] false leaves them off the card, so nothing is offered twice.
 */
@Composable
fun FailureCard(failure: Failure, modifier: Modifier = Modifier, inline: Boolean = false, actions: Boolean = true) {
    if (inline) {
        val ground = failureColour(failure).copy(alpha = INLINE_GROUND)
        FailureWords(
            failure,
            actions,
            inline = true,
            modifier = modifier.fillMaxWidth().testTag(FAILURE_CARD).background(ground, MaterialTheme.shapes.medium).padding(10.dp),
        )
    } else {
        FailureWords(
            failure,
            actions,
            inline = false,
            modifier.width(CARD_WIDTH).floating(Floating.Panel).testTag(FAILURE_CARD).padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun failureColour(failure: Failure): Color = if (failure.paused) WarningColour else MaterialTheme.colorScheme.error

@Composable
private fun FailureWords(failure: Failure, actions: Boolean, inline: Boolean, modifier: Modifier) {
    // A fault of dittoCAD's own is reported in a click, the window and the document as they are with it.
    val report = LocalReportFault.current?.takeIf { failure.fault }?.let { Fix(REPORT_IT) { it() } }
    val (fixes, featureActions) = (listOfNotNull(report) + failure.fixes).partition { it.role == FixRole.FIX }
    Column(modifier, Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(MARKER_ICON), tint = failureColour(failure))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SharedText(failure.what, style = Ditto.type.body.copy(fontWeight = FontWeight.SemiBold), lines = Int.MAX_VALUE)
                failure.why?.replaceFirstChar(Char::uppercase)?.let {
                    if (inline) Text(it, style = Ditto.type.body, color = Ditto.colors.onSurfaceVariant) else Caption(it)
                }
                // What may help, where it is not what the reason says already (report 588).
                failure.hint?.takeUnless { hint -> failure.why?.let { sameWords(it, hint) } == true }?.let {
                    Caption(Language.spoken.pickerTryHint(FailureWords.said(it)))
                }
            }
        }
        if (fixes.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth(),
                Arrangement.spacedBy(Ditto.sizes.gap, if (inline) Alignment.Start else Alignment.End),
                Arrangement.spacedBy(Ditto.sizes.gap),
            ) {
                fixes.forEachIndexed { index, fix ->
                    // A fix that works aside says so on its own button at once, and is not pressed again meanwhile:
                    // a pulse at the heads-up place faded long before a search of a minute ended.
                    val working = fix.working()
                    Button(
                        working ?: fix.label,
                        fix.apply,
                        Modifier.testTag(fix.label),
                        if (index == 0) ButtonKind.Main else ButtonKind.Plain,
                        enabled = working == null,
                    )
                }
            }
        }
        if (actions && featureActions.isNotEmpty()) {
            ActionRow(
                featureActions.map { fix ->
                    val kind = if (fix.role == FixRole.DELETE) ButtonKind.Delete else ButtonKind.Plain
                    Action(fix.label, checkNotNull(fix.role.icon), kind, onClick = fix.apply)
                },
            )
        }
    }
}

/** Whether [hint] says no more than [why]: the same words, or words [why] holds, as written or cased otherwise. */
internal fun sameWords(why: String, hint: String): Boolean {
    fun words(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    val said = words(why)
    val tried = words(hint)
    return tried.isEmpty() || said.windowed(tried.size).any { it == tried }
}

/** What the button that reports a fault of dittoCAD's own is called. */
val REPORT_IT: String get() = Language.spoken.reportIt()

/** What reports a fault from its failure's card: a bug report started on the window as it is; null where none can be filed. */
val LocalReportFault = staticCompositionLocalOf<(() -> Unit)?> { null }

private val MARKER = 22.dp
private val LETTER_GAP = 4.dp
private val MARKER_ICON = 16.dp
private val CARD_WIDTH = 320.dp
private const val INLINE_GROUND = 0.12f
private val CARD_TOP = 64.dp
private val CARD_GAP = 8.dp

// Where a marker whose place is behind the eye stands: well off the view.
private val OFF_VIEW = Vec2(-100_000.0, -100_000.0)
