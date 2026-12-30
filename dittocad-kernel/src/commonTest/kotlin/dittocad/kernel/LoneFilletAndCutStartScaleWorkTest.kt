package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.CutStart
import dittocad.kernel.construct.CutStartWork
import dittocad.kernel.construct.LoneFillet
import dittocad.kernel.construct.LoneFilletWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.facesMeeting
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LoneFilletAndCutStartScaleWorkTest {
    private fun filletedWithUnrelatedBoxes(extraCount: Int): Pair<Body, Face> {
        val block = Solids.box(Vec3(10.0, 10.0, 10.0), "blk", Frame.WORLD, Tolerance.DEFAULT).orFail()
        val edge = block.edges.first { abs(it.startVertex.position.z - 10.0) < 1e-6 && abs(it.endVertex.position.z - 10.0) < 1e-6 }
        val filleted = Blends.fillet(block, listOf(edge), 1.5, "fillet", Tolerance.DEFAULT).orFail()
        val roundFace = filleted.faces.first { it.surface is Cylinder }
        val faces = ArrayList<Face>(filleted.faces.size + extraCount * 6)
        faces += filleted.faces
        for (i in 1..extraCount) {
            val frame = Frame(Vec3(20.0 + i * 5.0, 0.0, 0.0), Vec3.X, Vec3.Y)
            faces += Solids.box(Vec3(2.0, 2.0, 2.0), "extra$i", frame, Tolerance.DEFAULT).orFail().faces
        }
        val body = Body(faces)
        body.facesOf
        body.facesAt
        return body to roundFace
    }

    private fun pipeWithUnrelatedCylinders(extraCount: Int): Pair<Body, Body> {
        val outer = Solids.cylinder(10.0, 20.0, "out", Frame.WORLD, Tolerance.DEFAULT).orFail()
        val inner = Solids.cylinder(6.0, 20.0, "in", Frame.WORLD, Tolerance.DEFAULT).orFail()
        val pipe = Booleans.subtract(outer, inner, Tolerance.DEFAULT).orFail()
        val faces = ArrayList<Face>(pipe.faces.size + extraCount * 3)
        faces += pipe.faces
        for (i in 1..extraCount) {
            val frame = Frame(Vec3(30.0 + i * 10.0, 0.0, 0.0), Vec3.X, Vec3.Y)
            faces += Solids.cylinder(2.0, 5.0, "extra$i", frame, Tolerance.DEFAULT).orFail().faces
        }
        val target = Body(faces)
        target.facesMeeting(pipe.bounds, Tolerance.DEFAULT.linear)
        val tool = Solids.box(Vec3(8.0, 4.0, 4.0), "tool", Frame(Vec3(6.0, -2.0, 8.0), Vec3.X, Vec3.Y), Tolerance.DEFAULT).orFail()
        return target to tool
    }

    @Test
    fun loneFilletRebuildCountStaysConstantFromTenToThousandUnrelatedShells() {
        val (small, smallRound) = filletedWithUnrelatedBoxes(10)
        val (large, largeRound) = filletedWithUnrelatedBoxes(1_000)
        val smallInfo = Rounds.roundOf(small, smallRound.name, Tolerance.DEFAULT)
        val largeInfo = Rounds.roundOf(large, largeRound.name, Tolerance.DEFAULT)
        assertNotNull(smallInfo)
        assertNotNull(largeInfo)

        val smallBefore = LoneFilletWork.facesRebuilt
        val smallMade = LoneFillet(small, mapOf(smallRound.name to smallInfo), Tolerance.DEFAULT).removed(smallRound)
        val smallRebuilt = LoneFilletWork.facesRebuilt - smallBefore

        val largeBefore = LoneFilletWork.facesRebuilt
        val largeMade = LoneFillet(large, mapOf(largeRound.name to largeInfo), Tolerance.DEFAULT).removed(largeRound)
        val largeRebuilt = LoneFilletWork.facesRebuilt - largeBefore

        assertNotNull(smallMade)
        assertNotNull(largeMade)
        assertEquals(small.faces.size - 1, smallMade.faces.size)
        assertEquals(large.faces.size - 1, largeMade.faces.size)
        assertTrue(abs(MassProperties.of(smallMade).volume - (1_000.0 + 10 * 8.0)) < 1e-3)
        assertTrue(smallRebuilt > 0L)
        assertEquals(smallRebuilt, largeRebuilt, "Expected constant rebuilt face count across 10 vs 1,000 unrelated shells")
    }

    @Test
    fun cutStartTargetFaceChecksStayConstantFromTenToThousandUnrelatedCylinders() {
        val (smallTarget, smallTool) = pipeWithUnrelatedCylinders(10)
        val (largeTarget, largeTool) = pipeWithUnrelatedCylinders(1_000)
        val start = Frame.fromZ(Vec3(6.0, 0.0, 10.0), Vec3.X)

        val smallBefore = CutStartWork.targetFacesChecked
        val smallBehind = CutStart.behind(smallTarget, smallTool, start, Tolerance.DEFAULT)
        val smallChecked = CutStartWork.targetFacesChecked - smallBefore

        val largeBefore = CutStartWork.targetFacesChecked
        val largeBehind = CutStart.behind(largeTarget, largeTool, start, Tolerance.DEFAULT)
        val largeChecked = CutStartWork.targetFacesChecked - largeBefore

        assertNotNull(smallBehind)
        assertNotNull(largeBehind)
        assertTrue(abs(smallBehind - largeBehind) < 1e-9)
        assertTrue(smallChecked > 0L)
        assertEquals(smallChecked, largeChecked, "Expected constant target face checks across 10 vs 1,000 unrelated cylinders")
    }
}
