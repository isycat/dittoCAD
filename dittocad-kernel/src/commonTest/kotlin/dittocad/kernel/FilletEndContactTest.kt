package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.FilletRefit
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RollingContacts
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.clearForRefit
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FilletEndContactTest {
    private val fit = Tolerance.DEFAULT.copy(linear = 0.00125)

    private fun disc(): Body {
        val section = listOf(Vec2(0.0, 0.0), Vec2(15.0, 0.0), Vec2(15.0, 9.5), Vec2(14.5, 10.0), Vec2(0.0, 10.0))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.polygon(section), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "disc").orThrow()
    }

    private fun slotted(): Body {
        val centre = Vec2(0.0, -15.17)
        val reach = 0.3 / sqrt(2.0)
        val right = centre + Vec2(reach, reach)
        val left = centre + Vec2(-reach, reach)
        val start = right + Vec2(1.0, -1.0)
        val outline = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(right),
                Segment.ArcTo(left, centre, true),
                Segment.LineTo(left + Vec2(-1.0, -1.0)),
                Segment.LineTo(start),
            ),
        )
        val tool = Solids.extrude(Profile(outline), Frame.WORLD.copy(origin = Vec3.Z * 7.4), 4.0, "slot").orThrow()
        return Booleans.subtract(disc(), tool).orThrow()
    }

    private fun sides(of: Body) = of.edges.filter { edge ->
        val faces = of.facesOn(edge)
        val height = edge.midpoint.z
        val onChamfer = height > 9.5 && height < 10.0
        onChamfer && faces.any { it.surface is Cone } && faces.any { it.surface is Plane }
    }

    private fun full(stock: Body, edge: Edge, radius: Double) = Blends.filletMade(stock, listOf(edge), radius, "round").orThrow()

    @Test
    fun eitherSideOfTheSlotKeepsItsTangentEnd() {
        val stock = slotted()
        val picked = sides(stock)
        assertEquals(2, picked.size)
        picked.forEach { edge ->
            val first = full(stock, edge, 0.5)
            val proof = full(stock, edge, 0.505)
            val step = assertNotNull(FilletRefit(edge, "round").prepare(stock, first, 0.5, fit))
            assertTrue(step.agrees(0.505, proof))
            val shown = assertNotNull(step.at(0.51))
            val expected = full(stock, edge, 0.51)
            assertEquals(expected.faces.map { it.name to it.origins }, shown.faces.map { it.name to it.origins })
            assertEquals(expected.properties.volume, shown.properties.volume, Tolerance.DEFAULT.linear)
            assertEquals(expected.properties.area, shown.properties.area, Tolerance.DEFAULT.linear)
            assertTrue(BodyCheck.findingsSince(shown, listOf(stock), Tolerance.DEFAULT).isEmpty())
        }
    }

    @Test
    fun aLargerBallOnTheSameSpineNoLongerClearsTheLine() {
        val stock = slotted()
        val edge = sides(stock).first()
        val first = full(stock, edge, 0.5)
        val refit = assertNotNull(FilletRefit(edge, "round").prepare(stock, first, 0.5, fit))
        val next = assertNotNull(refit.at(0.505))
        val before = first.faces.single { it.surface is Pipe }
        val after = assertNotNull(next.faceOfName(before.name))
        val contacts = RollingContacts(first, next, setOf(before), fit)
        val line = first.edges.single { it.curve is Line && contacts.holds(before, after, it) }
        val names = setOf(before.name)
        assertFalse(clearForRefit(first, next, names, fit))
        assertTrue(clearForRefit(first, next, names, fit, contacts))
        val larger = (after.surface as Pipe).copy(radius = 0.51)
        val wrong = Face(larger, after.forward, after.loops, after.name, after.origins)
        assertFalse(contacts.holds(before, wrong, line))
    }

    @Test
    fun anotherCapInTheSamePlaceDoesNotCountAsTheHeldEnd() {
        val stock = slotted()
        val edge = sides(stock).first()
        val first = full(stock, edge, 0.5)
        val refit = assertNotNull(FilletRefit(edge, "round").prepare(stock, first, 0.5, fit))
        val next = assertNotNull(refit.at(0.505))
        val before = first.faces.single { it.surface is Pipe }
        val cap = first.facesBeside(before).single { it.surface is Plane && stock.faceOfName(it.name) == null }
        val changed = next.renamed { if (it == cap.name) FaceName("replacement") else it }
        val names = setOf(before.name)
        assertTrue(clearForRefit(first, next, names, fit, RollingContacts(first, next, setOf(before), fit)))
        assertFalse(clearForRefit(first, changed, names, fit, RollingContacts(first, changed, setOf(before), fit)))
    }

    private fun counts() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, MoveWork.cornersRead, CheckWork.faces, Booleans.runs)

    @Test
    fun checkingTheTangentEndReadsOnlyNearbyFaces() {
        val stock = slotted()
        val edge = sides(stock).first()
        fun work(size: Int): List<Long> {
            val others = List(size) { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it") }
            val body = Body(stock.faces + others.flatMap { it.faces })
            val first = full(body, edge, 0.5)
            val proof = full(body, edge, 0.505)
            val before = counts()
            val step = assertNotNull(FilletRefit(edge, "round").prepare(body, first, 0.5, fit))
            assertTrue(step.agrees(0.505, proof))
            val shown = assertNotNull(step.at(0.51))
            val spent = counts().zip(before, Long::minus)
            assertTrue(spent.dropLast(1).all { it > 0L })
            assertEquals(0L, spent.last())
            val last = others.last().faces.last()
            assertSame(last, shown.faceCalled(last.name))
            return spent
        }

        assertEquals(work(10), work(1_000))
    }
}
