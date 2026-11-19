package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec2
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The brief: a flat circular face shows its angles to the global and the local axes. A boss drawn on a plane leaning 45°
 * has its axis read against the model's X, Y and Z, and against its own sketch's, which it runs square to; its round
 * top shows the normal so, its curved wall none of it (report 673).
 */
@OptIn(ExperimentalTestApi::class)
class LocalAxesTest {
    private fun boss(leaning: Boolean): Session {
        val third = if (leaning) listOf("0 mm", "10 mm", "10 mm") else listOf("0 mm", "10 mm", "0 mm")
        val (withPlane, plane) = Part().adding(
            "lean",
            ConstructionFeature(Datum.ThroughPoints(listOf(listOf("0 mm", "0 mm", "0 mm"), listOf("10 mm", "0 mm", "0 mm"), third))),
        )
        val (withSketch, sketch) = withPlane.adding(
            "outline",
            SketchFeature(SketchDefinition(on = plane).withCircle(Placed.Free(Vec2(20.0, 20.0)), Vec2(25.0, 20.0))),
        )
        return Session(withSketch.adding("boss", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm")).first, "boss")
    }

    private fun Session.wall() = view.shown.faces.first { it.face.surface is Cylinder }

    private fun Session.top() = view.shown.faces.first { it.face.surface is Plane && isRound(it) }

    private val angles = { degrees: Int -> Units.shown.angle(degrees * PI / 180.0) }

    @Test
    fun aBossOnALeaningPlaneReadsItsAxisAgainstTheModelsAxesAndItsSketchs() = uiTest {
        val session = boss(leaning = true)
        val wall = session.wall()
        val axis = assertNotNull(roundOf(wall)?.axis)
        val local = assertNotNull(session.localAxesOf(session.part.features.last()), "its sketch leans")
        assertEquals("X ${angles(90)}  Y ${angles(45)}  Z ${angles(45)}", axisAnglesText(axis, Units.shown))
        assertEquals("X ${angles(90)}  Y ${angles(90)}  Z ${angles(0)}", axisAnglesText(axis, local, Units.shown))
        session.view.select(Selection.Faces(listOf(session.top())))
        setContent { DittoTheme { InspectorContent(session) } }
        waitForIdle()
        onNodeWithText("Normal to its sketch").assertExists()
        session.view.select(Selection.Faces(listOf(wall)))
        waitForIdle()
        onNodeWithText("Axis to its sketch").assertDoesNotExist()
    }

    @Test
    fun onAPlaneAlongTheModelsAxesTheLocalAnglesWouldSayNothingNew() {
        val session = boss(leaning = false)
        assertNull(session.localAxesOf(session.part.features.last()))
    }
}
