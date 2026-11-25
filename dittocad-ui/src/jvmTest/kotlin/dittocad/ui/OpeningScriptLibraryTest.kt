package dittocad.ui

import dittocad.code.kotlin.KotlinScripts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Opening a document sets kotl's script library up again nowhere: each document has front ends of its own, and each set
 * the library up for itself, most of what opening the sample model (a code feature among its features) cost, cold and
 * warm alike. Front ends on one thread share that thread's library. Work counted, never timed.
 */
class OpeningScriptLibraryTest {
    @Test
    fun documentsOpenedAfterTheFirstSetUpNoScriptLibrary() {
        Session(SampleModel.document(), SampleModel.TITLE)
        val setUp = KotlinScripts.librariesSetUp
        repeat(OPENED) {
            val session = Session(SampleModel.document(), SampleModel.TITLE)
            assertTrue(session.failing.isEmpty(), "the sample model opens whole: ${session.failing}")
        }
        assertEquals(setUp, KotlinScripts.librariesSetUp, "documents opened set kotl's library up again")
    }

    private companion object {
        const val OPENED = 3
    }
}
