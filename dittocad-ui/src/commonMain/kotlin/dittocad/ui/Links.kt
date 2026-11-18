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
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.code.units.Dimension
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Link
import dittocad.model.document.PartId
import dittocad.model.document.SketchFeature
import dittocad.model.document.SnapLink
import dittocad.model.document.snapLinksOf
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.linksOf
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

internal const val LINKED = "Linked"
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
    Heading("Links")
    SnapLinkRows(session, snapped)
    links.forEach { link ->
        Row(Modifier.fillMaxWidth().testTag(LINK_ROW), verticalAlignment = Alignment.CenterVertically) {
            LinkName(session, link, Modifier.weight(1f))
            val unlinked = part.unlinking(feature, link, session.evaluation)
            TextButton(onClick = { unlinked?.let(session::change) }, enabled = unlinked != null) { Text("Unlink") }
        }
    }
    frozen.forEach { link ->
        Row(Modifier.fillMaxWidth().testTag(FROZEN_ROW), verticalAlignment = Alignment.CenterVertically) {
            Caption("Frozen from", Modifier)
            LinkName(session, link, Modifier.weight(1f))
            val relinked = part.relinking(feature, link)
            TextButton(onClick = { relinked?.let(session::change) }, enabled = relinked != null) { Text("Link again") }
        }
    }
}

/** Each of [links] made by snapping, by what it was snapped to, with Unlink, which leaves what it moved where it is. */
@Composable
fun SnapLinkRows(session: Session, links: List<SnapLink>) = links.forEach { link ->
    Row(Modifier.fillMaxWidth().testTag(SNAP_LINK_ROW), verticalAlignment = Alignment.CenterVertically) {
        Caption("Snapped to", Modifier)
        Text(
            session.describe(link),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 6.dp),
        )
        TextButton(onClick = { session.unlinkSnap(link) }) { Text("Unlink") }
    }
    // A link at a distance, as a face held off another, keeps that distance, typed here.
    if (link.offset.isNotBlank()) {
        val check = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
        NumberField("Distance", link.offset.trim().removePrefix("-").trim().removeSurrounding("(", ")"), check, {
            session.settingOffset(link, it)
        })
    }
}

/** The links made by snapping a handle of [owner] of part [part], under their heading, where there are any. */
@Composable
fun SnapLinksSection(session: Session, part: PartId, owner: HandleOwner) {
    val links = session.document.snapLinksOf(part, owner)
    if (links.isEmpty()) return
    Heading("Links")
    SnapLinkRows(session, links)
}

/** Marks each row of a link made by snapping. */
const val SNAP_LINK_ROW = "snap-link-row"

/**
 * A row of an inspector, [label] before the sketch [sketch]'s name as a link that opens it, where a choice's pill stands
 * in other rows, as tall.
 */
@Composable
fun SketchRow(label: String, session: Session, sketch: FeatureId) {
    val found = session.part.featureOrNull(sketch)?.takeIf { it.definition is SketchFeature }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
        Box(Modifier.weight(1f).height(CHOICE_HEIGHT), contentAlignment = Alignment.CenterStart) {
            Text(
                found?.name ?: session.nameOf(sketch),
                style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.Underline),
                color = if (found != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(SKETCH_LINK).pointerTarget().clickable(enabled = found != null) {
                    found?.let { session.openSketch(it.id) }
                },
            )
        }
    }
}

/** Marks the link to a sketch in an inspector's row. */
const val SKETCH_LINK = "sketch-link"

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
            TextButton(onClick = { sketch?.let { session.openSketch(it.id) } }, enabled = sketch != null, modifier = modifier) {
                Text(sketch?.name ?: named(link.sketch), maxLines = 1)
            }
        }
        is Link.Face -> Text(
            session.describe(link.face).replaceFirstChar(Char::uppercase),
            style = MaterialTheme.typography.bodyMedium,
            modifier = modifier,
        )
        is Link.Plane -> Text("The plane ${named(link.plane)}", style = MaterialTheme.typography.bodyMedium, modifier = modifier)
    }
}
