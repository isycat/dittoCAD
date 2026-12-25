package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FillRim
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Lofts
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.SmoothFill
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Shapes that were made up where the operation defines an exact one, each held to what the operation promises
 * ([Promises]). A fault still open is in [OPEN] by its number: its test then asks that the promise is still broken, so
 * the one that mends it takes the number off, and it can't come back unseen.
 */
class PromisesTest {
    private val block = box(40.0, 30.0, 20.0)
    private val lowStep = Booleans.subtract(block, box(25.0, 50.0, 12.0, Vec3(20.0, -10.0, 18.0), "cut")).orThrow()
    private val shaft = Booleans.union(cylinder(8.0, 20.0), cylinder(5.0, 40.0)).orThrow()
    private val turned = Transform.rotation(Vec3(3.0, 1.0, 2.0), 0.7, Vec3(1.0, 2.0, 0.5).normalized())

    @Test
    fun aFilletKeepsItsRadiusPastRoundedCorners() = holds(1) {
        val rounded = Blends.fillet(block, uprights(block), 1.0, "u").orThrow()
        fillets(rounded, level(rounded, 20.0).associateWith { 3.0 })
    }

    @Test
    fun aCornerOfUnequalFilletsStaysWithinTheSolid() = holds(2) {
        val corner = at(block, Vec3(40.0, 30.0, 20.0))
        listOf(listOf(5.0, 5.0, 2.0), listOf(1.0, 1.0, 1.05)).flatMap { fillets(block, corner.zip(it).toMap()) }
    }

    @Test
    fun aFilletEndsTheSameOnATurnedPart() = holds(3) {
        val rounded = Blends.fillet(block, uprights(block), 3.0, "u").orThrow()
        val rim = level(rounded, 20.0)
        val arc = rim.first { it.curve is Circle }
        val picked = listOf(arc, rim.first { it !== arc && it.startVertex in listOf(arc.startVertex, arc.endVertex) })
        val moved = rounded.transformed(turned)
        val same = picked.map { moved.edges[rounded.edges.indexOf(it)] }
        val fillet = Promises.same(
            Blends.fillet(rounded, picked, 3.0, "f").orNull(),
            Blends.fillet(moved, same, 3.0, "f").orNull(),
            "the fillet on the turned part",
        )
        val narrow = Blends.fillet(block, uprights(block), 1.0, "u").orThrow()
        val one = level(narrow, 20.0).first { it.curve is Circle }
        fillet + Promises.same(
            Blends.chamfer(narrow, listOf(one), 0.9, "c").orNull(),
            Blends.chamfer(narrow, listOf(one), 0.9, "c", second = 0.9 + 1e-9).orNull(),
            "the chamfer of two equal distances",
        )
    }

    @Test
    fun aFilletHigherThanItsStepLeavesTheFloorBelow() = holds(4) {
        val corner = at(lowStep, Vec3(20.0, 0.0, 20.0))
        listOf(2.0, 2.1, 2.5, 4.0).flatMap { radius -> fillets(lowStep, corner.associateWith { radius }) }
    }

    @Test
    fun pullingARoundRoundsNoOtherEdge() = holds(5) {
        val flatted = Booleans.subtract(cylinder(12.0, 20.0), box(30.0, 40.0, 40.0, Vec3(7.0, -20.0, -10.0), "cut")).orThrow()
        val upright = flatted.edges.first { it.curve is Line && it.midpoint.y < -1.0 && abs(it.midpoint.z - 10.0) < 1e-9 }
        val end = shaft.edges.first { it.curve is Circle && abs(it.midpoint.z - 40.0) < 1e-9 }
        listOf(flatted to upright, shaft to end).flatMap { (body, edge) ->
            val made = Blends.fillet(body, listOf(edge), 2.5, "f").orThrow()
            val round = made.faces.single { it.name.value.startsWith("f[") }.name
            listOf(-0.2, 0.2).flatMap { Promises.onlyChanged(made, Shells.moveFace(made, round, it).orThrow(), setOf(round)) }
        }
    }

    @Test
    fun aFreeFormCornerIsResizedWithItsFillets() = holds(6) {
        val upright = Blends.fillet(block, uprights(block).filter { it.midpoint.x > 20.0 && it.midpoint.y > 15.0 }, 8.0, "u").orThrow()
        val rim = level(upright, 20.0).filter { it.curve is Circle || it.midpoint.x > 39.9 || it.midpoint.y > 29.9 }
        val made = Blends.fillet(upright, rim, 3.0, "f").orThrow()
        val filled = freeForm(made, made.faces.single { it.surface is Torus })
        val straight = filled.faces.filter { it.surface is Cylinder && it.name.value.startsWith("f[") }.map { it.name }.toSet()
        val exact = Blends.fillet(upright, rim, 2.4, "f").orThrow()
        Promises.same(exact, Rounds.resize(filled, straight, 2.4, alone = true).orNull(), "the resized corner")
    }

