package dittocad.desktop

import dittocad.ui.Tab
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** dittoCAD starts on the start page and opens only the files it is given (report 363). */
class LaunchTest {
    @Test
    fun filesAreWhatNoOptionTakes() {
        val launch = Launch.of(arrayOf("--snapshot", "app.png", "a.dittocad", "--card", "card.png", "--select-hole", "b.step"))
        assertEquals(listOf("a.dittocad", "b.step"), launch.files)
        assertEquals(Launch.Snapshot("app.png", "card.png", selectHole = true, palette = false), launch.snapshot)
        assertEquals(Launch(listOf("c.dittocad"), null), Launch.of(arrayOf("c.dittocad")))
        assertEquals(Launch(emptyList(), null), Launch.of(emptyArray()))
        assertFailsWith<IllegalArgumentException> { Launch.of(arrayOf("--snapshot")) }
    }

    @Test
    fun aFileNamedOpensInFrontOfTheStartPage() {
        val workspace = openedWorkspace(listOf(SAMPLE))
        assertEquals(2, workspace.tabs.size)
        assertEquals(Tab.Start, workspace.tabs.first())
        assertEquals(File(SAMPLE).nameWithoutExtension, checkNotNull(workspace.front).title)
    }

    @Test
    fun nothingNamedIsTheStartPageAlone() {
        assertEquals(listOf<Tab>(Tab.Start), openedWorkspace(emptyList()).tabs)
    }

    @Test
    fun gpuCheckNamesItsPictureAndLeavesTheFiles() {
        val launch = Launch.of(arrayOf("--gpu-check", "frame.png", "part.dittocad"))
        assertEquals("frame.png", launch.gpuCheck)
        assertEquals(listOf("part.dittocad"), launch.files)
        assertEquals(null, launch.snapshot)
    }

    @Test
    fun filesOpenedAfterTheWarmUpAreStillTheFilesNamed() {
        val launch = Launch.of(arrayOf("--orbit-check", "20", "--after-warm-up", "a.step", "b.step"))
        assertEquals(listOf("a.step", "b.step"), launch.files)
        assertEquals(true, launch.afterWarmUp)
        assertEquals(false, Launch.of(arrayOf("a.step")).afterWarmUp)
    }
}
