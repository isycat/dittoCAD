package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RoundCrossings
import dittocad.kernel.construct.ShoulderRails
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SplineShoulderTest {
    private val fit = Tolerance.DEFAULT
    private val cone = Cone(Frame.WORLD, 1.5, 0.5)
    private val surface = BSplineSurface(
        1,
        2,
        listOf(0.0, 0.0, 1.0, 1.0),
        listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
        listOf(4.0, 0.0).map { z -> listOf(Vec3(3.0, 0.0, z), Vec3(3.0, 3.0, z), Vec3(0.0, 3.0, z)) },
        List(2) { listOf(1.0, sqrt(0.5), 1.0) },
    )
    private val offset = OffsetSurface(surface, -0.5)
    private val rails = ShoulderRails(offset, cone, fit)
    private val barrel = Cylinder(Frame.WORLD.copy(origin = Vec3.X * -2.0), 4.5)
    private val wall = Plane(Frame.fromZ(Vec3.Y * 2.5, Vec3.Y))

    @Test
    fun bothRailsMeetTheTaperAndStayOnTheOffsetAndItsNeighbours() {
        for ((side, direction) in listOf(barrel to Vec3.X, wall to Vec3.Y)) {
            val face = Face(side, true, emptyList(), FaceName("support"))
            val at = Vertex(direction * 2.5 + Vec3.Z * 4.0)
            val cut = assertNotNull(rails.crossing(at, face))
            assertSame(at, cut.startVertex)
            assertEquals(2.0, cut.endVertex.position.z, fit.linear)
            assertTrue(abs(cone.signedDistance(cut.endVertex.position)) <= fit.linear)
            for (p in listOf(at.position, cut.midpoint, cut.endVertex.position)) {
                assertTrue(abs(side.signedDistance(p)) <= fit.linear)
                assertTrue(abs(offset.signedDistance(p)) <= fit.linear)
            }
        }
    }

    @Test
    fun aTrimAwayFromTheBoundaryAndAnAmbiguousCrossingAreLeftAlone() {
        val side = Face(barrel, true, emptyList(), FaceName("barrel"))
        assertNull(rails.crossing(Vertex(Vec3(2.5, 0.0, 3.0)), side))
        val twice = Cone(Frame.fromZ(Vec3(2.5, 0.0, 2.0), Vec3.X), 1.0, 0.5)
        val ambiguous = ShoulderRails(offset, twice, fit)
        assertNull(ambiguous.crossing(Vertex(Vec3(2.5, 0.0, 4.0)), side))
    }

    @Test
    fun matchingEndsDoNotProveTheRailLiesOnTheBarrel() {
        val rows = listOf(0.0, 1.0, -1.0, 0.0).mapIndexed { index, y ->
            surface.net.last().map { it + Vec3(0.0, y, 4.0 - 4.0 * index / 3.0) }
        }
        val bowed = surface.copy(
            degreeU = 3,
            knotsU = List(4) { 0.0 } + List(4) { 1.0 },
            net = rows,
            weights = List(4) { listOf(1.0, sqrt(0.5), 1.0) },
        )
        val off = ShoulderRails(OffsetSurface(bowed, -0.5), cone, fit)
        val side = Face(barrel, true, emptyList(), FaceName("barrel"))
        assertNull(off.crossing(Vertex(Vec3(2.5, 0.0, 4.0)), side))
    }

    @Test
    fun anUnblendedPointedSectorReadsOnlyItsOwnNeighbours() {
        val profile = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(4.0, 0.0), Vec2(0.0, 3.0)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val stock = Solids.revolve(profile, Frame.WORLD, axis, PI / 4, "sector").orThrow()
        val face = stock.faces.single { it.surface is Cone }
        val checks = listOf(10, 1000).map { count ->
            val rest = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val group = Body(stock.faces + rest)
            var seen = 0
            val crossings = RoundCrossings(0.5, fit, emptySet()) { edge -> group.facesOn(edge).also { seen++ } }
            assertSame(group, crossings.joined(group, listOf(listOf(face))))
            assertEquals(face.edges.size, seen)
            seen
        }
        assertEquals(checks.first(), checks.last())
    }
}
