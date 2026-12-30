package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.FloatingContent
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.Keycaps
import com.isycat.compose.ditto.PanelHeading
import com.isycat.compose.ditto.Resizes
import com.isycat.compose.ditto.floating
import com.isycat.compose.ditto.resizeArrows
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Problem

/** What the code of [feature] declares, its controls, and the code itself: each a panel of its own under the inspector's first, or under a heading each in the panel of the tool that adds it, [inTool]. */
@Composable
@NonRestartableComposable
internal fun PanelStack.CodeParts(session: Session, feature: FeatureId, declared: State<DeclaredInputs?>, inTool: Boolean) {
    val shown by rememberThose(declared) { it is ToolInput.Code }
    val (at, code) = shown?.those { it is ToolInput.Code }?.firstOrNull()?.let { it.index to it.value as ToolInput.Code } ?: return
    val set = { source: String -> (declared.value?.fresh(at) as? ToolInput.Code ?: code).set(source) }
    val controls = watched(session, feature) { session.controls(feature) }
    val rows = @Composable {
        controls.forEach { control -> ControlRow(control) { session.setControl(feature, control.id, it) } }
    }
    // Open in the larger editor, the code is there alone: one text is never typed in two places.
    val here = session.view.codeOpen != feature
    if (inTool) {
        if (controls.isNotEmpty()) {
            Heading(Language.spoken.controls())
            rows()
        }
        if (here) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Heading(code.about) }
                ExpandCode(session, feature)
            }
            CodeField(session, feature, code, set)
        }
    } else {
        if (controls.isNotEmpty()) InspectorSection(Panel.CONTROLS, Language.spoken.controls(), content = { rows() })
        if (here) InspectorSection(Panel.CODE, code.about, { ExpandCode(session, feature) }) { CodeField(session, feature, code, set) }
    }
}

@Composable
private fun ExpandCode(session: Session, feature: FeatureId) = IconButton(
    Icons.Outlined.OpenInFull,
    Language.spoken.openTheCodeLarger(),
    { session.view.codeOpen = feature },
    Modifier.testTag(EXPAND_CODE),
    IconSize.Small,
)

/** Code as it is typed, kept as a draft until it runs: what it says now, and what it [run]s to. */
private class TypedCode(val source: String, val text: TextFieldValue, val write: (TextFieldValue) -> Unit, val run: () -> Unit) {
    val changed: Boolean get() = text.text != source
}

/** The code of [feature] as typed so far, which run makes the definition [set] gives for it. */
@Composable
private fun rememberTyped(session: Session, feature: FeatureId, source: String, set: (String) -> FeatureDefinition): TypedCode {
    val drafted = session.drafts[feature]?.takeIf { it.source == source }?.value
    var text by remember(feature, source) { mutableStateOf(drafted ?: TextFieldValue(source)) }
    return TypedCode(
        source,
        text,
        { value ->
            text = value
            if (value.text == source) session.drafts.remove(feature) else session.drafts[feature] = CodeDraft(source, value)
        },
        {
            session.drafts.remove(feature)
            if (text.text != source) session.setDefinition(feature, set(text.text))
        },
    )
}

@Composable
private fun Editor(session: Session, typed: TypedCode, problem: Problem?, modifier: Modifier) = ScriptEditor(
    typed.text,
    typed.write,
    session.scripts,
    session.evaluation.parameters.inScope,
    LocalCodeTheme.current,
    typed.run,
    modifier,
    toParameter = { session.goToParameter(it) },
    problem = problem?.let { codeProblemOf(it, typed.source) },
)

private fun Session.codeProblem(feature: FeatureId): Problem? = evaluation.problems.firstOrNull {
    it.feature == feature && it.source != null
}

/**
 * A script's code, edited as typed and kept as a draft until Run: under it what failed in it, Run with its keys once
 * there is something to run, and how the last run went.
 */
@Composable
private fun CodeField(session: Session, feature: FeatureId, code: ToolInput.Code, set: (String) -> FeatureDefinition) {
    val typed = rememberTyped(session, feature, code.source, set)
    val problem = watched(session, feature) { session.codeProblem(feature) }
    val lines = typed.text.text.count { it == '\n' } + 1
    Editor(session, typed, problem, Modifier.fillMaxWidth().height((CODE_LINE * (lines + 1)).coerceIn(CODE_LEAST, CODE_MOST)))
    val failed = problem?.takeIf { !typed.changed }?.let { codeProblemOf(it, code.source) }
    if (failed != null) {
        Row(Modifier.padding(top = 4.dp).testTag(CODE_FAILURE), Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.ErrorOutline, null, size = Ditto.sizes.smallIcon, tint = Ditto.colors.error)
            Text(failed.says, style = Ditto.type.caption, color = Ditto.colors.error)
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        RunCode(typed)
        if (typed.changed) Keycaps(listOf("Ctrl", "Enter"))
        Spacer(Modifier.weight(1f))
        val made = watched(session, feature) { session.evaluation.bodies.keys.count { it.creator == feature } }
        when {
            typed.changed -> Unit
            failed != null -> RunSaid(
                Icons.Outlined.ErrorOutline,
                Ditto.colors.error,
                Language.spoken.lineNumber(lineOf(code.source, failed.span.start)),
            )
            made > 0 -> RunSaid(
                Icons.Outlined.CheckCircle,
                Ditto.colors.success,
                if (made ==
                    1
                ) {
                    Language.spoken.oneVolumeMade()
                } else {
                    Language.spoken.volumesMade(made)
                },
            )
        }
    }
}

