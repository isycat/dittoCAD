package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClosedPocketMoveTest {
    private val wall = FaceName("angle.side3")

    private fun angle(): Body {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 4.0), Vec2(6.0, 4.0), Vec2(6.0, 10.0), Vec2(0.0, 10.0))
        return Solids.extrude(Profile.polygon(outline), Frame.WORLD, 10.0, "angle").orThrow()
    }

    private fun cube() = box(1.0, 1.0, 1.0, Vec3(4.0, 6.0, 4.0), "cube")

    private fun channel(): Body {
        val along = (Vec3.X - Vec3.Y).normalized()
        val across = (Vec3.X + Vec3.Y).normalized()
        val frame = Frame(Vec3(3.6, 5.4, 4.0) - across * 0.2, along, across)
        return Solids.box(Vec3(6.22, 0.4, 2.0), "channel", frame).orThrow()
    }

    private fun checkMove(tool: Body, distance: Double, volume: Double, faces: Int? = null) {
        val part = Booleans.subtract(angle(), tool).orThrow()
        assertEquals(2, part.shells.size)
        val slab = box(distance, 6.0, 10.0, Vec3(6.0 - distance, 4.0, 0.0), "slab")
        val expected = checkedProperties(Booleans.subtract(part, slab).orThrow())
        assertNear(volume, expected.volume)
        val moved = Shells.moveFace(part, wall, -distance).orThrow()
        val shifted = Shells.shiftFace(part, wall, Vec3.X * -distance).orThrow()
        listOf(moved, shifted).forEach { made ->
            val actual = checkedProperties(made)
            assertNear(volume, actual.volume)
            assertNear(expected.area, actual.area)
            assertEquals(1, made.shells.size)
            if (faces != null) assertEquals(faces, made.faces.size)
        }
    }

    @Test
    fun aPocketCutHalfwayOpensAndOnePassedWholeDisappears() {
        checkMove(cube(), 1.5, 669.5)
        checkMove(cube(), 2.2, 628.0, faces = 8)
    }

    @Test
    fun aTallPocketLosesOnlyWhatTheWallPasses() {
        checkMove(box(3.0, 1.0, 8.0, Vec3(2.0, 6.0, 1.0), "tall"), 2.2, 613.6)
    }

    @Test
    fun aSlantingChannelOpensEvenWhenBothEndsStayInside() {
        // The channel's centre line meets y = 4 at x = 5. Each side loses the same length on average.
        listOf(1.5, 2.2).forEach { distance ->
            val removed = (distance - 1.0) * sqrt(2.0)
            checkMove(channel(), distance, 760.0 - 60.0 * distance - (6.22 - removed) * 0.4 * 2.0)
        }
    }

    private fun voidFaces(tool: Body) = tool.faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name) }

    private fun withPocketLeftBehind(tool: Body, distance: Double): Pair<Body, Body> {
        val bare = angle()
        val moved = Shells.moveFace(bare, wall, -distance).orThrow()
        val part = Body(bare.faces + voidFaces(tool))
        val changes = bare.faces.associateWith { moved.facesCalled(it.name) }.filter { (old, made) -> made.singleOrNull() !== old }
        return part to carriedBody(part, changes, emptyList())
    }

    @Test
    fun aKeptShellOutsideTheNewWallIsFound() {
        val (before, after) = withPocketLeftBehind(cube(), 2.2)
        assertTrue(BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT).any { it.message == "a shell is inside out" })
    }

    @Test
    fun aPocketEdgeMeetingTheWallAtItsMidpointCrossesShells() {
        val (before, after) = withPocketLeftBehind(cube(), 1.5)
        val changed = BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT)
        assertTrue(changed.any { wall in it.faces && "another shell" in it.message }, changed.toString())
    }

    @Test
    fun theChangedAndWholeChecksFindTheChannelCrossingTheWall() {
        val (before, after) = withPocketLeftBehind(channel(), 1.5)
        val changed = BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT)
        val whole = BodyCheck.findings(after)
        val crossed = setOf(wall, FaceName("angle.side2"))
        listOf(changed, whole).forEach { findings ->
            assertTrue(findings.any { it.faces.any(crossed::contains) && "another shell" in it.message }, findings.toString())
        }
    }

    private fun work() = listOf(
        CheckWork.sweptFaces,
        CheckWork.faces,
        CheckWork.shells,
        CheckWork.piercingPairs,
        BooleanWork.pairs,
        BooleanWork.edgePairs,
        BooleanWork.takenFaces,
    )

    private fun sweptFaces(count: Int): List<Long> {
        val other = (0 until count).flatMap { i ->
            val corner = Vec3(i % 10 + 1.0, i / 10 % 10 + 1.0, i / 100 + 1.0) * 0.3
            voidFaces(box(0.1, 0.1, 0.1, corner, "other$i"))
        }
        val part = Body(angle().faces + voidFaces(cube()) + other)
        val start = work()
        val made = Shells.moveFace(part, wall, -1.5).orThrow()
        val checked = work().zip(start, Long::minus)
        assertEquals(count + 1, made.shells.size)
        assertNear(669.5 - count * 0.001, made.properties.volume)
        return checked
    }

    @Test
    fun openingOnePocketChecksTheSameNumberOfNearbyFacesHoweverManyPocketsLieElsewhere() {
        val small = sweptFaces(10)
        assertTrue(small.first() > 0)
        assertEquals(small, sweptFaces(1_000))
    }
}
