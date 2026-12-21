package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RefilledSlot
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.locatingFace
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RefilledSlotTest {
    private val fit = Tolerance.DEFAULT
    private val stem = 0.3
    private val width = 0.5
    private val length = 1.25
    private val depth = 1.5
    private val push = 0.55

    private fun cap(): Body {
        val a = 0.8
        val h = 3.0
        val radius = sqrt(a * a + h * h)
        val tip = Vec2(0.0, 0.0)
        val edges = listOf(
            Segment.LineTo(Vec2(a, 0.0)),
            Segment.ArcTo(Vec2(radius, h), Vec2(0.0, h), true),
            Segment.LineTo(Vec2(radius, h + 1.0)),
            Segment.LineTo(Vec2(0.0, h + 1.0)),
            Segment.LineTo(tip),
        )
        val profile = Profile(ProfileLoop.Path(tip, edges))
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(profile, frame, axis, 2 * PI, "head", fit).orThrow()
    }

    private fun recess(): Part {
        val r = length
        val b = width / 2
        val a = stem
        val profile = Profile.polygon(
            listOf(
                Vec2(-r, -b),
                Vec2(-a, -b),
                Vec2(-a, -r),
                Vec2(a, -r),
                Vec2(a, -b),
                Vec2(r, -b),
                Vec2(r, b),
                Vec2(a, b),
                Vec2(a, r),
                Vec2(-a, r),
                Vec2(-a, b),
                Vec2(-r, b),
            ),
        )
        val tool = Solids.extrude(profile, Frame(-Vec3.Z, Vec3.X, Vec3.Y), depth + 1.0, "cut").orThrow()
        val stock = Booleans.subtract(cap(), tool).orThrow()
        val step = StepExport.write("head", listOf(StepSolid("head", stock)), "")
        return StepDocuments.read(step, "head.step", asDocument = false).document.parts.single()
    }

    private fun body(part: Part): Body {
        val result = Evaluator().evaluate(part)
        assertTrue(result.problems.isEmpty(), result.problems.toString())
        val made = result.bodies.values.single().laidOut()
        assertTrue(BodyCheck.findings(made).isEmpty())
        return made
    }

    private fun side(stock: Body) = stock.faces.single { face ->
        face.surface is Plane && face.edges.all { edge ->
            edge.midpoint.x < 0 && abs(edge.midpoint.y + width / 2) <= fit.linear
        }
    }

    private fun shift(land: FaceReference, distance: Double) = FaceLocation(land, listOf("0 mm", "$distance mm", "0 mm"))

    @Test
    fun onlyTheStripUpToTheRoundCloses() {
        val blank = recess()
        val stock = body(blank)
        val wall = side(stock)
        val land = FaceReference(wall.name.value)
        val floor = stock.facesBeside(wall).single { f -> f.edges.all { abs(it.midpoint.z - depth) <= fit.linear } }
        val edge = EdgeReference(land, FaceReference(floor.name.value))
        val request = BlendFeature(listOf(edge), "0.6 mm")
        val (rounded, id) = blank.adding("roll", request)
        val raised = rounded.locatingFace(shift(land, push), null)
        val closed = body(blank.locatingFace(shift(land, push), null))
        assertNull(closed.faceNamed(wall.name))
        fun check(part: Part, radius: Double) {
            val result = body(part)
            val arc = result.faces.mapNotNull { it.surface as? Cylinder }.single { it.radius < depth }
            assertEquals(radius, arc.radius, fit.linear)
            val back = body(part.locatingFace(shift(land, 0.0), null))
            val filled = MassProperties.of(closed).volume - MassProperties.of(stock).volume
            val retained = width * radius * (length - stem)
            assertEquals(filled - retained, MassProperties.of(result).volume - MassProperties.of(back).volume, fit.linear)
        }
        check(raised, 0.6)
        check(raised.updating(id) { it.copy(definition = request.copy(size = "0.7 mm")) }, 0.7)
    }

    @Test
    fun onlyACompleteClearCrossingCanCarryTheRound() {
        val stock = body(recess())
        val wall = side(stock)
        val floor = stock.facesBeside(wall).single { f -> f.edges.all { abs(it.midpoint.z - depth) <= fit.linear } }
        val moved = Shells.shiftFace(stock, wall.name, Vec3.Y * push).orThrow()
        val path = assertNotNull(RefilledSlot.of(stock, moved, wall, fit))
        assertTrue(path.supports(moved, floor.name))
        assertNull(path.rounded(stock, floor.name, 0.6, "roll"))
        assertNull(path.rounded(moved, wall.name, 0.6, "roll"))
        assertNull(RefilledSlot.of(stock, stock, wall, fit))
        val frame = Frame(Vec3(-1.0, -0.1, 0.2), Vec3.X, Vec3.Y)
        val insert = Solids.box(Vec3(0.2, 0.2, 0.2), "insert", frame).orThrow()
        val blocked = Body(stock.faces + insert.faces)
        assertNull(RefilledSlot.of(blocked, moved, wall, fit))
        val ring = Profile.polygon(listOf(Vec2(4.0, 0.0), Vec2(5.0, 0.0), Vec2(5.0, depth), Vec2(4.5, depth)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val collar = Solids.revolve(ring, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "collar", fit).orThrow()
        val enclosed = Body(stock.faces + collar.faces)
        val shut = Shells.shiftFace(enclosed, wall.name, Vec3.Y * push).orThrow()
        assertNotNull(RefilledSlot.of(enclosed, shut, wall, fit))
        assertTrue(shut.faceNamed(collar.faces.first().name) === collar.faces.first())
        val across = Vec3.Y * push + Vec3.X * stem
        val slanted = Shells.shiftFace(stock, wall.name, across).orNull()
        assertNull(slanted?.let { RefilledSlot.of(stock, it, wall, fit) })
    }

    @Test
    fun otherShellsDoNotAddRimWork() {
        val stock = body(recess())
        val wall = side(stock)
        val floor = stock.facesBeside(wall).single { f -> f.edges.all { abs(it.midpoint.z - depth) <= fit.linear } }
        val moved = Shells.shiftFace(stock, wall.name, Vec3.Y * push).orThrow()
        fun reads(count: Int): Int {
            val outside = List(count) { i ->
                val frame = Frame(Vec3(20.0, 2.0 * i, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", frame).orThrow().faces
            }.flatten()
            val before = Body(stock.faces + outside)
            val after = Body(moved.faces + outside)
            var seen = 0
            val rim = assertNotNull(RefilledSlot.of(before, after, wall, fit) { edge -> before.facesOn(edge).also { seen += it.size } })
            val made = assertNotNull(rim.rounded(after, floor.name, 0.6, "roll"))
            assertTrue(made.faceNamed(outside.last().name) === outside.last())
            assertEquals(1, made.faces.mapNotNull { it.surface as? Cylinder }.count { it.radius < depth })
            return seen
        }
        val small = reads(10)
        assertTrue(small > 0)
        assertEquals(small, reads(1000))
    }
}
