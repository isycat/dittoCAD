package dittocad.model

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.evaluation.RimPaths
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.Watched
import dittocad.model.evaluation.afterMove
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How far the file's edge lies off its faces, mm: well within the loosest fit. */
private const val OFF = 1e-5

class SectorSupportTest {
    private val id = BodyId("F1")
    private val tolerance = Tolerance.DEFAULT
    private val first = Vec2(8.0, -6.0)
    private val upper = Vec2(8.0, 6.0)
    private val opposite = Vec2(4.0 - sqrt(88.0), 0.0)
    private val sides = listOf(
        Segment.ArcTo(upper, Vec2(0.0, 0.0), true),
        Segment.ArcTo(opposite, Vec2(4.0, -3.0), true),
        Segment.ArcTo(first, Vec2(4.0, 3.0), true),
    )
    private val profile = Profile(ProfileLoop.Path(first, sides))
    private val stock = Solids.extrude(profile, Frame.WORLD, 5.0, "F1").orThrow()
    private val wall = FaceName("F1.side0")
    private val edges = Blends.edgesBetween(stock, wall, FaceName("F1.top"))
    private val before = Blends.chamfer(stock, edges, 0.5, "F2").orThrow()
    private val cone = before.faces.single { it.surface is Cone }
    private val move = FaceMoveFeature(FaceReference(cone.name.value), "0.5 mm", id)
    private val shifted = Shells.moveFace(before, cone.name, 0.5, tolerance).orThrow()
    private val closed = Volume.of(shifted).afterMove(before, move, 0.5, tolerance)
    private val round = BlendFeature(listOf(EdgeReference(move.face, FaceReference(wall.value))), "1 mm", on = listOf(id))

    @Test
    fun onlyTheOriginalFilletCanUseItsOldSupports() {
        val rim = assertNotNull(closed.closed).copy(paths = RimPaths())
        assertTrue(rim.appliesTo(shifted, id, round))
        val side = EdgeReference(move.face, FaceReference("F1.side1"))
        assertTrue(rim.appliesTo(shifted, id, round.copy(edges = listOf(side))))
        assertTrue(!rim.appliesTo(stock, id, round))
        assertTrue(!rim.appliesTo(shifted, BodyId("F4"), round))
        val made = assertNotNull(rim.rounded(shifted, id, round, "F3") { 1.0 })
        val tube = assertIs<Torus>(made.faces.single { it.surface is Torus }.surface)
        assertEquals(1.0, tube.minor, tolerance.linear)
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertNull(closed.withSolid(made).closed)
        assertNull(rim.rounded(stock, id, round, "F3") { 1.0 })
        assertNull(rim.rounded(shifted, BodyId("F4"), round, "F3") { error("another volume") })
        val bevel = round.copy(shape = BlendShape.CHAMFER)
        assertNull(rim.rounded(shifted, id, bevel, "F3") { error("another blend") })
    }

    /** A file's edge off its faces far from the face moved: the fillet after the move puts faces back that still share it. */
    @Test
    fun aSupportPutBackSharesTheEdgesTheMoveLeft() {
        val far = Blends.edgesBetween(before, FaceName("F1.side1"), FaceName("F1.bottom")).single()
        val circle = assertIs<Circle>(far.curve)
        val off = Circle(circle.frame.copy(origin = circle.frame.origin + Vec3(0.0, 0.0, OFF)), circle.radius)
        val written = Edge(off, far.start, far.end, far.startVertex, far.endVertex)
        val loose = Body(
            before.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { if (it.edge === far) Coedge(written, it.forward) else it })
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
        val moved = Shells.moveFace(loose, cone.name, 0.5, tolerance).orThrow()
        val rim = assertNotNull(Volume.of(moved).afterMove(loose, move, 0.5, tolerance).closed).copy(paths = RimPaths())
        for (side in listOf("F1.side0", "F1.side1", "F1.side2")) {
            val blend = round.copy(edges = listOf(EdgeReference(move.face, FaceReference(side))))
            val made = assertNotNull(rim.rounded(moved, id, blend, "F3") { 1.0 }, side)
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(moved), tolerance), side)
        }
    }

    @Test
    fun onlyTheChangedVolumeRechecksTheSector() {
        val open = Volume.of(before)
        for (size in listOf(10, 1000)) {
            val volumes = (1..size).associate { BodyId("F$it") to open }
            val keys = volumes.keys.associateWith { it.value }
            val watched = Watched(volumes, keys, tolerance.linear)
            var checks = 0
            watched.havingVolumes("rim") { owner, volume ->
                checks++
                volume.closed?.appliesTo(volume.solid, owner, round) == true
            }
            checks = 0
            val after = volumes + (id to closed)
            val next = keys + (id to "closed")
            assertTrue(watched.seen.none { it.holdsBeside(after, next, tolerance.linear, setOf(id)) })
            assertEquals(1, checks)
        }
    }
}
