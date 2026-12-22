package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundOpening
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClosingFilletsTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5
    private val plate = run {
        val start = Vec2(0.0, 0.0)
        val sides = listOf(
            Segment.LineTo(Vec2(10.0, 0.0)),
            Segment.LineTo(Vec2(10.0, 5.5)),
            Segment.ArcTo(Vec2(9.5, 6.0), Vec2(9.5, 5.5), true),
            Segment.LineTo(Vec2(0.0, 6.0)),
            Segment.LineTo(start),
        )
        val solid = Solids.extrude(Profile(ProfileLoop.Path(start, sides)), Frame.WORLD, 8.0, "plate").orThrow()
        val drill = cylinder(1.0, 8.0, Frame(Vec3(5.0, -1.0, 4.0), Vec3.Z, Vec3.X))
        val bored = Booleans.subtract(solid, drill, fit).orThrow()
        val arc = bored.faces.single { (it.surface as? Cylinder)?.radius == wall }
        val controls = listOf(Vec3(10.0, 5.5, 0.0), Vec3(10.0, 6.0, 0.0), Vec3(9.5, 6.0, 0.0))
        val surface = BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 8.0, 8.0),
            controls.map { listOf(it, it + Vec3.Z * 8.0) },
            listOf(1.0, sqrt(0.5), 1.0).map { listOf(it, it) },
        )
        Body(bored.faces.map { if (it === arc) Face(surface, true, it.loops, it.name) else it })
    }
    private val top = plate.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).y > 0.0 }

    @Test
    fun aClosingSplineRoundLeavesTheSleeveAtFullThickness() {
        assertTrue(BodyCheck.findings(plate, fit).isEmpty())
        val made = Shells.shell(plate, wall, setOf(top.name), "shell", fit).orThrow()
        checkShell(made)
    }

    private fun checkShell(made: Body) {
        assertTrue(BodyCheck.findingsSince(made, listOf(plate), fit).isEmpty())
        val cavity = (9.0 * 7.0 - PI * 1.5 * 1.5) * 5.5
        assertEquals(cavity, plate.properties.volume - made.properties.volume, fit.linear)
    }

    @Test
    fun aRoundThatStillHasWidthCannotBeCollapsed() {
        assertNull(RoundOpening(plate, wall / 2, fit).opened(setOf(top.name), "shell"))
    }

    @Test
    fun unrelatedSolidsDoNotAddRimVisits() {
        fun visits(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val stock = Body(plate.faces + others)
            var visits = 0
            val opened = RoundOpening(stock, wall, fit) {
                visits++
                stock.facesBeside(it)
            }.opened(setOf(top.name), "shell")
            val made = assertNotNull(opened)
            assertEquals(others.size, made.faces.count { it.name.value.startsWith("box") })
            return visits
        }
        assertEquals(visits(10), visits(1000))
    }
}