    @Test
    fun aShellOpenAtItsEndKeepsItsWall() = holds(7) {
        val foot = LoftSection.Planar(Profile.rectangle(24.0, 24.0), Frame(Vec3(-12.0, -12.0, 0.0), Vec3.X, Vec3.Y))
        val loft = Lofts.loft(listOf(foot, circle(8.0, 20.0)), "l").orThrow()
        val open = loft.faces.single { it.name.value.endsWith("end") }
        val made = Shells.shell(loft, 2.5, setOf(open.name), "hollow").orThrow()
        val outer = loft.faces.filter { it !== open }
        Promises.ofWall(made, outer, 2.5) { it.name.value.contains("hollow") }
    }

    @Test
    fun filletsThatTouchComeOffTogether() = holds(8) {
        val land = shaft.faces.first { face -> face.edges.all { abs(it.midpoint.z - 20.0) < 1e-9 } }
        listOf(1.0, 1.4, 1.5).flatMap { radius ->
            val made = Blends.fillet(shaft, land.edges.filter { it in Blends.sharp(shaft, shaft.edges) }, radius, "f").orThrow()
            val bare = Rounds.remove(made, made.faces.filter { it.name.value.startsWith("f[") }.map { it.name }.toSet()).orThrow()
            Promises.same(shaft, bare, "the shaft without its fillets of $radius mm") + BodyCheck.findings(bare).map { it.toString() }
        }
    }

    @Test
    fun aRunOutBesideARoundedUprightIsDrawn() = holds(9) {
        val rounded = Blends.fillet(block, uprights(block), 8.0, "u").orThrow()
        level(rounded, 20.0).filter { it.curve is Line }.mapNotNull { edge ->
            val made = Blends.fillet(rounded, listOf(edge), 4.0, "f").orThrow()
            (Tessellator().mesh(made) as? Outcome.Failed)?.toString()
        }
    }

    @Test
    fun aLoftThroughWideningSectionsHasNoWaist() = holds(10) {
        val made = Lofts.loft(listOf(circle(10.0, 0.0), circle(12.0, 10.0), circle(22.0, 14.0)), "l").orThrow()
        val waist = Tessellator().mesh(made).orThrow().faces.filter {
            !it.face.name.value.endsWith("start") &&
                !it.face.name.value.endsWith("end")
        }
            .flatMap { it.positions }.minOf { hypot(it.x, it.y) }
        listOfNotNull("the loft narrows to $waist mm".takeIf { waist < 10.0 - Promises.EXACT })
    }

    private fun holds(fault: Int, broken: () -> List<String>) {
        val found = broken()
        if (fault in OPEN) {
            assertTrue(found.isNotEmpty(), "fault $fault is mended: take it off OPEN")
        } else {
            assertEquals(emptyList(), found, "fault $fault")
        }
    }

    private fun fillets(body: Body, radii: Map<Edge, Double>): List<String> =
        Promises.ofFillet(body, Blends.filletEach(body, radii, "f").orThrow(), radii)

    private fun uprights(body: Body): List<Edge> = body.edges.filter { edge ->
        edge.curve is Line && (edge.startVertex.position - edge.endVertex.position).let { hypot(it.x, it.y) < 1e-6 && abs(it.z) > 1e-6 }
    }

    private fun level(body: Body, z: Double): List<Edge> =
        body.edges.filter { edge -> listOf(edge.midpoint, edge.startVertex.position).all { abs(it.z - z) < 1e-6 } }

    private fun at(body: Body, corner: Vec3): List<Edge> =
        body.edges.filter { edge -> listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(corner) < 1e-6 } }

    private fun circle(radius: Double, z: Double): LoftSection =
        LoftSection.Planar(Profile.circle(radius), Frame(Vec3(0.0, 0.0, z), Vec3.X, Vec3.Y))

    /** [body] with [face] on a free-form surface through the same edges, as files write a corner. */
    private fun freeForm(body: Body, face: Face): Body {
        val rims = face.loops.single().coedges.map { use ->
            val other = body.facesOn(use.edge).single { it !== face }
            FillRim(use.edge.curve, use.startParameter to use.endParameter, normal = other::normalAt)
        }
        val surface = checkNotNull(SmoothFill(rims, Tolerance.DEFAULT.linear).surface)
        return carriedBody(body, mapOf(face to listOf(Face(surface, true, face.loops, face.name, face.origins))), emptyList())
    }

    private companion object {
        /** The faults still open. */
        val OPEN = setOf(3, 4, 5, 6, 7, 8, 10)
    }
}
