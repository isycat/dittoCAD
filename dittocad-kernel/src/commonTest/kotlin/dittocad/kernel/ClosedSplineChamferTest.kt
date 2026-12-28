package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.ChamferBand
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.parameterArea
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    private val height = 5.0
    private val distance = 0.5
    private val profile = Profile(ProfileLoop.Path(Vec2(10.0, 0.0), listOf(Segment.CurveTo(Vec2(10.0, 0.0), outline))))
    private val prism = Solids.extrude(profile, Frame.WORLD, height, "p").orThrow()
    private val rims = prism.edges.filter { it.isClosed }.sortedBy { it.midpoint.z }

    @Test
    fun eachRimShortensBothUsesOfTheSameSeam() {
        val wall = prism.faces.single { it.surface !is Plane }
        val perimeter = wall.boundedArea() / height
        val cut = distance * distance * (perimeter / 2 - PI * distance / 3)
        for (picked in listOf(rims.take(1), rims.takeLast(1), rims)) {
            val made = Blends.chamfer(prism, picked, distance, "c").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(made))
            assertEquals(prism.faces.size + picked.size, made.faces.size)
            val side = made.faces.single { it.name == wall.name }
            val ends = side.loops.single().coedges.filterNot { it.edge.isClosed }
            assertEquals(2, ends.size)
            assertTrue(ends.first().edge === ends.last().edge)
            val zs = ends.map { it.startVertex.position.z }.sorted()
            assertNear(if (rims.first() in picked) distance else 0.0, zs.first())
            assertNear(if (rims.last() in picked) height - distance else height, zs.last())
            assertNear(prism.properties.volume - picked.size * cut, made.properties.volume, 1e-6)
        }
    }

    @Test
    fun theSeamIsFoundOnlyAtTheChosenRim() {
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val stock = Body(prism.faces + others)
            val before = BlendWork.turns
            val made = Blends.chamfer(stock, rims.takeLast(1), distance, "c").orThrow()
            assertEquals(stock.faces.size + 1, made.faces.size)
            BlendWork.turns - before
        }
        assertTrue(counts.first() > 0L)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aChamferBandRoundAClosedSplineRimClosesOnItself() {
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
