package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The sample model's file, which the snapshot opens now that the app starts on the start page (report 363), is the sample model. */
class SampleFileTest {
    @Test
    fun theSampleFileIsTheSampleModel() {
        assertEquals(DocumentFormat.encode(Document.of(SampleModel.document())), SAMPLE.readText(), "regenerate ${SAMPLE.path}")
    }

    @Test
    fun aWorkspaceStartsOnTheStartPageAlone() {
        val workspace = Workspace()
        assertEquals(listOf<Tab>(Tab.Start), workspace.tabs)
        assertEquals(null, workspace.front)
    }

    private companion object {
        val SAMPLE = File("../samples/sample-model.dittocad")
    }
}
