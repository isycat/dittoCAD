package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Report 497: "f shortcut should work on selection, only everything when no selection". */
class FrameKeyTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val view = session.view

    @Test
    fun fFramesEverythingWithNothingPickedAndThePicksOtherwise() {
        view.frameAll()
        val all = view.camera
        view.camera = view.camera.copy(distance = view.camera.distance * 7)
        view.frame()
        assertEquals(all, view.camera, "nothing picked: everything")

        val face = view.shown.faces.first()
        view.select(Selection.Faces(listOf(face)))
        view.frame()
        val picked = view.camera
        view.frameSelection()
        assertEquals(view.camera, picked, "something picked: what is picked")
        assertNotEquals(all, picked)
    }
}
