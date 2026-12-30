package dittocad.kernel

import dittocad.kernel.boolean.ArrangementWork
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.overlapping
import dittocad.kernel.boolean.overlappingTrees
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.BoxTreeWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArrangementScaleWorkTest {
    private val width = 10.0
    private val height = 4.0

    private fun perforatedPlate(holes: Int): Body {
        val length = 2.0 * holes + 8.0
        val row = List(holes) { ProfileLoop.Round(Vec2(2.0 * it + 6.0, width / 2), 0.5) }
        return Solids.extrude(Profile(Profile.rectangle(length, width).outer, row), Frame.WORLD, height, "plate").orThrow()
    }

    private data class CutCounts(val pairs: Long, val stopVertices: Long, val vertexOffs: Long, val neared: Long)

    private fun subtractLocalNotch(holes: Int): CutCounts {
        val plate = perforatedPlate(holes)
        val cutter = Solids.extrude(Profile.rectangle(2.0, 4.0, Vec2(1.0, 3.0)), Frame.WORLD, height, "notch").orThrow()
        val pairs0 = BooleanWork.pairs
        val stops0 = ArrangementWork.stopVertices
        val offs0 = ArrangementWork.vertexOffs
        val neared0 = BooleanWork.neared
        val cut = Booleans.subtract(plate, cutter).orThrow()
        val counts = CutCounts(
            BooleanWork.pairs - pairs0,
            ArrangementWork.stopVertices - stops0,
            ArrangementWork.vertexOffs - offs0,
            BooleanWork.neared - neared0,
        )
        val taken = MassProperties.taken(cut, plate, cutter.bounds)
        assertTrue(abs(taken + 2.0 * 4.0 * height) < 1e-6, "expected -32.0 taken, got $taken")
        return counts
    }

    private fun unionLocalBossOnTop(holes: Int): CutCounts {
        val plate = perforatedPlate(holes)
        val bossFrame = Frame(Vec3(0.0, 0.0, height), Vec3.X, Vec3.Y)
        val boss = Solids.extrude(Profile.rectangle(2.0, 4.0, Vec2(1.0, 3.0)), bossFrame, 3.0, "boss").orThrow()
        val pairs0 = BooleanWork.pairs
        val stops0 = ArrangementWork.stopVertices
        val offs0 = ArrangementWork.vertexOffs
        val neared0 = BooleanWork.neared
        val joined = Booleans.union(plate, boss).orThrow()
        val counts = CutCounts(
            BooleanWork.pairs - pairs0,
            ArrangementWork.stopVertices - stops0,
            ArrangementWork.vertexOffs - offs0,
            BooleanWork.neared - neared0,
        )
        val added = MassProperties.taken(joined, plate, boss.bounds)
        assertTrue(abs(added - 2.0 * 4.0 * 3.0) < 1e-6, "expected +24.0 added, got $added")
        return counts
    }

    @Test
    fun localCutScalesWithLocalContactNot1000RemoteHoles() {
        val small = subtractLocalNotch(10)
        assertEquals(small, subtractLocalNotch(1000))
    }

    @Test
    fun localCoplanarUnionScalesWithLocalContactNot1000RemoteHoles() {
        val small = unionLocalBossOnTop(10)
        assertEquals(small, unionLocalBossOnTop(1000))
    }

    @Test
    fun overlappingTreesMatchesOverlappingWithoutRebuildingTrees() {
        val a = Solids.extrude(Profile.rectangle(20.0, 20.0), Frame.WORLD, 4.0, "a").orThrow()
        val b = Solids.extrude(Profile.rectangle(5.0, 5.0, Vec2(2.0, 2.0)), Frame.WORLD, 6.0, "b").orThrow()
        val expected = overlapping(a.faces, b.faces, Tolerance.DEFAULT.linear, Face::extent, Face::extent)
        val treeA = a.faceTree
        val treeB = b.faceTree
        val boxesBefore = BoxTreeWork.boxes
        val actual = overlappingTrees(a.faces, treeA, b.faces, treeB, Tolerance.DEFAULT.linear)
        assertEquals(0L, BoxTreeWork.boxes - boxesBefore)
        assertEquals(expected, actual)
    }
}
