package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Heals
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A face that cannot be deleted alone, and what it goes with (regression case 425): the hole, pocket or boss it is
 * part of, found from the one face. A delete gives a whole solid or is refused; it never gives a solid that is not one,
 * as deleting the wall of a boss on a file's solid did.
 */
class DeleteWholeTest {
    private val plate = box(60.0, 40.0, 10.0, name = "plate")

    private fun named(body: Body, prefix: String): Set<FaceName> =
        body.faces.map { it.name }.filterTo(HashSet()) { it.value.startsWith(prefix) }

    private fun at(z: Double) = Frame.WORLD.copy(origin = Vec3(0.0, 0.0, z))

    /** A disc 4 thick with a shaft 6 long standing on it and a tip 5 long on the shaft. */
    private fun post(): Body {
        val shafted = Booleans.union(cylinder(10.0, 4.0, name = "disc"), cylinder(4.0, 6.0, at(4.0), "shaft")).orThrow()
        return Booleans.union(shafted, cylinder(2.0, 5.0, at(10.0), "tip")).orThrow()
    }

    private fun refused(body: Body, face: FaceName) =
        assertTrue(Heals.deleteFaces(body, setOf(face)) is Outcome.Failed, "${face.value} cannot go alone")

    @Test
    fun anyFaceOfAPocketGoesWithThePocket() {
        val pocketed = Booleans.subtract(plate, box(20.0, 10.0, 10.0, at = Vec3(20.0, 15.0, 5.0), name = "pocket")).orThrow()
        val pocket = named(pocketed, "pocket")
        assertEquals(5, pocket.size, "four walls and a floor")
        pocket.forEach { face ->
            refused(pocketed, face)
            assertEquals(pocket, Heals.wholeOf(pocketed, setOf(face)), "what ${face.value} goes with:")
        }
        assertNear(24000.0, checkedProperties(Heals.deleteFaces(pocketed, pocket).orThrow()).volume)
    }

    /**
     * A chamfer round the top of a block with rounded corners: a flat piece of it cannot go alone, the turn beside it
     * having no corner to end at, and goes with the whole chamfer, which comes off and leaves the rim sharp (owner
     * regression case 425: the chamfer round the foot of the reference part).
     */
    @Test
    fun aPieceOfAChamferGoesWithTheChamferRoundItsCorners() {
        val block = box(40.0, 30.0, 10.0, name = "block")
        val top = FaceName("block.top")
        val uprights = block.edges.filter { edge -> abs(edge.curve.derivative(edge.start).normalized().z) > 0.5 }
        val rounded = Blends.fillet(block, uprights, 6.0, "corner").orThrow()
        val rim = rounded.faces.single { it.name == top }.edges
        val cut = Blends.chamfer(rounded, rim, 1.0, "bevel").orThrow()
        val bevel = named(cut, "bevel")
        assertEquals(8, bevel.size, "four flat pieces and four turns")
        val flat = cut.faces.filter { it.name in bevel && it.surface is Plane }.map { it.name }
        flat.forEach { face ->
            refused(cut, face)
            assertEquals(bevel, Heals.wholeOf(cut, setOf(face)), "what ${face.value} goes with:")
        }
        val sharp = Heals.deleteFaces(cut, bevel).orThrow()
        assertNear(rounded.properties.volume, checkedProperties(sharp).volume, 1e-9, "the rim sharp again")
        assertEquals(rounded.faces.map { it.name }.toSet(), sharp.faces.map { it.name }.toSet())
    }

    /**
     * The same block, one corner's round deleted: the chamfer's turn round it goes with it, having no corner left to turn,
     * and the chamfer's flat pieces either side run on to meet at the sharp corner, as on a block chamfered with that
     * corner never rounded (door stop front corners).
     */
    @Test
    fun aRoundDeletedUnderAChamfersTurnLeavesTheChamferMitredAtTheSharpCorner() {
        val block = box(40.0, 30.0, 10.0, name = "block")
        val top = FaceName("block.top")
        val uprights = block.edges.filter { edge -> abs(edge.curve.derivative(edge.start).normalized().z) > 0.5 }
        val corner = uprights.maxBy { it.midpoint.x + it.midpoint.y }
        val rounded = Blends.fillet(block, uprights, 6.0, "corner").orThrow()
        val cut = Blends.chamfer(rounded, rounded.faces.single { it.name == top }.edges, 1.0, "bevel").orThrow()
        val inCorner = { face: Face -> face.edges.any { it.midpoint.x > 15.0 && it.midpoint.y > 10.0 } }
        val round = cut.faces.single { it.surface is Cylinder && inCorner(it) }.name
        val turn = cut.faces.single { it.name.value.startsWith("bevel") && it.surface !is Plane && inCorner(it) }.name
        val threeRounded = Blends.fillet(block, uprights - corner, 6.0, "corner").orThrow()
        val expected = Blends.chamfer(threeRounded, threeRounded.faces.single { it.name == top }.edges, 1.0, "bevel").orThrow()
        val sharp = Heals.deleteFaces(cut, setOf(round)).orThrow()
        assertNear(expected.properties.volume, checkedProperties(sharp).volume, 1e-9, "the corner sharp, the chamfer mitred")
        assertEquals(cut.faces.map { it.name }.toSet() - round - turn, sharp.faces.map { it.name }.toSet())
    }

