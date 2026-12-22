package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundStrip
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ConsumedStripTest {
    private val radius = 0.25
    private val height = 1.0
    private val half = 3.0
    private val length = 12.0
    private val cut = 5.0
    private val linear = Tolerance.DEFAULT.linear

    private fun plate(): Body {
        val start = Vec2(0.0, -half)
        val outline = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(length, -half)),
                Segment.ArcTo(Vec2(length, half), Vec2(length, 0.0), true),
                Segment.LineTo(Vec2(0.0, half)),
                Segment.ArcTo(start, Vec2(0.0, 0.0), true),
            ),
        )
        val blank = Solids.extrude(Profile(outline), Frame.WORLD, height, "plate").orThrow()
        return listOf(0.0, height).fold(blank) { body, z ->
            val rim = body.edges.filter { edge ->
                listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { abs(it.z - z) <= linear }
            }
            Blends.fillet(body, rim, radius, if (z == height) "top" else "bottom").orThrow()
        }
    }

    private fun openRim(): Body {
        val tool = cylinder(cut, 3 * height, Frame(Vec3(0.0, 0.0, -height), Vec3.Y, -Vec3.X), "stop")
        return Booleans.subtract(plate(), tool).orThrow()
    }

    private fun resized(body: Body, to: Double): Body {
        val top = body.faces.single { face ->
            val turn = face.surface as? Torus
            turn != null && turn.frame.origin.x > 0.5 * length && turn.frame.origin.z > 0.5 * height
        }
        val made = Rounds.resize(body, setOf(top.name), to).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        return made
    }

    @Test
    fun draggingTheOpenRoundKeepsItsMiddleAndItsOppositeRadius() {
        val rim = openRim()
        val larger = 1.25
        val by = (radius - larger) * (sqrt(2.0) - 1.0)
        val top = rim.faces.single { face ->
            val turn = face.surface as? Torus
            turn != null && turn.frame.origin.x > length / 2 && turn.frame.origin.z > height / 2
        }
        val made = Shells.moveFace(rim, top.name, by).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        val moved = assertNotNull(made.faceCalled(top.name))
        val normal = (Vec3.X + Vec3.Z).normalized()
        val centre = Vec3(length + half - radius, 0.0, height - radius)
        val point = centre + normal * (radius + by)
        assertEquals(Containment.INSIDE, moved.locate(point, Tolerance.DEFAULT))
        assertNear(0.0, moved.surface.signedDistance(point), linear)
        assertNear(larger, (moved.surface as Torus).minor, linear)
        val lower = made.faces.mapNotNull { it.surface as? Torus }.single { it != moved.surface }
        assertNear(radius, lower.minor, linear)
    }

    @Test
    fun theTwoRoundsMeetAlongTheSidesAndAroundTheEnd() {
        val larger = 1.25
        val made = resized(openRim(), larger)
        // The arcs about (2.75, 0.25) and (1.75, -0.25) intersect at (2.95, 0.10) within both quarter turns.
        val y = 2.95
        val z = 0.10
        val x = sqrt(cut * cut - y * y)
        val straight = made.edges.filter { edge ->
            edge.curve is Line && made.facesOn(edge).all { it.surface is Cylinder }
        }
        assertEquals(2, straight.size)
        listOf(-y, y).forEach { side ->
            val edge = straight.single { abs(it.midpoint.y - side) <= linear }
            val ends = listOf(edge.startVertex.position, edge.endVertex.position).sortedBy { it.x }
            assertNear(Vec3(x, side, z), ends.first(), linear)
            assertNear(Vec3(length, side, z), ends.last(), linear)
            val radii = made.facesOn(edge).map { (it.surface as Cylinder).radius }.sorted()
            assertNear(radius, radii.first())
            assertNear(larger, radii.last())
        }
        val turn = made.edges.single { edge ->
            edge.curve is Circle && made.facesOn(edge).all { it.surface is Torus }
        }
        assertNear(Vec3(length + y, 0.0, z), turn.midpoint, linear)
    }

    @Test
    fun aWallWithWidthLeftStaysOnBothOpenAndClosedRims() {
        val larger = 0.5
        listOf(openRim() to 1, plate() to 2).forEach { (body, count) ->
            val made = resized(body, larger)
            val sides = made.faces.mapNotNull { it.surface as? Cylinder }
            assertEquals(2, sides.count { abs(it.radius - radius) <= linear })
            assertEquals(2, sides.count { abs(it.radius - larger) <= linear })
            val walls = made.faces.filter { face ->
                val wall = face.surface as? Cylinder
                wall != null && abs(wall.radius - half) <= linear
            }
            assertEquals(count, walls.size)
            walls.forEach { wall ->
                val ends = wall.edges.flatMap { listOf(it.startVertex.position.z, it.endVertex.position.z) }
                assertNear(radius, ends.min())
                assertNear(height - larger, ends.max())
            }
        }
    }

    @Test
    fun onlyStripFacesAreReadWhenJoiningTheRims() {
        val rim = openRim()
        val larger = resized(rim, 1.25)
        val cap = rim.faces.single { face ->
            val wall = face.surface as? Cylinder
            wall != null && abs(wall.radius - cut) <= linear
        }
        val ends = cap.edges.filter { it.curve is Line && abs(it.midpoint.z - height / 2) <= linear }
        assertEquals(2, ends.size)
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (height + it * 2.0), "away$it").faces }
            val combined = Body(rim.faces + far)
            var reads = 0
            val change = RoundStrip(combined, { face ->
                reads++
                larger.faceCalled(face.name)?.surface ?: face.surface
            }, Tolerance.DEFAULT) { edge ->
                abs(edge.midpoint.z - height / 2) <= linear && edge.curve is Line
            }
            val placed = assertNotNull(change.of(ends)).second
            assertEquals(3, placed.edges.size)
            assertTrue(placed.edges.all { seam -> larger.edges.any { it.midpoint.distanceTo(seam.midpoint) <= linear } })
            reads
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
