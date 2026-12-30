package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.construct.DraftShapes
import dittocad.kernel.construct.DraftShapesWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DraftWallRefusalWorkTest {
    private val width = 20.0
    private val height = 6.0

    private fun plateWithSlantedEnd(holes: Int): Body {
        val length = 2.0 * holes + 8.0
        val row = List(holes) { ProfileLoop.Round(Vec2(2.0 * it + 6.0, width / 2), 0.5) }
        val outline = Profile.rectangle(length, width).outer
        val base = Solids.extrude(Profile(outline, row), Frame.WORLD, height, "plate").orThrow()
        val slant = Frame.fromZ(Vec3(0.0, 0.0, height - 1.0), Vec3(-1.0, 0.0, 1.0).normalized())
        val cutter = Solids.extrude(Profile.rectangle(4.0, width + 4.0, Vec2(-2.0, -2.0)), slant, 4.0, "cut").orThrow()
        return Booleans.subtract(base, cutter).orThrow()
    }

    private fun preCheckWork(holes: Int): Pair<Long, Long> {
        val body = plateWithSlantedEnd(holes)
        val wall = body.faces.single { it.surface is Plane && it.bounds.min.x < 1e-6 && it.bounds.max.x < 1e-6 }
        val angle = PI / 60
        val neutral = Frame.WORLD
        val target = Plane(Frame.fromZ(Vec3.ZERO, Vec3(-cos(angle), 0.0, -sin(angle))))
        val shapes = DraftShapes(body, setOf(wall.name), angle, neutral, Tolerance.DEFAULT)
        val edgesBefore = DraftShapesWork.edgesChecked
        val rejectedBefore = DraftShapesWork.rejectedBeforeCut
        val measuredBefore = facesMeasured
        assertTrue(shapes.leavesWall(wall, target to true, out = true, sweepDir = { -Vec3.X }))
        val edges = DraftShapesWork.edgesChecked - edgesBefore
        val rejected = DraftShapesWork.rejectedBeforeCut - rejectedBefore
        assertEquals(1L, rejected)
        assertEquals(0L, facesMeasured - measuredBefore)
        return edges to rejected
    }

    @Test
    fun edgeWallPreCheckScalesWithDraftedFaceNotRemoteHoles() {
        val small = preCheckWork(10)
        assertEquals(small, preCheckWork(1000))
    }

    private fun toolCheckWork(holes: Int): Long {
        val body = plateWithSlantedEnd(holes)
        val wall = body.faces.single { it.surface is Plane && it.bounds.min.x < 1e-6 && it.bounds.max.x < 1e-6 }
        val angle = PI / 60
        val neutral = Frame.WORLD
        val target = Plane(Frame.fromZ(Vec3.ZERO, Vec3(-cos(angle), 0.0, -sin(angle))))
        val shapes = DraftShapes(body, setOf(wall.name), angle, neutral, Tolerance.DEFAULT)
        val measuredBefore = facesMeasured
        val rejectedBefore = DraftShapesWork.rejectedBeforeCut
        val tool = Solids.extrude(Profile.rectangle(0.1, width, Vec2(-0.1, 0.0)), Frame.WORLD, 3.0, "tool").orThrow()
        val curved = Cone(neutral, 2 * width, -tan(angle))
        assertFalse(shapes.toolLeavesWall(tool, body, curved to true, out = true))
        assertFalse(shapes.wallRejected)
        assertTrue(shapes.toolLeavesWall(tool, body, target to true, out = true))
        val buried = Solids.extrude(Profile.rectangle(1.0, 1.0, Vec2(2.0, 2.0)), Frame.WORLD, 2.0, "buried").orThrow()
        assertFalse(shapes.toolLeavesWall(buried, body, target to true, out = true))
        assertEquals(0L, facesMeasured - measuredBefore)
        return DraftShapesWork.rejectedBeforeCut - rejectedBefore
    }

    @Test
    fun toolLeavesWallRejectsExposedForbiddenWallAt10And1000Holes() {
        val small = toolCheckWork(10)
        assertEquals(1L, small)
        assertEquals(small, toolCheckWork(1000))
    }
}
