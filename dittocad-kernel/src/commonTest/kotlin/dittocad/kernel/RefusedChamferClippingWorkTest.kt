package dittocad.kernel

import dittocad.kernel.blend.CutOnwardWork
import dittocad.kernel.blend.Wedge
import dittocad.kernel.blend.WholeRound
import dittocad.kernel.blend.endsStanding
import dittocad.kernel.blend.lessPast
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RefusedChamferClippingWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun lessPastSkipsBooleanWhenToolLiesEntirelyBehindPlane() {
        val tool = Solids.box(Vec3(2.0, 2.0, 2.0), "tool").orThrow()
        val planeAhead = Plane(Frame.fromZ(Vec3(0.0, 0.0, 5.0), Vec3.Z))
        val before = BooleanWork.runs
        val emptied = tool.lessPast(planeAhead, Vec3.Z, "past", fit)
        assertEquals(before, BooleanWork.runs, "tool strictly behind plane must not run a Boolean")
        assertTrue(emptied.isEmpty)

        val planeBehind = Plane(Frame.fromZ(Vec3(0.0, 0.0, -5.0), Vec3.Z))
        val kept = tool.lessPast(planeBehind, Vec3.Z, "past", fit)
        assertEquals(before, BooleanWork.runs, "tool strictly in front of plane must not run a Boolean")
        assertEquals(tool.properties.volume, kept.properties.volume, fit.linear)

        val cutPlane = Plane(Frame.fromZ(Vec3(0.0, 0.0, 1.0), Vec3.Z))
        val split = tool.lessPast(cutPlane, Vec3.Z, "past", fit)
        assertEquals(4.0, split.properties.volume, fit.linear)
    }

    @Test
    fun wholeRoundClipSkipsBooleansForDisjointAndEnclosedTools() {
        val tool = Solids.box(Vec3(2.0, 2.0, 2.0), "tool", Frame(Vec3(-1.0, -1.0, -1.0), Vec3.X, Vec3.Y)).orThrow()
        val surfaces = listOf(
            Cylinder(Frame.WORLD, 5.0),
            Sphere(Frame.WORLD, 5.0),
            Cone(Frame.WORLD, 6.0, 0.5),
        )
        val before = BooleanWork.runs
        surfaces.forEach { surface ->
            val keptInside = WholeRound.clip(tool, surface, keepInside = true, "past", fit)
            val cutInside = WholeRound.clip(tool, surface, keepInside = false, "past", fit)
            assertEquals(tool.properties.volume, keptInside.properties.volume, fit.linear)
            assertTrue(cutInside.isEmpty)
        }
        val farTool = Solids.box(Vec3(2.0, 2.0, 2.0), "far", Frame(Vec3(20.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        surfaces.forEach { surface ->
            val cutOutside = WholeRound.clip(farTool, surface, keepInside = true, "past", fit)
            val keptOutside = WholeRound.clip(farTool, surface, keepInside = false, "past", fit)
            assertTrue(cutOutside.isEmpty)
            assertEquals(farTool.properties.volume, keptOutside.properties.volume, fit.linear)
        }
        assertEquals(before, BooleanWork.runs, "enclosed and disjoint WholeRound clips must run zero Booleans")

        val straddling = Cylinder(Frame.WORLD, 1.0)
        val clipped = WholeRound.clip(tool, straddling, keepInside = true, "past", fit)
        val direct = Booleans.intersect(tool, WholeRound.solid(straddling, tool, "past", fit), fit).orThrow()
        assertEquals(direct.properties.volume, clipped.properties.volume, fit.linear)
    }

    @Test
    fun endsStandingScalesIndependentlyOfUnrelatedBoxes() {
        val small = endsStandingChecks(10)
        val large = endsStandingChecks(1_000)
        assertTrue(small > 0L)
        assertEquals(small, large, "endsStanding must walk only changed faces, not unrelated boxes")
    }

    private fun endsStandingChecks(unrelatedCount: Int): Long {
        val box = Solids.box(Vec3(4.0, 4.0, 4.0), "main").orThrow()
        val extras = List(unrelatedCount) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "extra$i", Frame(Vec3(10.0 + 2.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val stock = Body(box.faces + extras.flatMap { it.faces })
        val edge = box.edges.first()
        val sides = stock.facesOn(edge)
        val wedge = Wedge(edge, sides[0], sides[1], edge.startVertex.position to edge.endVertex.position, 0.5, null)
        val blendName = FaceName("chamfer[a|b]")
        val cap = Face(sides[0].surface, sides[0].forward, sides[0].loops, FaceName("${blendName.value}.top"))
        val cut = carriedBody(stock, emptyMap(), listOf(cap))
        val before = CutOnwardWork.faceChecks
        val standing = stock.endsStanding(cut, listOf(wedge), { blendName }, fit)
        val checks = CutOnwardWork.faceChecks - before
        assertEquals(1, standing.size)
        return checks
    }
}
