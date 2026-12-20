package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Entering an element's edit context changes nothing of how the elements panel's tree stands: every row is still listed,
 * at the same depth, in the same order; the context only dims the rows outside it (regression case 697).
 */
class EditContextTreeTest {
    @Test
    fun theTreeIsTheSameInsideAnElementsEditContext() {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val boss = bracket.part.elements.first().id
        val outside = bracket.part.features.first { it.element == null }
        val tree = { bracket.listRows(mapOf(boss to true), emptyMap(), emptyMap()).map { it.stands to it.depth } }
        val before = tree()
        bracket.view.enter(boss)
        assertEquals(boss, bracket.view.editing)
        assertEquals(before, tree(), "the same rows, at the same depths, in the same order")
        assertTrue(bracket.outsideContext(outside.element), "a row outside the context is dimmed")
        assertFalse(bracket.outsideContext(boss), "the element's own rows are not")
        bracket.view.enter(null)
        assertFalse(bracket.outsideContext(outside.element), "outside any context nothing is dimmed")
    }

    @Test
    fun theElementWhoseContextIsOpenStandsOpenEvenWhereItWasFolded() {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val boss = bracket.part.elements.first().id
        val held = bracket.part.features.filter { it.element == boss }.map { Selection.Feature(it.id) }
        bracket.view.enter(boss)
        val listed = bracket.listRows(emptyMap(), emptyMap(), emptyMap()).mapNotNull { it.stands }
        assertTrue(listed.containsAll(held), "what it holds is listed under it")
    }
}
