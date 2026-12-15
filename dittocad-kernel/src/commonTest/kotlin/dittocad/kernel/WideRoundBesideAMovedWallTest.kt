package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WideRounds
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

/**
 * A wide round, one between walls that would meet far past it or never, comes off as a flat end, and no edge is left
 * between its walls to round again. Where a wall beside it is moved with the rounds off, the round is laid again
 * between the walls as they then stand: at its own radius where the walls as they stand hold both its rails, and as
 * the round from wall to wall that touches the end where they do not, or run side by side.
 */
class WideRoundBesideAMovedWallTest {
    private val middle = 20.0
    private val length = 30.0

    /** A rib along y whose walls lean in by [lean] up to one round across its top of [radius] about z [middle]. */
    private fun rib(radius: Double, lean: Double): Body {
        val touch = Vec2(radius * cos(lean), middle + radius * sin(lean))
        val foot = touch.x + touch.y * sin(lean) / cos(lean)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(-foot, 0.0),
                listOf(
                    Segment.LineTo(Vec2(foot, 0.0)),
                    Segment.LineTo(touch),
                    Segment.ArcTo(Vec2(-touch.x, touch.y), Vec2(0.0, middle), true),
                    Segment.LineTo(Vec2(-foot, 0.0)),
                ),
            ),
        )
        return Solids.extrude(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), length, "rib").orThrow()
    }

    /** The wide round of [body]: the widest of its rounds, the bar it may end on aside. */
    private fun roundOf(body: Body): Face =
        body.faces.filter { face -> (face.surface as? Cylinder)?.let { it.radius < BAR } == true }.maxBy { (it.surface as Cylinder).radius }

    /** The wall of [body] beside its round that faces [way]. */
    private fun wallOf(body: Body, way: Vec3): Face =
        body.facesBeside(roundOf(body)).single { it.surface is Plane && (it.normalAt(it.edges.first().midpoint) dot way) > HALF }

    /** [body] with its wall facing [way] moved [by] with the rounds off and put back: sound, every face named as it was. */
    private fun moved(body: Body, way: Vec3, by: Double): Body {
        val wall = wallOf(body, way).name
        val made = Rounds.around(body, setOf(wall), riding = true) { sharp -> Shells.moveFace(sharp, wall, by) }.orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound")
        assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "every face named as it was")
        return made
    }

    /** How far the axis of [body]'s round lies inside each of the two walls beside it. */
    private fun insideWalls(body: Body): List<Double> {
        val round = roundOf(body)
        val axis = (round.surface as Cylinder).frame.origin
        return body.facesBeside(round).filter { it.surface is Plane && abs(it.normalAt(it.edges.first().midpoint) dot Vec3.Y) < HALF }
            .map { wall -> (wall.edges.first().midpoint - axis) dot wall.normalAt(wall.edges.first().midpoint) }
    }

    /** The section of a rib whose right wall stands [out] further out, under a round of [radius] touching both walls. */
    private fun sectionArea(radius: Double, lean: Double, out: Double, was: Double): Double {
        val stands = was + middle * sin(lean)
        // The centre lies a radius inside each wall.
        val right = stands + out - radius
        val left = stands - radius
        val centre = Vec2((right - left) / (2 * cos(lean)), (right + left) / (2 * sin(lean)))
        val corners = listOf(
            Vec2(-stands / cos(lean), 0.0),
            Vec2((stands + out) / cos(lean), 0.0),
            centre + Vec2(cos(lean), sin(lean)) * radius,
            centre,
            centre + Vec2(-cos(lean), sin(lean)) * radius,
        )
        val polygon = corners.indices.sumOf { i ->
            val next = corners[(i + 1) % corners.size]
            corners[i].x * next.y - next.x * corners[i].y
        } / 2
        return polygon + radius * radius * (PI - 2 * lean) / 2
    }

    @Test
    fun aWideRoundKeepsItsRadiusBetweenItsWallsWhereOneIsMovedOut() {
        val lean = 15.0 * PI / 180.0
        val made = moved(rib(5.0, lean), Vec3.X, 0.5)
        assertNear(5.0, (roundOf(made).surface as Cylinder).radius, what = "the radius:")
        insideWalls(made).forEach { assertNear(5.0, it, what = "the axis a radius inside each wall:") }
        assertNear(sectionArea(5.0, lean, 0.5, 5.0) * length, checkedProperties(made).volume, what = "the volume:")
    }

    @Test
    fun aWideRoundKeepsItsRadiusBetweenItsWallsWhereOneIsMovedIn() {
        val lean = 15.0 * PI / 180.0
        val made = moved(rib(5.0, lean), Vec3.X, -0.5)
        assertNear(5.0, (roundOf(made).surface as Cylinder).radius, what = "the radius:")
        insideWalls(made).forEach { assertNear(5.0, it, what = "the axis a radius inside each wall:") }
        assertNear(sectionArea(5.0, lean, -0.5, 5.0) * length, checkedProperties(made).volume, what = "the volume:")
    }

    @Test
    fun aRoundBetweenWallsNearlySideBySideTakesTheRadiusTheyLeaveItUnderTheSameEnd() {
        // Kept at its radius it would lie far along the walls, where the rib does not reach: it stays under its end.
        val lean = 0.2 * PI / 180.0
        val made = moved(rib(5.0, lean), Vec3.X, 0.5)
        val stands = 5.0 + middle * sin(lean)
        val radius = (stands + 0.25 - (middle + 5.0) * sin(lean)) / (1 - sin(lean))
        val round = roundOf(made).surface as Cylinder
        assertNear(radius, round.radius, what = "the radius its walls leave it:")
        assertNear(middle + 5.0, round.frame.origin.z + round.radius, what = "its far point where the end was:")
        insideWalls(made).forEach { assertNear(radius, it, what = "the axis a radius inside each wall:") }
    }

    /** A 40 by 60 by 4 plate with a slot [half] each side of x 0 cut into it from y 0, its end a half circle about y 43. */
    private fun slotted(half: Double): Body {
        val plate = box(40.0, 60.0, 4.0, Vec3(-20.0, 0.0, 0.0), "plate")
        val outline = Profile(
            ProfileLoop.Path(
                Vec2(-half, -1.0),
                listOf(
                    Segment.LineTo(Vec2(half, -1.0)),
                    Segment.LineTo(Vec2(half, 43.0)),
                    Segment.ArcTo(Vec2(-half, 43.0), Vec2(0.0, 43.0), true),
                    Segment.LineTo(Vec2(-half, -1.0)),
                ),
            ),
        )
        val slot = Solids.extrude(outline, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), 6.0, "slot").orThrow()
        return Booleans.subtract(plate, slot).orThrow()
    }

    @Test
    fun aSlotsRoundEndFillsTheSlotStillWhereAWallIsMovedIn() {
        val made = moved(slotted(10.0), -Vec3.X, 2.0)
        val round = roundOf(made).surface as Cylinder
        assertNear(9.0, round.radius, what = "half the slot's width:")
        assertNear(53.0, round.frame.origin.y + round.radius, what = "its far point where the end was:")
        val slot = (18.0 * (53.0 - 9.0) + PI * 9.0 * 9.0 / 2.0) * 4.0
        assertNear(40.0 * 60.0 * 4.0 - slot, checkedProperties(made).volume, what = "the volume:")
    }

    @Test
    fun restoringTheRoundReadsItsFourCornersAndKeepsDistantFaces() {
        val body = rib(5.0, 15.0 * PI / 180.0)
        val wall = wallOf(body, Vec3.X).name
        val sharp = Rounds.sharpAround(body, setOf(wall)).orThrow()
        val round = sharp.chains.flatten().single()
        val moved = Shells.moveFace(sharp.body, wall, 0.5).orThrow()
        for (count in listOf(10, 1000)) {
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val combined = Body(moved.faces + boxes)
            var reads = 0
            val before = BooleanWork.runs
            val made = WideRounds.laidAgain(combined, body, round, round.radius, Tolerance.DEFAULT) { vertex ->
                reads++
                combined.edgesEnding(vertex)
            }
            assertNotNull(made)
            assertEquals(4, reads)
            assertEquals(before, BooleanWork.runs)
            assertSame(boxes.last(), made.faceCalled(boxes.last().name))
            assertNear(round.radius, (assertNotNull(made.faceCalled(round.face)).surface as Cylinder).radius)
        }
    }

    @Test
    fun aWideRoundThatEndsOnARoundBodyRidesWithItsWallTheFilletBesideItPutBack() {
        val lean = 15.0 * PI / 180.0
        val bar = Solids.cylinder(BAR, 60.0, "bar", Frame(Vec3(0.0, -length / 2, -30.0), Vec3.X, Vec3.Y)).orThrow()
        val rib = Booleans.intersect(rib(5.0, lean), bar).orThrow()
        val wall = wallOf(rib, Vec3.X)
        val floor = rib.faces.single { it.surface is Plane && (it.normalAt(it.edges.first().midpoint) dot Vec3.Z) < -HALF }
        val filleted = Blends.fillet(rib, Blends.edgesBetween(rib, wall.name, floor.name), 1.0, "foot").orThrow()
        val moved = wallOf(filleted, Vec3.X).name
        val made = Rounds.around(filleted, setOf(moved), riding = true) { sharp -> Shells.moveFace(sharp, moved, 0.5) }.orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(filleted), Tolerance.DEFAULT.over(filleted)), "sound")
        assertEquals(filleted.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "every face named as it was")
        val rounds = made.faces.mapNotNull { (it.surface as? Cylinder)?.radius }.filter { it < BAR }.sorted()
        assertNear(1.0, rounds.first(), what = "the foot's fillet at its radius:")
        assertNear(5.0, rounds.last(), what = "the wide round at its radius:")
    }

    private companion object {
        const val HALF = 0.5

        /** The radius of the round bar a rib is cut from, under half the rib's length, so that it cuts both its ends. */
        const val BAR = 14.0
    }
}
