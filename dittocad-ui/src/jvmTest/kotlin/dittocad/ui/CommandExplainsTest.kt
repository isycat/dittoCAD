package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Every command the Keyboard page lists says in one line what it does, so two of the same name can be told apart, and
 * stands under its menu's heading.
 */
class CommandExplainsTest {
    private val declarations =
        CadKeys(dittoHostSettings(null, dittoProgram("dittocad", NO_ICON) { error("no workspace") }).keymap).declarations

    @Test
    fun everyCommandSaysWhatItDoes() {
        val silent = declarations.filter { it.explains.isBlank() }.map { it.id }
        assertEquals(emptyList(), silent)
    }

    @Test
    fun theTwoFilletsAreToldApart() {
        val fillets = declarations.filter { it.id == "feature.fillet" || it.id == "sketch.tool.fillet" }
        assertEquals(2, fillets.size)
        assertNotEquals(fillets[0].explains, fillets[1].explains)
    }

    @Test
    fun aGroupsLineNamesItsNumber() {
        assertTrue("3" in explainsOf("group.select.3"))
        assertTrue("7" in explainsOf("view.quick-list.7"))
    }

    @Test
    fun everyCommandStandsUnderItsMenusHeading() {
        val byId = Commands.STANDARD.associateBy { it.id }
        val wrong = declarations.filter { declaration -> byId[declaration.id]?.category != declaration.heading }.map { it.id }
        assertEquals(emptyList(), wrong)
    }
}
