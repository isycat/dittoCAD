package dittocad.kernel

import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.blend.Wedge
import dittocad.kernel.blend.overrun
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.EdgesWeighed
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class InsideSlopeTest {
    private val fit = Tolerance.DEFAULT

    private fun bracket(slope: Double): Body {
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 5.0), Vec2(5.0, 5.0), Vec2(5.0, 10.0), Vec2(0.0, 10.0)),
        )
        val prism = Solids.extrude(outline, Frame.WORLD, 20.0, "bracket").orThrow()
        val frame = Frame.fromZ(Vec3(5.0, 5.0, 5.0), Vec3(-slope, -slope, 1.0))
        val at = frame.copy(origin = frame.origin - (frame.x + frame.y) * 25.0)
        val above = Solids.box(Vec3(50.0, 50.0, 50.0), "slope", at).orThrow()
        return Booleans.intersect(prism, above).orThrow()
    }

    private fun inside(body: Body) = body.edges.single { it.midpoint.distanceTo(Vec3(5.0, 5.0, 12.5)) <= fit.linear }

    @Test
    fun eachInclinedEndClipsTheFillOnce() {
        for (slope in listOf(0.25, -0.25, 0.0)) {
            val body = bracket(slope)
            // Integrate the height 15 - slope * (x + y) over the unit triangle or the square less a quarter disk.
            val volumes = listOf(
                Section.Flat(1.0) to (7.5 - slope / 3),
                Section.Round(1.0) to (15 * (1 - PI / 4) - slope * (5.0 / 3 - PI / 2)),
            )
            for ((section, volume) in volumes) {
                val before = BooleanWork.runs
                val result = assertNotNull(SectionCut.of(body, listOf(inside(body)), section, "fill", fit)).result()
                assertEquals(if (slope == 0.0) 1L else 2L, BooleanWork.runs - before)
                assertEquals(emptyList(), BodyCheck.findings(result))
                assertEquals(volume, result.properties.volume - body.properties.volume, fit.linear)
            }
        }
    }

    @Test
    fun aContactClearOfTheSlopeNeedsNoFaceSearch() {
        val bracket = bracket(0.0)
        val edge = inside(bracket)
        val (first, second) = bracket.facesOn(edge)
        val start = edge.startVertex.position
        fun on(face: Face) = start + if (face.normalAt(start).x > 0.5) Vec3.Y else Vec3.X
        val wedge = Wedge(edge, first, second, on(first) to on(second), 1.0, null, concave = true)
        for (count in listOf(10, 1000)) {
            val blocks = (1..count).flatMap { index ->
                val at = Frame.WORLD.copy(origin = Vec3(20.0 + index * 2, 0.0, 0.0))
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", at).orThrow().faces
            }
            val body = Body(bracket.faces + blocks)
            val before = EdgesWeighed.count
            assertEquals(emptyList(), body.overrun(wedge, fit))
            assertEquals(0L, EdgesWeighed.count - before)
        }
    }

    private class Counted(private val faces: List<Face>) : AbstractList<Face>() {
        var reads = 0
            private set
        override val size get() = faces.size

        override fun get(index: Int): Face {
            reads++
            return faces[index]
        }
    }

    @Test
    fun theEndIsFoundAcrossTheSupportEdge() {
        val bracket = bracket(0.25)
        val edge = inside(bracket)
        val (first, second) = bracket.facesOn(edge)
        val start = edge.startVertex.position
        fun on(face: Face) = start + if (face.normalAt(start).x > 0.5) Vec3.Y else Vec3.X
        val wedge = Wedge(edge, first, second, on(first) to on(second), 1.0, null, concave = true)
        val expected = bracket.faces.single { it.normalAt(it.edges.first().midpoint).z < 0.0 }
        for (count in listOf(10, 1000)) {
            val blocks = (1..count).flatMap { index ->
                val at = Frame.WORLD.copy(origin = Vec3(20.0 + index * 2, 0.0, 0.0))
                Solids.box(Vec3(1.0, 1.0, 1.0), "block$index", at).orThrow().faces
            }
            val faces = Counted(bracket.faces + blocks)
            val body = Body(faces)
            assertEquals(listOf(expected), body.overrun(wedge, fit))
            val before = faces.reads
            assertEquals(listOf(expected), body.overrun(wedge, fit))
            assertEquals(0, faces.reads - before)
        }
    }
}
