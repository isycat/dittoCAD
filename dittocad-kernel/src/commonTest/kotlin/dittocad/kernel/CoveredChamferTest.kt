package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.CoveredChamfer
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.fail

class CoveredChamferTest {
    private val t = 0.6
    private val bore = 4.0 + t
    private val foot = bore - t * sqrt(2.0)
    private val lip = 5.0 + t * (4 * sqrt(2.0) - sqrt(17.0)) / 3

    private fun bend(wall: Double, name: String): Body {
        val x = 4.0 + wall
        val y = 5.0 + wall * (4 * sqrt(2.0) - sqrt(17.0)) / 3
        val top = 6.0 - wall * (1 + sqrt(17.0)) / 4
        val profile = Profile.polygon(
            listOf(
                Vec2(x, wall),
                Vec2(9.0 - wall, wall),
                Vec2(9.0 - wall, top),
                Vec2(y, y - wall * sqrt(2.0)),
                Vec2(x, x - wall * sqrt(2.0)),
            ),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val right = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val left = Frame(Vec3.Y * (wall - 4.0), -Vec3.X, Vec3.Z)
        val arc = Solids.revolve(profile, right, axis, PI, name).orThrow()
        val a = Solids.extrude(profile, right, 4.0 - wall, "$name.a").orThrow()
        val b = Solids.extrude(profile, left, 4.0 - wall, "$name.b").orThrow()
        return Booleans.union(Booleans.union(arc, a).orThrow(), b).orThrow()
    }

    @Test
    fun theBoreAndSecondTaperMeetBehindThePickedBevel() {
        val outer = bend(0.0, "bend")
        val core = bend(t, "core")
        val inside = core.faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name) }
        val shell = Body(outer.faces + inside)
        val pick = outer.faces.filter { it.surface is Cone }.minBy { (it.surface as Cone).slope }
        val tip = 5.0 + (bore - 5.0 - t * sqrt(17.0)) / 4
        val extra = PI * (lip + 2 * bore) / 3 * (lip - bore) * (tip - foot) / 2
        val expected = checkedProperties(shell).volume - extra
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "other$it").faces }
            val group = Body(outer.faces + others)
            var seen = 0
            val bevel = CoveredChamfer(t, Tolerance.DEFAULT) { edge ->
                seen++
                group.facesOn(edge)
            }
            val cut = assertNotNull(bevel.cut(pick, "corner") { shell })
            assertSame(pick, cut.faceCalled(pick.name))
            assertEquals(2, cut.shells.size)
            assertNear(expected, checkedProperties(cut).volume)
            seen
        }
        assertEquals(listOf(4, 4), counts)
        val thinner = CoveredChamfer(t / 2, Tolerance.DEFAULT, outer::facesOn)
        assertNull(thinner.cut(pick, "open") { fail("The offsets leave an opening") })
    }
}
