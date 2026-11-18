package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A face a file wrote as a B-spline moves as any face of its shape does (owner reports 470, 496). */
class SplineFaceMoveTest {
    /** [body] with its side facing +x written as a B-spline of [degree] each way through the plane it lies on. */
    private fun splineSided(body: Body, degree: Int = 1): Body {
        val corners = (0..degree).map { -1.0 + (2 * BLOCK + 1.0) * it / degree }
        val knots = List(degree + 1) { -1.0 } + List(degree + 1) { 2 * BLOCK }
        val wall = BSplineSurface(degree, degree, knots, knots, corners.map { y -> corners.map { z -> Vec3(BLOCK, y, z) } })
        return Body(
            body.faces.map { face ->
                val middle = face.edges.first().midpoint
                if (abs(face.normalAt(middle).x - 1.0) > 1e-9) return@map face
                Face(wall, (wall.normal(wall.parameters(middle)) dot face.normalAt(middle)) > 0.0, face.loops, face.name)
            },
        )
    }

    @Test
    fun aBlocksFlatSplineSideMovesOutAndIn() {
        listOf(1, 3).forEach { degree ->
            val body = splineSided(box(BLOCK, BLOCK, BLOCK), degree)
            val side = body.faces.single { it.surface is BSplineSurface }.name
            listOf(2.0, -2.0, 0.01).forEach { by ->
                val moved = Shells.moveFace(body, side, by).orThrow()
                assertNear(BLOCK * BLOCK * (BLOCK + by), checkedProperties(moved).volume, 1e-9, "degree $degree moved $by:")
            }
        }
    }

    /**
     * A D-shaped block, its round side written as a rational B-spline of the circle it lies on, as a file writes a
     * cylinder: moved out and in, it is the same block with the round side as a cylinder moved so.
     */
    @Test
    fun aRoundSideWrittenAsASplineMovesAsTheCylinderItIs() {
        val round = d()
        val face = round.faces.single { it.surface is Cylinder }
        val cylinder = face.surface as Cylinder
        val middle = face.edges.first().midpoint
        val wall = cylinder.written(face.normalAt(face.bounds.center) + face.bounds.center, -1.0, BLOCK + 1.0, true)
        val written = Body(
            round.faces.map {
                if (it !==
                    face
                ) {
                    it
                } else {
                    Face(wall, (wall.normal(wall.parameters(middle)) dot face.normalAt(middle)) > 0.0, it.loops, it.name)
                }
            },
        )
        assertNear(checkedProperties(round).volume, checkedProperties(written).volume, 1e-9, "as written:")
        listOf(2.0, -2.0, 0.01).forEach { by ->
            val expected = checkedProperties(Shells.moveFace(round, face.name, by).orThrow()).volume
            val moved = Shells.moveFace(written, face.name, by).orThrow()
            assertNear(expected, checkedProperties(moved).volume, 1e-7, "moved $by:")
        }
    }

    /** A cylinder written as a B-spline folds once moved in by its radius, and not before nor outward. */
    @Test
    fun aSplineFoldsOnceMovedInByTheRadiusItBendsAt() {
        val wall = Cylinder(Frame.WORLD, RADIUS).written(Vec3(-1.0, 0.0, 0.0), 0.0, BLOCK, true)
        assertTrue(wall.foldsOffset(-RADIUS * 1.01), "in past its radius")
        assertFalse(wall.foldsOffset(-RADIUS * 0.99), "in short of its radius")
        assertFalse(wall.foldsOffset(RADIUS * 5), "out")
        val hollow = Cylinder(Frame.WORLD, RADIUS).written(Vec3(-1.0, 0.0, 0.0), 0.0, BLOCK, false)
        assertTrue(hollow.foldsOffset(RADIUS * 1.01), "a bore's wall, its normal in, moved along it past the axis")
        assertFalse(hollow.foldsOffset(-RADIUS * 5), "a bore's wall moved away from the axis")
    }

    /** A block whose +x side bulges round, a cylinder about an axis along z. */
    private fun d(): Body {
        val path = listOf(
            Segment.LineTo(Vec2(BLOCK, 0.0)),
            Segment.ArcTo(Vec2(BLOCK, BLOCK), Vec2(BLOCK / 4, BLOCK / 2), true),
            Segment.LineTo(Vec2(0.0, BLOCK)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, 0.0), path)), Frame.WORLD, BLOCK, "d").orThrow()
    }

    private companion object {
        const val BLOCK = 20.0
        const val RADIUS = 5.0
    }
}
