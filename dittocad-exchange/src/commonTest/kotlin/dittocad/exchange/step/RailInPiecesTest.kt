package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a document keeps of a file's solid it changed: written as a file and read back, the same solid. */
class RailInPiecesTest {
    /** Half a cylinder cut off at a slant, a fillet round its slanted rim. */
    private val half: Body = run {
        val slanted = Booleans.subtract(
            Solids.cylinder(10.0, 20.0, "cylinder", Frame.WORLD).orThrow(),
            Solids.box(Vec3(40.0, 40.0, 20.0), "cut", Frame(Vec3(-20.0, -20.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
                .transformed(Transform.translation(Vec3(0.0, 0.0, 15.0)) after Transform.rotation(Vec3.X, SLANT)),
        ).orThrow()
        val rim = Blends.edgesBetween(slanted, FaceName("cylinder.side0"), FaceName("cut.bottom"))
        val rounded = Blends.fillet(slanted, rim, RADIUS, "round").orThrow()
        val rest = Solids.box(Vec3(40.0, 40.0, 60.0), "rest", Frame(Vec3(1.0, -20.0, -20.0), Vec3.X, Vec3.Y)).orThrow()
        Booleans.subtract(rounded, rest).orThrow()
    }

    /** [body] with [edge] parted a [share] of its way along from either end, as a file parts a rail where the face beside it changes. */
    private fun parted(body: Body, edge: Edge, share: Double): Body {
        val at = listOf(edge.start, edge.start + (edge.end - edge.start) * share, edge.end - (edge.end - edge.start) * share, edge.end)
        val corners = listOf(edge.startVertex, Vertex(edge.curve.point(at[1])), Vertex(edge.curve.point(at[2])), edge.endVertex)
        val pieces = (0..2).map { Edge(edge.curve, at[it], at[it + 1], corners[it], corners[it + 1]) }
        return Body(
            body.faces.map { face ->
                if (edge !in face.edges) return@map face
                val loops = face.loops.map { loop ->
                    Loop(
                        loop.coedges.flatMap { use ->
                            if (use.edge !=
                                edge
                            ) {
                                listOf(use)
                            } else {
                                pieces.map { Coedge(it, use.forward) }.let { if (use.forward) it else it.reversed() }
                            }
                        },
                    )
                }
                Face(face.surface, face.forward, loops, face.name)
            },
        )
    }

    /** A short piece at either end of a fillet's rail once took a corner of the B-spline for itself, which pinched it along the end there. */
    @Test
    fun aFilletWhoseRailIsInPiecesIsWrittenAsTheFilletItIs() {
        val fillet = half.faces.single { it.surface is Pipe }
        assertEquals(4, fillet.edges.size)
        val rail = fillet.edges.first { edge -> half.facesOn(edge).any { it.name == FaceName("cut.bottom") } }
        val file = parted(half, rail, share = 1e-3)
        val read = StepImport.read(StepExport.write("half", listOf(StepSolid("half", file)), "")).single().body
        assertEquals(file.faces.size, read.faces.size)
        val back = read.faces.single { it.name == fillet.name }
        back.edges.forEach { edge ->
            val beside = read.facesOn(edge).single { it !== back }
            if (beside.name.value in setOf("cut.bottom", "cylinder.side0")) {
                val turn = back.normalAtMiddleOf(edge).distanceTo(beside.normalAtMiddleOf(edge))
                assertTrue(turn < 1e-2, "it runs smoothly into ${beside.name.value}: turned by $turn")
            }
        }
        assertTrue(abs(MassProperties.of(read).volume - MassProperties.of(half).volume) < 1e-2)
    }

    /** A solid in two lumps kept in a document is one solid when it is read again; as other systems get it, it is two. */
    @Test
    fun aSolidInTwoLumpsIsKeptAsOne() {
        val lumps = listOf(0.0, 10.0).map { x ->
            Solids.box(Vec3(5.0, 5.0, 5.0), "box$x", Frame(Vec3(x, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val solid = StepSolid("pair", Body(lumps.flatMap { it.faces }))
        assertEquals(2, StepImport.read(StepExport.write("pair", listOf(solid), "")).size)
        val read = StepImport.read(StepExport.writeOne(solid)).single()
        assertEquals("pair", read.name)
        assertEquals(solid.body().faces.map { it.name }, read.body.faces.map { it.name })
        assertEquals(250.0, MassProperties.of(read.body).volume, 1e-9)
    }

    private companion object {
        const val SLANT = 0.4
        const val RADIUS = 1.0
    }
}
