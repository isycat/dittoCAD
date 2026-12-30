package dittocad.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.ui.ALL_LINKS
import dittocad.ui.Commands
import dittocad.ui.LINK_CHOICE
import dittocad.ui.ORBITS
import dittocad.ui.ORBIT_TITLE
import dittocad.ui.OrbitAbout
import dittocad.ui.Selection
import dittocad.ui.VIEW_MENU
import dittocad.ui.change
import dittocad.ui.isLinked
import dittocad.ui.newDocument
import java.awt.event.KeyEvent

internal const val ORBIT_CHOICES_CHECK = "orbit-choices"
internal const val UNLINK_CHOICES_CHECK = "unlink-choices"

/**
 * `orbit-choices` (docs/ux-standards.md §10, the view menu): a new document's box, the eye at the view's corner
 * clicked and Orbit around opened. Orbit around offers Selection, Cursor and View, in that order; Cursor clicked, the
 * view orbits about the cursor and the menu stays open. The choice it had is chosen again without reopening the menu,
 * then Escape closes it.
 */
internal fun UiRun.orbitChoices(): String {
    val (session, _) = boxDocument()
    val was = step("the orbit chosen") { workspace.viewing.orbitAbout }
    val offered = openOrbitSubmenu().map { it.first }
    if (offered != ORDER) fail("$name: Orbit around offers $offered, not $ORDER")
    choose(OrbitAbout.CURSOR)
    if (!settles("orbiting about the cursor") {
            workspace.viewing.orbitAbout == OrbitAbout.CURSOR &&
                session.view.orbitAbout == OrbitAbout.CURSOR
        }
    ) {
        fail("$name: Cursor clicked left the view orbiting about ${session.view.orbitAbout}")
    }
    if (step("the menu") { orbitRows() }.size != ORDER.size) fail("$name: the view menu closed instead of staying open")
    choose(was)
    if (!settles("the orbit chosen again") { workspace.viewing.orbitAbout == was }) fail("$name: $was was not chosen again")
    key(KeyEvent.VK_ESCAPE, what = "Escape, closing the view menu")
    if (!settles("the view menu closed") { orbitRows().isEmpty() && menuRow(ORBIT_TITLE) == null }) {
        fail("$name: Escape did not close the view menu")
    }
    return "the view menu offered Orbit around Selection, Cursor and View in that order; Cursor clicked took and stayed open"
}

/** The eye clicked and Orbit around opened: each orbit choice the submenu offers, from the top, with where it is. */
private fun UiRun.openOrbitSubmenu(): List<Pair<OrbitAbout, Rect>> {
    val eye = step("the eye") { nodesTagged(VIEW_MENU).firstOrNull()?.boundsInRoot } ?: fail("$name: the view has no view menu")
    clickAt(eye.center, "the eye, the view menu")
    if (!settles("Orbit around in the view menu") { menuRow(ORBIT_TITLE) != null }) {
        fail("$name: the view menu offers no $ORBIT_TITLE submenu")
    }
    val orbit = step("Orbit around") { menuRow(ORBIT_TITLE) } ?: fail("$name: $ORBIT_TITLE disappeared")
    clickAt(orbit.center, ORBIT_TITLE)
    if (!settles("the orbit choices") { orbitRows().size == ORDER.size }) {
        fail("$name: the view menu offers no Orbit around choices")
    }
    return step("the orbit choices") { orbitRows() }
}

/** A clickable menu row with descendant text [title], to be read within a [UiRun.step]. */
private fun UiRun.menuRow(title: String): Rect? = nodes.firstOrNull { node ->
    SemanticsActions.OnClick in node.config &&
        nodesUnder(node).any { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == title } }
}?.boundsInRoot

/** The rows of Orbit around in the menu open, from the top, to be read within a [UiRun.step]. */
private fun UiRun.orbitRows(): List<Pair<OrbitAbout, Rect>> = ORBITS.mapNotNull { (about, title) ->
    menuRow(title)?.let { about to it }
}.sortedBy { it.second.top }

private fun UiRun.choose(about: OrbitAbout) {
    val at = step("the $about choice") { orbitRows().firstOrNull { it.first == about }?.second }
        ?: fail("$name: the view menu offers no $about")
    clickAt(at.center, "Orbit around $about")
}

/**
 * `unlink-choices` (docs/ux-standards.md §10, Unlink): a new document's element holding a block that runs up to a plane
 * and its mirror in that plane: three links. The element picked, Unlink's keys, as the keymap binds them, open the list of its links, nothing cut
 * yet; the block's clicked cuts that link alone, the mirror's kept.
 */
internal fun UiRun.unlinkChoices(): String {
    val session = step("a new document with an element of a block and its mirror, linked to a plane") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val (planed, plane) = session.part.adding(PLANE, ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "40 mm"))))
        val (held, element) = planed.addingElement(LUGS)
        val upTo = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm", extent = Extent.UpTo(plane))
        val (blocked, block) = held.adding(BLOCK, upTo, element = element)
        session.change(blocked.adding(IMAGE, MirrorFeature(block, PlaneReference.Construction(plane)), element = element).first)
        session.view.select(Selection.Element(element))
        session
    }
    settled(session, "the block and its mirror").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    fun linked(feature: String) =
        step("whether $feature is linked") { session.isLinked(session.part.features.single { it.name == feature }.id) }
    val keys = pressUnlink()
    if (!settles("the list of links") { session.view.choosingLink && nodesTagged(LINK_CHOICE, prefix = true).isNotEmpty() }) {
        fail("$name: $keys (Unlink) on an element of several links opened no list")
    }
    if (!linked(BLOCK)) fail("$name: opening the list cut the block's link")
    val choice = step("the block's link") { nodesTagged(LINK_CHOICE, prefix = true).firstOrNull()?.boundsInRoot }
        ?: fail("$name: the list does not offer $BLOCK_LINK")
    clickAt(choice.center, BLOCK_LINK)
    if (!settles("the block's link cut") { !linked(BLOCK) && !session.view.choosingLink }) fail("$name: $BLOCK_LINK clicked cut nothing")
    if (!linked(IMAGE)) fail("$name: cutting the block's link cut the mirror's too")
    return "$keys (Unlink) on an element of three links listed them with $ALL_LINKS; the block's clicked cut it alone"
}

/** Unlink run by its keys as the keymap binds them now, never written here: Ungroup took Ctrl+Shift+G. The keys pressed. */
internal fun UiRun.pressUnlink(): String {
    val keys = workspace.keymap.keysFor(Commands.UNLINK) ?: fail("$name: Unlink has no keys")
    val parts = keys.split("+")
    val letter = parts.last().singleOrNull() ?: fail("$name: Unlink's keys $keys do not end in a letter")
    ctrlHeld = "Ctrl" in parts
    shiftHeld = "Shift" in parts
    altHeld = "Alt" in parts
    key(KeyEvent.getExtendedKeyCodeForChar(letter.lowercaseChar().code), what = "$keys, Unlink")
    ctrlHeld = false
    shiftHeld = false
    altHeld = false
    return keys
}

private val ORDER = listOf(OrbitAbout.SELECTION, OrbitAbout.CURSOR, OrbitAbout.CENTRE)
private const val PLANE = "top"
private const val LUGS = "lugs"
private const val BLOCK = "block"
private const val IMAGE = "image"
private const val BLOCK_LINK = "block: follows plane top"
