package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/** A shaft with a round groove, the wall on one side of the groove drafted: the wall on the other side lies in line with it. */
class DraftBesideAGrooveTest {
    @Test
    fun theGrooveStaysWhereverTheShaftLies() {
        val section = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(10.0, 0.0)),
                    Segment.LineTo(Vec2(10.0, 12.0)),
                    Segment.ArcTo(Vec2(10.0, 18.0), Vec2(10.0, 15.0), false),
                    Segment.LineTo(Vec2(10.0, 30.0)),
                    Segment.LineTo(Vec2(0.0, 30.0)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val shaft = Solids.revolve(section, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "s").orThrow()
        val wall = shaft.faces.single { it.bounds.min.z > 17.0 && it.bounds.min.z < 19.0 }.name
        for (by in PLACES) {
            val there = Body(shaft.transformed(by).faces.map { Face(it.surface, it.forward, it.loops, it.name, it.origins) })
            for (pull in listOf(Vec3.Z, -Vec3.Z)) {
                val made = Shells.draft(there, setOf(wall), ANGLE, Frame.fromZ(by.point(Vec3.Z * 30.0), by.direction(pull))).orThrow()
                assertEquals(shaft.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "$pull")
                assertEquals(1, made.faces.count { it.surface is Torus }, "$pull")
                assertEquals(emptyList(), BodyCheck.findings(made), "$pull")
                val edge = made.faceCalled(wall)!!.edges.map { by.inverse().point(it.startVertex.position) }.minBy { it.z }
                val out = hypot(edge.x, edge.y) - 10.0
                assertNear((30.0 - edge.z) * tan(ANGLE), abs(out), relative = 1e-6, what = "$pull")
            }
        }
    }

    private companion object {
        const val ANGLE = 0.05
        val PLACES = listOf(
            Transform.IDENTITY,
            Transform.rotation(Vec3(3.0, 1.0, 2.0), 0.7, Vec3(1.0, 2.0, 0.5).normalized()),
            Transform.translation(Vec3(700.3, -500.1, 509.7)),
        )
    }
}
