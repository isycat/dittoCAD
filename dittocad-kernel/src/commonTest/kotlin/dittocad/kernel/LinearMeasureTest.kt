package dittocad.kernel

import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

class LinearMeasureTest {
    private val fit = Tolerance.DEFAULT.linear
    private val tilted = Frame.fromZ(Vec3(1200.0, -1600.0, 600.0), Vec3(1.0, 2.0, 3.0))
    private val size = Vec3(3.0, 4.0, 5.0)

    @Test
    fun onlyOneMidpointIsNeededAcrossEachStrip() {
        assertEquals(points(10), points(1000))
    }

    private fun points(count: Int): Long {
        val stock = Body(
            (1..count).flatMap {
                val frame = Frame(Vec3(20.0 + 3.0 * it, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$it", frame).orThrow().faces
            },
        )
        val block = Solids.box(size, "block").orThrow()
        val post = Solids.cylinder(2.0, 6.0, "post", Frame(Vec3(10.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val whole = carriedBody(stock, emptyMap(), block.faces + post.faces)
        val near = block.bounds.union(post.bounds)
        forgetLately()
        val before = MeasureWork.points
        val taken = MassProperties.taken(whole, stock, near)
        val work = MeasureWork.points - before
        assertEquals(60.0 + 24 * PI, taken, fit)
        // Two points per straight coedge and sixteen per eighth of each round coedge.
        val along = 6L * 4 * 2 + 4L * 8 * 16
        // One edge per block face, both disks and the far ring of the wall have nonzero strips.
        val across = 6L * 2 + 3L * 8 * 16
        assertEquals(along + across, work)
        return work
    }

    @Test
    fun aTranslatedBlockKeepsItsCentreAndSurfaceMoments() {
        val block = Solids.box(size, "block", tilted).orThrow()
        checkMeasures(block, 60.0, 94.0, tilted.toWorld(size / 2.0))
    }

    @Test
    fun aTranslatedTubeSubtractsTheHoleAndCountsBothWalls() {
        val centre = Vec2(0.0, 0.0)
        val profile = Profile(ProfileLoop.Round(centre, 3.0), listOf(ProfileLoop.Round(centre, 2.0)))
        val tube = Solids.extrude(profile, tilted, 6.0, "tube").orThrow()
        checkMeasures(tube, 30 * PI, 70 * PI, tilted.toWorld(Vec3(0.0, 0.0, 3.0)))
    }

    @Test
    fun aHalfCylinderHasDifferentMassAndSurfaceCentres() {
        val start = Vec2(2.0, 0.0)
        val arc = Segment.ArcTo(Vec2(-2.0, 0.0), Vec2(0.0, 0.0), true)
        val profile = Profile(ProfileLoop.Path(start, listOf(arc, Segment.LineTo(start))))
        val half = Solids.extrude(profile, tilted, 6.0, "half").orThrow()
        val area = 16 * PI + 24
        val massCentre = tilted.toWorld(Vec3(0.0, 8 / (3 * PI), 3.0))
        val surfaceCentre = tilted.toWorld(Vec3(0.0, (32.0 / 3 + 48) / area, 3.0))
        checkMeasures(half, 12 * PI, area, massCentre, surfaceCentre)
    }

    @Test
    fun reversingTheLoopsAndFacePreservesAreaAndReversesFlux() {
        val frame = tilted.copy(origin = Vec3(3.0, -4.0, 5.0))
        val post = Solids.cylinder(2.0, 6.0, "post", frame).orThrow()
        for (face in post.faces) {
            val loops = face.loops.map { it.reversed() }
            val back = Face(face.surface, !face.forward, loops, face.name).measure
            val front = face.measure
            assertEquals(front.area, back.area, fit)
            assertEquals(0.0, front.surfaceMoment.distanceTo(back.surfaceMoment), fit)
            assertEquals(-front.volume, back.volume, fit)
            assertEquals(0.0, (front.facing + back.facing).length, fit)
            assertEquals(0.0, (front.moment + back.moment).length, fit)
        }
    }

    private fun checkMeasures(body: Body, volume: Double, area: Double, centre: Vec3, surfaceCentre: Vec3 = centre) {
        val properties = body.properties
        val moment = body.faces.fold(Vec3.ZERO) { sum, face -> sum - face.measure.surfaceMoment }
        val facing = body.faces.fold(Vec3.ZERO) { sum, face -> sum + face.measure.facing }
        assertEquals(volume, properties.volume, fit)
        assertEquals(area, properties.area, fit)
        assertEquals(0.0, centre.distanceTo(properties.centroid), fit)
        assertEquals(0.0, surfaceCentre.distanceTo(moment / area), fit)
        assertEquals(0.0, facing.length, fit)
    }
}