    /** [body] after Delete on [face]: without it where that heals, and otherwise without what it goes with. */
    private fun deleted(body: Body, face: FaceName): Body {
        val alone = Heals.deleteFaces(body, setOf(face)) as? Outcome.Done
        val whole = { checkNotNull(Heals.wholeOf(body, setOf(face))) { "${face.value} goes with nothing" } }
        return alone?.value ?: Heals.deleteFaces(body, whole()).orThrow()
    }

    /** A wall goes with what stands on it and never with what it stands on: the shaft takes the tip, and leaves the disc. */
    @Test
    fun aFaceOfAStackGoesWithWhatStandsOnIt() {
        val post = post()
        val (shaft, tip) = named(post, "shaft") to named(post, "tip")
        assertEquals(2 to 2, shaft.size to tip.size, "each a wall and a top")
        shaft.forEach { face ->
            refused(post, face)
            assertEquals(shaft + tip, Heals.wholeOf(post, setOf(face)), "what ${face.value} goes with:")
            assertNear(400.0 * PI, checkedProperties(deleted(post, face)).volume, what = "the disc alone, less ${face.value}:")
        }
        tip.forEach { face ->
            assertNear(496.0 * PI, checkedProperties(deleted(post, face)).volume, what = "the disc and its shaft, less ${face.value}:")
        }
    }

    /** The disc is the solid: none of its faces can go, alone or with any others short of everything. */
    @Test
    fun aFaceOfTheSolidItselfIsRefusedAndGoesWithNothing() {
        val post = post()
        named(post, "disc").forEach { face ->
            refused(post, face)
            assertNull(Heals.wholeOf(post, setOf(face)), "what ${face.value} goes with:")
        }
    }

    /**
     * A delete the kernel stops on a fault of its own in, as of a fillet beside a face that nothing bounds, is refused
     * as that, and the refusal keeps where the fault was: on the reference STEP file one such fault ended an audit of every
     * face (regression case 425). Beside a face whose loop does not close the corner it leaves cannot be walked round, which is
     * refused as a corner that cannot be split, the kernel no longer stopping on it.
     */
    @Test
    fun aDeleteStoppedOnAFaultIsRefusedAndKeepsWhereTheFaultWas() {
        val rounded = Blends.fillet(plate, Blends.edgesBetween(plate, FaceName("plate.top"), FaceName("plate.side0")), 2.0, "f").orThrow()
        val round = rounded.faces.first { it.name.value.startsWith("f") }.name
        val broken = { name: String, loops: (Face) -> List<Loop> ->
            Body(rounded.faces.map { if (it.name.value == name) Face(it.surface, it.forward, loops(it), it.name) else it })
        }
        val open = broken("plate.side0") { listOf(Loop(it.loops.single().coedges.take(2))) }
        val bare = broken("plate.bottom") { emptyList() }
        val refused = (Heals.deleteFaces(bare, setOf(round)) as Outcome.Failed).failure
        assertTrue(refused.message.startsWith(Heals.FAULT), refused.message)
        assertEquals(listOf(round), refused.faces)
        assertTrue(!refused.trace.isNullOrBlank(), "where the fault was")
        val unwalked = (Heals.deleteFaces(open, setOf(round)) as Outcome.Failed).failure
        assertTrue("could not be split in two" in unwalked.message, unwalked.message)
    }

    /** A cylinder's wall with one ring round it and no second bounds no band, whichever end it is left with: no whole solid has one. */
    @Test
    fun aWallLeftWithOneRingIsFoundByTheCheck() {
        val post = post()
        val wall = post.faces.first { it.surface is Cylinder && it.name.value.startsWith("shaft") }
        assertEquals(2, wall.loops.size)
        wall.loops.forEach { ring ->
            val open = Body(post.faces.map { if (it === wall) Face(it.surface, it.forward, listOf(ring), it.name) else it })
            val found = BodyCheck.findings(open, Tolerance.DEFAULT).map { it.message }
            assertTrue(found.any { "bounds no area" in it }, "one ring round a wall: $found")
        }
    }
}
