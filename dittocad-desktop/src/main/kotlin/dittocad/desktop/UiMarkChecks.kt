package dittocad.desktop

import dittocad.model.document.PartLink
import dittocad.ui.INHERITED_MARK
import dittocad.ui.INSTANCE
import dittocad.ui.Selection
import java.awt.event.KeyEvent

internal const val INHERITED_MARK_CHECK = "inherited-mark"

/**
 * `inherited-mark` (docs/ux-standards.md §10, inherited values are a mark, never a sentence): a new document's box, its
 * part copied as an instance and the instance picked. Its inspector shows the marks of what it takes from its source and
 * no sentence saying so; a click on the last mark picks the source part.
 */
internal fun UiRun.inheritedMark(): String {
    val (session, _) = boxDocument()
    val source = step("picking the box's part whole") {
        session.view.enterPart(null)
        session.part.id.also { session.view.select(Selection.Part(it)) }
    }
    if (!step("Copy as instance") { workspace.runCommand(INSTANCE) }) fail("$name: Copy as instance is not offered for a part picked")
    settled(session, "the instance made")
    val copy = step("the instance") { session.document.parts.firstOrNull { it.link == PartLink(source) }?.id }
        ?: fail("$name: Copy as instance made no part linked to ${source.value}")
    key(KeyEvent.VK_ENTER, '\n', "Enter, the instance's name kept")
    step("picking the instance") { session.view.select(Selection.Part(copy)) }
    if (!settles("the inherited marks") { nodesTagged(INHERITED_MARK, prefix = true).isNotEmpty() }) {
        fail("$name: the instance picked shows no inherited mark: ${inspectorTexts()}")
    }
    val sentences = step("sentences saying it") { inspectorTexts().filter { SENTENCE in it } }
    if (sentences.isNotEmpty()) fail("$name: the instance's inspector says $sentences, not a mark")
    val marks = step("the marks") { nodesTagged(INHERITED_MARK, prefix = true).map { it.boundsInRoot } }
    clickAt(marks.last().center, "the last inherited mark")
    if (!settles("the source picked") { session.view.selection == Selection.Part(source) }) {
        fail("$name: a click on the inherited mark picked ${session.view.selection}, not the source part")
    }
    return "an instance's inspector showed ${marks.size} inherited marks and no sentence; a click on one picked its source"
}

private const val SENTENCE = "instance of"
