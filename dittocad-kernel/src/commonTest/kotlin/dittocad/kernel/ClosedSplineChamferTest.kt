package dittocad.kernel

import dittocad.kernel.blend.ChamferBand
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.parameterArea
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A chamfer round the rim of a prism whose outline is one closed B-spline: the chamfer's face runs between two curves
 * that close where the spline does, and closes on itself there, a band round the prism, not a face with no area.
 */
class ClosedSplineChamferTest {
    private val outline = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 0.25, 0.5, 0.75, 1.0, 1.0, 1.0, 1.0),
        listOf(
            Vec3(10.0, 0.0, 0.0),
            Vec3(10.0, 6.0, 0.0),
            Vec3(0.0, 12.0, 0.0),
            Vec3(-10.0, 0.0, 0.0),
            Vec3(0.0, -12.0, 0.0),
            Vec3(10.0, -6.0, 0.0),
            Vec3(10.0, 0.0, 0.0),
        ),
    )

    @Test
    fun aChamferBandRoundAClosedSplineRimClosesOnItself() {
        val (height, distance) = 5.0 to 0.5
        val profile = Profile(ProfileLoop.Path(Vec2(10.0, 0.0), listOf(Segment.CurveTo(Vec2(10.0, 0.0), outline))))
        val prism = Solids.extrude(profile, Frame.WORLD, height, "p").orThrow()
        val rim = prism.edges.single { edge -> prism.facesOn(edge).any { (it.surface as? Plane)?.frame?.origin?.z == height } }
        val band =
            ChamferBand(
                rim,
                prism.facesOn(rim).map { face ->
                    face to face.loops.flatMap { it.coedges }.first { it.edge === rim }
                },
                distance,
                "c",
            )
        assertEquals(1.0, band.surface.periodU, "the band comes round after the spline's span")
        val loops = listOf(band.first, band.second).map { face -> Loop(listOf(checkNotNull(band.contactUse(face)))) }
        val face = Face(band.surface, band.forward, loops, FaceName("c"))
        // Its loops run once round the band each way, a turn of u apart across the whole of v: an area of one turn by one.
        assertNear(1.0, abs(face.parameterArea()), 1e-9)
    }
}
