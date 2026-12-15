package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundSupport
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.resizedAtTrims
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RoundSupportTest {
    @Test
    fun aTrimmedRoundMovesWithItsWallInEitherDirection() {
        val part = sample(3.0, 1.0)
        val wall = top(part).name
        val round = part.faces.single { (it.surface as? Cylinder)?.radius == 1.0 }.name
        val turn = Transform.rotation(Vec3.X + Vec3.Y + Vec3.Z, PI / 7)
        val body = part.transformed(turn)
        listOf(-0.05, 0.05).forEach { by ->
            val rebuilt = sample(3.0 + by, 1.0)
            val direct = assertNotNull(RoundSupport(body, Tolerance.DEFAULT).moved(wall, by))
            val made = Shells.moveFace(body, wall, by).orThrow()
            listOf(direct, made).forEach { result ->
                assertEquals(emptyList(), BodyCheck.findings(result))
                assertEquals(1.0, (assertNotNull(result.faceCalled(round)).surface as Cylinder).radius)
                assertEquals(MassProperties.of(rebuilt).volume, MassProperties.of(result).volume, Tolerance.DEFAULT.linear)
            }
        }
        assertNull(RoundSupport(body, Tolerance.DEFAULT).moved(wall, 3.0))
    }

    @Test
    fun onlyEdgesAtTheMovingPatchAreRemade() {
        val part = sample(3.0, 1.0)
        val wall = top(part).name
        val size = Vec3(1.0, 1.0, 1.0)
        fun work(count: Int): Long {
            val others = (1..count).flatMap { i ->
                Solids.box(size, "box$i", Frame(Vec3.X * (2.0 * i), Vec3.X, Vec3.Y)).orThrow().faces
            }
            val body = Body(part.faces + others)
            val before = RoundWork.supportEdges
            val made = assertNotNull(RoundSupport(body, Tolerance.DEFAULT).moved(wall, 0.05))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return RoundWork.supportEdges - before
        }
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1000))
    }

    @Test
    fun aRailCrossesTheShoulderOfASteppedBore() {
        val part = stepped(3.0, 1.0)
        val wall = top(part).name
        val round = part.faces.single { (it.surface as? Cylinder)?.radius == 1.0 }.name
        val resized = Rounds.resize(part, setOf(round), 2.0).orThrow()
        for (by in listOf(-0.05, 0.05)) {
            val moved = Shells.moveFace(part, wall, by).orThrow()
            val expected = stepped(3.0 + by, 2.0)
            val one = Shells.shiftFace(resized, wall, Vec3.Z * by).orThrow()
            val other = Rounds.resize(moved, setOf(round), 2.0).orThrow()
            listOf(one, other).forEach { made ->
                assertEquals(emptyList(), BodyCheck.findings(made))
                assertEquals(2.0, (assertNotNull(made.faceCalled(round)).surface as Cylinder).radius)
                assertEquals(expected.faces.size, made.faces.size)
                assertEquals(MassProperties.of(expected).volume, MassProperties.of(made).volume, Tolerance.DEFAULT.linear)
            }
        }
    }

    @Test
    fun resizingVisitsOnlyTheRoundAndItsTrims() {
        val part = stepped(3.0, 1.0)
        val face = part.faces.single { (it.surface as? Cylinder)?.radius == 1.0 }
        fun work(count: Int): Long {
            val boxes = (1..count).flatMap { i ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", Frame(Vec3.X * (2.0 * i), Vec3.X, Vec3.Y)).orThrow().faces
            }
            val body = Body(part.faces + boxes)
            val before = RoundWork.trimEdges
            val made = assertNotNull(Rounds.resizedAtTrims(body, setOf(face.name), 2.0, Tolerance.DEFAULT))
            assertSame(boxes.last(), made.faceCalled(boxes.last().name))
            return RoundWork.trimEdges - before
        }
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1000))
    }

    private fun stepped(height: Double, radius: Double): Body {
        val axis = Frame(Vec3(0.0, -1.0, 0.0), Vec3.Z, Vec3.X)
        val tool = Solids.cylinder(5.5, 3.5, "step", axis).orThrow()
        return Booleans.subtract(sample(height, radius), tool).orThrow()
    }

    private fun top(body: Body) = body.faces.single { it.surface is Plane && it.normalAtMiddleOf(it.edges.first()).z > 0.0 }

    private fun sample(height: Double, radius: Double): Body {
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(4.0, 0.0)),
                    Segment.LineTo(Vec2(4.0, height - radius)),
                    Segment.ArcTo(Vec2(4.0 - radius, height), Vec2(4.0 - radius, height - radius), true),
                    Segment.LineTo(Vec2(0.0, height)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val frame = Frame(Vec3(-8.0, 0.0, 0.0), Vec3.Y, Vec3.Z)
        val part = Solids.extrude(profile, frame, 7.0, "bar").orThrow()
        val axis = Frame(Vec3(0.0, -1.0, 0.0), Vec3.Z, Vec3.X)
        val tool = Solids.cylinder(5.0, 6.0, "bore", axis).orThrow()
        return Booleans.subtract(part, tool).orThrow()
    }
}
