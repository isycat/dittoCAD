package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.hollowUnderRidges
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RidgeWallsTest {
    private val tolerance = Tolerance.DEFAULT
    private val wall = 0.5
    private val diagonal = 30.0

    private fun clipped(start: Vec2, roof: List<Segment>): Body {
        val hexagon = listOf(Vec2(10.0, 0.0), Vec2(5.875, 5.5), Vec2(-5.875, 5.5), Vec2(-10.0, 0.0), Vec2(-6.25, -5.0), Vec2(6.25, -5.0))
        val stock = Solids.extrude(Profile.polygon(hexagon), Frame.WORLD.copy(origin = -Vec3.Z), 12.0, "bar").orThrow()
        val path = roof + listOf(Segment.LineTo(Vec2(-6.0, roof.last().end.y)), Segment.LineTo(Vec2(-6.0, 0.0)), Segment.LineTo(start))
        val frame = Frame(Vec3(-11.0, 0.0, 0.0), Vec3.Y, Vec3.Z)
        val cutter = Solids.extrude(Profile(ProfileLoop.Path(start, path)), frame, 22.0, "cut").orThrow()
        return Booleans.intersect(stock, cutter, tolerance).orThrow()
    }

    private fun groove() = clipped(
        Vec2(5.0, 0.0),
        listOf(
            Segment.LineTo(Vec2(5.0, 2.0)),
            Segment.LineTo(Vec2(3.4, 3.2)),
            Segment.ArcTo(Vec2(3.0, 4.0), Vec2(4.0, 4.0), false),
            Segment.LineTo(Vec2(3.0, 6.0)),
            Segment.ArcTo(Vec2(3.4, 6.8), Vec2(4.0, 6.0), false),
            Segment.LineTo(Vec2(5.0, 8.0)),
            Segment.LineTo(Vec2(5.0, 10.0)),
        ),
    )

    private fun checkOpening(body: Body, y: Double, z: Double, volume: Double, shells: Int) {
        val pick = Vec3(0.0, y, z)
        val face = body.faces.single { it.surface is Plane && it.bounds.center.distanceTo(pick) <= tolerance.linear }
        val shell = Shells.shell(body, wall, setOf(face.name), "shell").orThrow()
        assertEquals(shells, shell.shells.size)
        assertEquals(volume, checkedProperties(body).volume - checkedProperties(shell).volume, tolerance.linear * diagonal * diagonal)
    }

    @Test
    fun aTangentSlotRunsStraightOutUntilTheSidePlanes() {
        val body = groove()

        // The width at height y is 18.75 - 1.5 |y|, integrated between the floor and the parallel lines and arcs.
        checkOpening(body, 3.0, 5.0, 1128.92321843358, 1)
        checkOpening(body, 4.2, 2.6, 1124.40915593358, 1)
        checkOpening(body, 4.2, 7.4, 1124.40915593358, 1)
    }

    @Test
    fun aRoundOpeningSweepsToItsInnerRadius() {
        val body = groove()
        body.faces.filter { it.surface is Cylinder }.also { assertEquals(2, it.size) }.forEach { round ->
            val made = Shells.shell(body, wall, setOf(round.name), "shell").orThrow()

            // The open annular sector between radii 1 and 1.5 spans asin(0.8), bounded on both sides by the same planes.
            val hollow = checkedProperties(body).volume - checkedProperties(made).volume
            assertEquals(1122.63760220203, hollow, tolerance.linear * diagonal * diagonal)
            assertEquals(2, made.facesCalled(round.name).size)
        }
    }

    @Test
    fun theEndWallClipsAnArcAndCoversItsTangentFlat() {
        val body = clipped(
            Vec2(5.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(5.0, 2.0)),
                Segment.LineTo(Vec2(3.4, 3.2)),
                Segment.ArcTo(Vec2(3.0, 4.0), Vec2(4.0, 4.0), false),
                Segment.LineTo(Vec2(3.0, 4.2)),
            ),
        )
        checkOpening(body, 3.0, 4.1, 412.316376372969, 2)
        val round = body.faces.single { it.surface is Cylinder }
        val made = Shells.shell(body, wall, setOf(round.name), "shell").orThrow()
        val volume = checkedProperties(body).volume - checkedProperties(made).volume
        assertEquals(418.442317377298, volume, tolerance.linear * diagonal * diagonal)
    }

    @Test
    fun theSidesMeetBelowANarrowOpening() {
        val body = clipped(
            Vec2(2.7, 0.0),
            listOf(Segment.LineTo(Vec2(5.0, 4.6)), Segment.LineTo(Vec2(5.0, 5.4)), Segment.LineTo(Vec2(2.7, 10.0))),
        )
        checkOpening(body, 5.0, 5.0, 1129.71755460228, 2)
    }

    @Test
    fun onlyTheRulingsOfTheSelectedBarAreRead() {
        val body = groove()
        val open = body.faces.single { it.surface is Plane && abs(it.bounds.center.y - 3.0) <= tolerance.linear }
        val wanted = body.edges.toSet()

        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(diagonal, 2.0 * it, 0.0), "box$it") }
            val group = Body(body.faces + others.flatMap { it.faces })
            var hits = 0
            val made = hollowUnderRidges(body, open.name, wall, "shell", tolerance) { edge ->
                check(edge in wanted)
                hits++
                group.facesOn(edge)
            }
            val volume = checkedProperties(assertNotNull(made)).volume
            assertEquals(1128.92321843358, body.properties.volume - volume, tolerance.linear * diagonal * diagonal)
            check(hits > 0)
            return hits
        }
        assertEquals(reads(10), reads(1000))
    }

    @Test
    fun openEndsAndCollapsedFloorsDoNotUseTheSection() {
        val body = groove()
        val roof = body.faces.filter { it.surface is Plane && abs(it.bounds.center.y - 3.0) <= tolerance.linear }.single()
        val side = assertNotNull(body.faces.firstOrNull { it.edges.size > roof.edges.size })
        assertNull(hollowUnderRidges(body, roof.name, 5.0, "thick", tolerance))
        assertNull(hollowUnderRidges(body, side.name, wall, "side", tolerance))
    }
}
