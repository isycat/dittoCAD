package dittocad.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Link
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.ListItem
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.ReferenceField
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

internal val LINKED: String get() = Language.spoken.linked()

/**
 * What [feature] reads from other geometry and follows as it changes, each with Unlink, which freezes what it reads
 * where it is now; and what it froze, each with Link again. A sketch it follows is named by a link that opens it.
 */
@Composable
@NonRestartableComposable
internal fun PanelStack.LinksSection(session: Session, feature: FeatureId, after: @Composable ColumnScope.() -> Unit = {}) {
    val part = session.part
    val links = part.linksOf(feature)
    val frozen = part.frozenOf(feature)
    val snapped = session.document.snapLinksOf(part.id, HandleOwner.Feature(feature))
    if (links.isEmpty() && frozen.isEmpty() && snapped.isEmpty()) return
    InspectorSection(Panel.LINKS, Language.spoken.links()) {
        ItemList(
            snapped.map { snapItem(session, it) } + links.map { link ->
                linkItem(session, link, LINK_ROW) {
                    val unlinked = part.unlinking(feature, link, session.evaluation)
                    UnlinkButton(enabled = unlinked != null) { unlinked?.let(session::change) }
                }
            } + frozen.map { link ->
                linkItem(session, link, FROZEN_ROW, Language.spoken.frozenFrom()) {
                    val relinked = part.relinking(feature, link)
                    RelinkButton(enabled = relinked != null) { relinked?.let(session::change) }
                }
            },
            picked = null,
            onPick = {},
        )
        after()
    }
}

/** What a feature reads, or [before] it as what it froze, by its name: a sketch's opens it. */
private fun linkItem(session: Session, link: Link, tag: String, before: String = "", ends: @Composable () -> Unit): ListItem<Any> {
    val sketch = (link as? Link.Sketch)?.let { session.part.featureOrNull(it.sketch) }?.takeIf { it.definition is SketchFeature }
    return ListItem(
        tag to link,
        session.nameOf(link),
        before = before,
        onFollow = sketch?.let { { session.openSketch(it.id) } },
        trail = ends,
        modifier = Modifier.testTag(tag),
    )
}

/**
 * [link], made by snapping, by what it was snapped to, with Unlink, which leaves what it moved where it is. One that
 * cannot hold says so, with why; it holds again once what it is tied to is back. One at a distance, as a face held off
 * another, keeps that distance, typed under it; a facing turned about a line, its angle.
 */
internal fun snapItem(session: Session, link: SnapLink): ListItem<Any> {
    val problem = session.resultOf(link.to.part).evaluation.takeIf {
        link !in session.resultOf(link.handle.part).evaluation.links.held
    }?.let { link.notHolding(it.bodies.laidOutView(), it.datums, SketchPoints.of(it.sketches)) }
    return ListItem(
        link.handle to link.to,
        session.describe(link),
        before = link.holds,
        wrong = problem?.let { Language.spoken.notHolding(FailureWords.said(it.message)) }.orEmpty(),
        settings = if (link.offset.isNotBlank()) ({ LinkOffset(session, link) }) else null,
        open = true,
        trail = {
            // Tied anew by a click on the model, as where it was tied is gone or another place is wanted (CON-04).
            RelinkButton(enabled = session.handlesHeldBy(link) != null) { session.linkAgain(link) }
            UnlinkButton { session.unlinkSnap(link) }
        },
        modifier = Modifier.testTag(SNAP_LINK_ROW),
    )
}

/** How far [link] holds what it moves from what it is tied to: a distance, or the angle it is turned by. */
@Composable
private fun LinkOffset(session: Session, link: SnapLink) {
    val field = link.leadingField
    val check = expressionCheck(parametersInScope(session), field.dimension)
    val written = link.offset.trim().removePrefix("-").trim().removeSurrounding("(", ")")
    NumberField(field.label, written, check, { session.settingOffset(link, it) })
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
@NonRestartableComposable
internal fun PanelStack.SnapLinksSection(session: Session, part: PartId, owner: HandleOwner) {
    val links = session.document.snapLinksOf(part, owner)
    if (links.isEmpty()) return
    InspectorSection(Panel.LINKS, Language.spoken.links()) { ItemList(links.map { snapItem(session, it) }, picked = null, onPick = {}) }
}

/** Marks each row of a link made by snapping. */
const val SNAP_LINK_ROW = "snap-link-row"

/**
 * A row of an inspector, [label] before the sketch [sketch]'s name in a field that opens it.
 */
@Composable
fun SketchRow(label: String, session: Session, sketch: FeatureId) {
    val found = session.part.featureOrNull(sketch)?.takeIf { it.definition is SketchFeature }
    PropertyRow(label) {
        ReferenceField(
            found?.name ?: session.nameOf(sketch),
            { found?.let { session.openSketch(it.id) } },
            label,
            Modifier.weight(1f).testTag(SKETCH_LINK),
            Icons.Outlined.Draw,
            enabled = found != null,
        )
    }
}

/** Marks the link to a sketch in an inspector's row. */
const val SKETCH_LINK = "sketch-link"

/** Cuts a link: an x, named Unlink under the pointer, as every link's row has at its end. */
@Composable
internal fun UnlinkButton(enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(DittoIcons.Close, UNLINK_TITLE, onClick, size = IconSize.Small, enabled = enabled)

@Composable
private fun RelinkButton(enabled: Boolean, onClick: () -> Unit) =
    IconButton(Icons.Outlined.Link, RELINK_TITLE, onClick, size = IconSize.Small, enabled = enabled)

/** [feature]'s name, or its id where it is gone. */
fun Session.nameOf(feature: FeatureId): String = part.featureOrNull(feature)?.name ?: feature.value

/** What [link] reads, by name alone. */
internal fun Session.nameOf(link: Link): String = when (link) {
    is Link.Sketch -> nameOf(link.sketch)
    is Link.Face -> describe(link.face).replaceFirstChar(Char::uppercase)
    is Link.Plane -> Language.spoken.thePlane(nameOf(link.plane))
}

/** [link]'s place, in the part's own words. */
fun Session.describe(link: SnapLink): String = describe(link.to)