/** The number of the line of [source] the character [at] is on, from 1. */
private fun lineOf(source: String, at: Int): Int = source.take(at).count { it == '\n' } + 1

@Composable
private fun RunCode(typed: TypedCode) = Button(
    Language.spoken.run(),
    typed.run,
    kind = if (typed.changed) ButtonKind.Main else ButtonKind.Plain,
    icon = Icons.Outlined.PlayArrow,
    enabled = typed.changed,
)

@Composable
private fun RunSaid(icon: ImageVector, tint: Color, says: String) = Row(
    Modifier.testTag(CODE_STATUS),
    Arrangement.spacedBy(5.dp),
    Alignment.CenterVertically,
) {
    Icon(icon, null, size = STATUS_ICON, tint = tint)
    Text(says, style = Ditto.type.caption, color = Ditto.colors.onSurfaceVariant)
}

/**
 * The code opened larger ([PartView.codeOpen]), floating over a view [across] by [down]: carried by its heading, sized
 * by its corner, until it is put back in its panel or its volume goes.
 */
@Composable
internal fun BoxScope.LargerCode(session: Session, across: Dp, down: Dp) {
    val feature = session.view.codeOpen ?: return
    val name = watched(session, feature) { session.part.featureOrNull(feature)?.takeIf { it.definition is CodeFeature }?.name } ?: return
    val declared = rememberDeclared(session, feature)
    val (index, code) = declared.value?.those { it is ToolInput.Code }?.firstOrNull()?.let { it.index to it.value as ToolInput.Code }
        ?: return
    val typed =
        rememberTyped(session, feature, code.source) { source -> (declared.value?.fresh(index) as? ToolInput.Code ?: code).set(source) }
    val problem = watched(session, feature) { session.codeProblem(feature) }
    var at by remember { mutableStateOf(DpOffset((across - LARGE_WIDTH) / 2, (down - LARGE_HEIGHT) / 2)) }
    var size by remember { mutableStateOf(DpSize(LARGE_WIDTH, LARGE_HEIGHT)) }
    val held = remember { arrayOf(at) }
    val sized = remember { arrayOf(size) }
    val density = LocalDensity.current
    val carry = Modifier.dragEachFrame(Unit, { held[0] = at }, { gone ->
        at =
            with(density) { held[0] + DpOffset(gone.x.toDp(), gone.y.toDp()) }
    }, {})
    var sizing by remember { mutableStateOf(false) }
    val resize = Modifier.dragEachFrame(Unit, {
        sized[0] = size
        sizing = true
    }, { gone ->
        size =
            with(density) {
                DpSize(
                    (sized[0].width + gone.x.toDp()).coerceAtLeast(LEAST_WIDTH),
                    (sized[0].height + gone.y.toDp()).coerceAtLeast(LEAST_HEIGHT),
                )
            }
    }, { sizing = false })
    // Its heading stays within reach wherever it is carried and however small the view gets.
    val left = at.x.coerceIn(REACH - size.width, (across - REACH).coerceAtLeast(0.dp))
    val top = at.y.coerceIn(0.dp, (down - REACH).coerceAtLeast(0.dp))
    val back = { session.view.codeOpen = null }
    Box(Modifier.align(Alignment.TopStart).offset(left, top).size(size).testTag(LARGER_CODE)) {
        Column(Modifier.fillMaxSize().floating(Floating.Panel)) {
            FloatingContent {
                PanelHeading(Language.spoken.codeOf(name), carry) {
                    RunCode(typed)
                    IconButton(Icons.Outlined.SwapHoriz, Language.spoken.putItBackInThePanel(), back, size = IconSize.Small)
                    IconButton(Icons.Outlined.Close, Language.spoken.close(), back, size = IconSize.Small)
                }
                Editor(session, typed, problem, Modifier.fillMaxWidth().weight(1f).padding(start = 8.dp, end = 8.dp, bottom = 8.dp))
            }
        }
        Box(Modifier.align(Alignment.BottomEnd).size(CORNER).then(resize).resizeArrows(Resizes.Falling, sizing))
    }
}

// How much of its heading stays in the view.
private val REACH = 36.dp

/** Marks what opens the code larger, that larger editor, and under the code why its last run failed and how it went. */
const val EXPAND_CODE = "expand-code"
const val LARGER_CODE = "larger-code"
const val CODE_FAILURE = "code-failure"
const val CODE_STATUS = "code-status"

private val CODE_LINE = 20.dp
private val CODE_LEAST = 86.dp
private val CODE_MOST = 248.dp
private val LARGE_WIDTH = 640.dp
private val LARGE_HEIGHT = 480.dp
private val LEAST_WIDTH = 320.dp
private val LEAST_HEIGHT = 200.dp
private val CORNER = 14.dp
private val STATUS_ICON = 14.dp
