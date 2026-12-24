package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RoundCrossings
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperSection
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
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

class RoundCrossingsTest {
    private val fit = Tolerance.DEFAULT
    private val cone = Cone(Frame.WORLD, 3.75, 0.75)
    private val taper = TaperSection(cone, fit)
    private val torus = Torus(Frame.WORLD, 5.0, 1.0)
    private val round = Cylinder(Frame.fromZ(Vec3.Y * 2.0, Vec3.X), 1.0)
    private val joint = Circle(Frame.WORLD.copy(origin = Vec3.Z * 0.6), 4.2)

    @Test
    fun bothEndsMeetTheConeAndEachOther() {
        for (sign in listOf(-1.0, 1.0)) {
            val foot = Vertex(Vec3(sign * sqrt(21.0), 2.0, 1.0))
            val at = assertNotNull(taper.at(joint, round, foot.position))
            assertEquals(sign * sqrt(16.2), at.position.x, fit.linear)
            assertEquals(1.2, at.position.y, fit.linear)
            assertTrue(abs(cone.signedDistance(at.position)) <= fit.linear)
            val point = assertNotNull(taper.at(Line(Vec3.Y, Vec3.X), foot.position))
            assertTrue(abs(cone.signedDistance(point.position)) <= fit.linear)
            assertTrue(abs(round.signedDistance(point.position)) <= fit.linear)
            val seam = assertNotNull(taper.mitre(torus, round, foot, at))
            assertSame(foot, seam.startVertex)
            assertSame(at, seam.endVertex)
            val points = listOf(foot.position, seam.midpoint, at.position)
            assertTrue(points.all { abs(round.signedDistance(it)) <= fit.linear })
            assertTrue(points.all { abs(torus.signedDistance(it)) <= fit.linear })
        }
    }

    @Test
    fun anOutsideOrTangentRailCannotSupplyTwoEnds() {
        assertNull(taper.at(Line(Vec3.Y * cone.radius, Vec3.X), Vec3.X))
        assertNull(taper.at(Line(Vec3.Y * 4.0, Vec3.X), Vec3.X))
        assertNull(taper.at(joint, round, Vec3.Y))
    }

    @Test
    fun anUnroundedSectorChecksOnlyItsOwnRim() {
        val profile = Profile.polygon(listOf(Vec2(1.0, 0.0), Vec2(4.0, 0.0), Vec2(3.0, 3.0), Vec2(1.0, 3.0)))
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
