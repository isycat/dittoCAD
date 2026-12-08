package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.code.units.Dimension
import dittocad.model.document.Anchor
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Link
import dittocad.model.document.PartId
import dittocad.model.document.SketchFeature
import dittocad.model.document.SnapLink
import dittocad.model.document.snapLinksOf
import dittocad.model.evaluation.SketchPoints
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.notHolding
import dittocad.model.evaluation.relinking
import dittocad.model.evaluation.unlinking

/** Marks each row of what a feature follows, and of what it froze, in its inspector; and a linked feature's row mark. */
const val LINK_ROW = "link-row"
const val FROZEN_ROW = "frozen-row"
const val LINK_MARK = "link-mark"

/** Whether the feature of a row is [linked], as a link icon in a place every row keeps for it. */
@Composable
fun LinkMark(linked: Boolean) {
    Box(Modifier.size(MARK_ROOM), contentAlignment = Alignment.Center) {
        if (linked) {
            HoverTooltip(tooltip = { Tip(LINKED) }) {
                Icon(Icons.Outlined.Link, LINKED, Modifier.size(MARK).testTag(LINK_MARK), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal val LINKED: String get() = Language.spoken.linked()
private val MARK = 16.dp
private val MARK_ROOM = 24.dp

/**
 * What [feature] reads from other geometry and follows as it changes, each with Unlink, which freezes what it reads
 * where it is now; and what it froze, each with Link again. A sketch it follows is named by a link that opens it.
 */
@Composable
fun LinksSection(session: Session, feature: FeatureId) {
    val part = session.part
    val links = part.linksOf(feature)
    val frozen = part.frozenOf(feature)
    val snapped = session.document.snapLinksOf(part.id, HandleOwner.Feature(feature))
    if (links.isEmpty() && frozen.isEmpty() && snapped.isEmpty()) return
    Heading(Language.spoken.links())
    SnapLinkRows(session, snapped)
    links.forEach { link ->
        Row(Modifier.fillMaxWidth().testTag(LINK_ROW), verticalAlignment = Alignment.CenterVertically) {
            LinkName(session, link, Modifier.weight(1f))
            val unlinked = part.unlinking(feature, link, session.evaluation)
            UnlinkButton(enabled = unlinked != null) { unlinked?.let(session::change) }
        }
    }
    frozen.forEach { link ->
        Row(Modifier.fillMaxWidth().testTag(FROZEN_ROW), verticalAlignment = Alignment.CenterVertically) {
            Caption(Language.spoken.frozenFrom(), Modifier)
            LinkName(session, link, Modifier.weight(1f))
            val relinked = part.relinking(feature, link)
            PanelButton(Icons.Outlined.Link, RELINK_TITLE, enabled = relinked != null) { relinked?.let(session::change) }
        }
    }
}

/** Each of [links] made by snapping, by what it was snapped to, with Unlink, which leaves what it moved where it is. */
@Composable
fun SnapLinkRows(session: Session, links: List<SnapLink>) = links.forEach { link ->
    Row(Modifier.fillMaxWidth().testTag(SNAP_LINK_ROW), verticalAlignment = Alignment.CenterVertically) {
        Caption(link.holds, Modifier)
        Text(session.describe(link), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = 6.dp))
        // Tied anew by a click on the model, as where it was tied is gone or another place is wanted (CON-04).
        PanelButton(Icons.Outlined.Link, RELINK_TITLE, enabled = session.handlesHeldBy(link) != null) { session.linkAgain(link) }
        UnlinkButton { session.unlinkSnap(link) }
    }
    // A part that cannot hold says so here, with why; it holds again once what it is tied to is back.
    session.resultOf(link.to.part).evaluation.let {
        link.notHolding(it.bodies.laidOutView(), it.datums, SketchPoints.of(it.sketches))
    }?.let { problem ->
        Text(
            Language.spoken.notHolding(FailureWords.said(problem.message)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 6.dp).testTag(LINK_NOT_HOLDING),
        )
    }
    // A link at a distance, as a face held off another, keeps that distance, typed here; a facing turned about a line, its angle.
    if (link.offset.isNotBlank()) {
        val turned = link.to is Anchor.Turned
        val check = expressionCheck(parametersInScope(session), if (turned) Dimension.ANGLE else Dimension.LENGTH)
        NumberField(
            if (turned) Language.spoken.angle() else Language.spoken.distance(),
            link.offset.trim().removePrefix(
                "-",
            ).trim().removeSurrounding("(", ")"),
            check,
            {
                session.settingOffset(link, it)
            },
        )
    }
}

/** What a link part holds, in words before what it is tied to: its location, its facing, its aim, or what was snapped. */
internal val SnapLink.holds: String get() = when {
    handle.names == listOf(HandleNames.FACING) -> Language.spoken.facing()
    handle.names == listOf(HandleNames.AIMING) -> Language.spoken.aimedAt()
    handle.names.all { it in HandleNames.LOCATION } -> Language.spoken.locatedAt()
    else -> Language.spoken.snappedTo()
}

/** The links made by snapping a handle of [owner] of part [part], under their heading, where there are any. */
@Composable
fun SnapLinksSection(session: Session, part: PartId, owner: HandleOwner) {
    val links = session.document.snapLinksOf(part, owner)
    if (links.isEmpty()) return
    Heading(Language.spoken.links())
    SnapLinkRows(session, links)
}

/** Marks each row of a link made by snapping. */
const val SNAP_LINK_ROW = "snap-link-row"

/** Marks the line under a link's row that says it cannot hold, and why. */
const val LINK_NOT_HOLDING = "link-not-holding"

/**
 * A row of an inspector, [label] before the sketch [sketch]'s name as a link that opens it, where a choice's pill stands
 * in other rows, as tall.
 */
@Composable
fun SketchRow(label: String, session: Session, sketch: FeatureId) {
    val found = session.part.featureOrNull(sketch)?.takeIf { it.definition is SketchFeature }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        FieldLabel(label)
        Box(Modifier.weight(1f).height(CHOICE_HEIGHT), contentAlignment = Alignment.CenterStart) {
            SketchLink(found?.name ?: session.nameOf(sketch), found?.let { { session.openSketch(it.id) } })
        }
    }
}

/** Marks the link to a sketch in an inspector's row. */
const val SKETCH_LINK = "sketch-link"

/** Marks the link to a sketch a feature follows, in its Links. */
const val LINKED_SKETCH = "linked-sketch"

/** A sketch's [name] as a text link that [opens] it, in the link colour and underlined; plain where it is gone. */
@Composable
private fun SketchLink(name: String, opens: (() -> Unit)?, tag: String = SKETCH_LINK) = Text(
    name,
    style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.Underline),
    color = if (opens != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.testTag(tag).pointerTarget().clickable(enabled = opens != null) { opens?.invoke() },
)

/** Cuts a link: an x, named Unlink under the pointer, as every link's row has at its end. */
@Composable
fun UnlinkButton(enabled: Boolean = true, onClick: () -> Unit) = PanelButton(Icons.Outlined.Close, UNLINK_TITLE, enabled, onClick = onClick)

/** [feature]'s name, or its id where it is gone. */
fun Session.nameOf(feature: FeatureId): String = part.featureOrNull(feature)?.name ?: feature.value

/** What [link] reads, by name: a sketch as a link that opens it, a face by the feature that made it, a plane by its name. */
@Composable
private fun LinkName(session: Session, link: Link, modifier: Modifier) {
    val part = session.part
    val named = session::nameOf
    when (link) {
        is Link.Sketch -> {
            val sketch = part.featureOrNull(link.sketch)?.takeIf { it.definition is SketchFeature }
            Box(modifier) { SketchLink(sketch?.name ?: named(link.sketch), sketch?.let { { session.openSketch(it.id) } }, LINKED_SKETCH) }
        }
        is Link.Face -> Text(
            session.describe(link.face).replaceFirstChar(Char::uppercase),
            style = MaterialTheme.typography.bodyMedium,
            modifier = modifier,
        )
        is Link.Plane -> Text(Language.spoken.thePlane(named(link.plane)), style = MaterialTheme.typography.bodyMedium, modifier = modifier)
    }
}

/** [link]'s place, in the part's own words. */
fun Session.describe(link: SnapLink): String = describe(link.to)
