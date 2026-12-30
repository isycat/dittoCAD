package dittocad.kernel

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceReads
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

class ChamferCornerEditTest {
    private val width = 40.0
    private val depth = 30.0
    private val height = 20.0
    private val radius = 2.0
    private val prism = box(width, depth, height)
    private val tall = prism.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
    private val column = Blends.fillet(prism, tall, radius, "upright").orThrow()
    private val top = column.faces.single { it.edges.all { edge -> edge.midpoint.z == height } }
    private val bottom = column.faces.single { it.edges.all { edge -> edge.midpoint.z == 0.0 } }

    private fun bevel(body: Body, corner: BlendCorner): Body = Blends.chamfer(body, top.edges, 3.0, "rim", corner = corner).orThrow()

    private fun round(body: Body, corner: BlendCorner): Body = Blends.fillet(body, top.edges, 3.0, "rim", corner = corner).orThrow()

    @Test
    fun aLongerColumnKeepsItsChamfer() = lengthen(::bevel)

    @Test
    fun aLongerColumnKeepsItsFillet() = lengthen(::round)

    private fun lengthen(blend: (Body, BlendCorner) -> Body) {
        val section = width * depth - (4.0 - PI) * radius * radius
        BlendCorner.entries.forEach { corner ->
            val made = blend(column, corner)
            val longer = Shells.moveFace(made, bottom.name, 1.0).orThrow()
            assertNear(section, checkedProperties(longer).volume - checkedProperties(made).volume)
            assertEquals(made.faces.size, longer.faces.size)
            assertEquals(made.facesCalled(top.name).single().edges.size, longer.facesCalled(top.name).single().edges.size)
        }
    }

    @Test
    fun theChamferReadsOnlyTheColumn() = checkReads(::bevel)

    @Test
    fun theFilletReadsOnlyTheColumn() = checkReads(::round)

    private fun checkReads(blend: (Body, BlendCorner) -> Body) {
        fun work(count: Int): List<Long> {
            val others = (1..count).flatMap { i -> box(width, depth, height, Vec3.X * (width + depth) * i.toDouble(), "other$i").faces }
            val stock = Body(column.faces + others)
            return BlendCorner.entries.flatMap { corner ->
                val before = FaceReads.faces
                val checks = CheckWork.faces
                val corners = MoveWork.cornersRead
                val edges = MoveWork.edgesRead
                val cut = blend(stock, corner)
                val reads = listOf(
                    FaceReads.faces - before,
                    CheckWork.faces - checks,
                    MoveWork.cornersRead - corners,
                    MoveWork.edgesRead - edges,
                )
                assertEquals(blend(column, corner).faces.size + others.size, cut.faces.size)
                reads
            }
        }
        assertEquals(work(10), work(1000))
    }
}
