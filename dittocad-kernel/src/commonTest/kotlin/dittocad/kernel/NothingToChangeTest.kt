package dittocad.kernel

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Twist
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * An edit whose right answer is the body as it is hands that body back, and no failure: a blend of size 0 or of edges
 * with no corner, a draft of no angle, a shell whose walls fill the body. One with something to change is made or
 * refused, never handed back unchanged.
 */
class NothingToChangeTest {
    private val block = box(40.0, 30.0, 20.0)

    /** The block with a half round on one end, flush with its long sides: two edges where they meet with no corner. */
    private val rounded = Solids.extrude(
        Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 30.0), Vec2(0.0, 30.0))),
        Frame.WORLD,
        20.0,
        "b",
    ).orThrow().let { Booleans.union(it, cylinder(15.0, 20.0, Frame(Vec3(40.0, 15.0, 0.0), Vec3.X, Vec3.Y))).orThrow() }

    private fun upright(edge: Edge) = abs(edge.startVertex.position.z - edge.endVertex.position.z) > 1.0

    private fun smooth(body: Body): List<Edge> = Blends.sharp(body, body.edges).toSet().let { sharp -> body.edges.filter { it !in sharp } }

    private fun corner(body: Body): Edge = body.edges.first { upright(it) && it.midpoint.x < 1e-9 }

    /** Each fillet's own face of [body], drafted by 3 degrees: how it went, and whether the body kept its volume. */
    private fun draftsOfFilletFaces(body: Body): List<Pair<Outcome<Body>, Boolean>> {
        val before = checkedProperties(body).volume
        return body.faces.filter { it.name.value.startsWith("f[") }.map { face ->
            val made = Shells.draft(body, setOf(face.name), PI / 60, Frame.WORLD)
            made to (made is Outcome.Failed || abs(checkedProperties(made.orThrow()).volume - before) > 1e-3)
        }
    }

    @Test
    fun aDraftOfAFilletsOwnFaceIsMadeOrRefusedNeverHandedBackUnchanged() {
        val ends = block.faces.filter { it.name == FaceName("box.top") || it.name == FaceName("box.bottom") }.flatMap { it.edges }
        val upright = corner(block)
        listOf(listOf(upright), ends, listOf(upright) + ends).forEach { edges ->
            val drafts = draftsOfFilletFaces(Blends.filletMade(block, edges, 3.0, "f").orThrow())
            assertTrue(drafts.isNotEmpty() && drafts.all { it.second }, "every draft changed the body or was refused: $drafts")
        }
    }

    @Test
    fun aBlendOfSize0IsTheBodyAsItIs() {
        val edges = listOf(corner(block))
        assertSame(block, Blends.filletMade(block, edges, 0.0, "f").orThrow())
        assertSame(block, Blends.chamfer(block, edges, 0.0, "f").orThrow())
        assertSame(block, Blends.chamfer(block, edges, 0.0, "f", second = 3.0).orThrow())
        assertSame(block, Blends.chamfer(block, edges, 3.0, "f", second = 0.0).orThrow())
        assertIs<Outcome.Failed>(Blends.filletMade(block, edges, -1.0, "f"))
        assertIs<Outcome.Failed>(Blends.filletMade(block, edges, Double.NaN, "f"))
        assertIs<Outcome.Failed>(Blends.chamfer(block, edges, -1.0, "f"))
        assertIs<Outcome.Failed>(Blends.chamfer(block, edges, 0.0, "f", second = -1.0))
        assertIs<Outcome.Failed>(Blends.chamfer(block, edges, -1.0, "f", second = 0.0))
        assertIs<Outcome.Failed>(Blends.chamfer(block, edges, Double.NaN, "f"))
        assertIs<Outcome.Failed>(Blends.chamfer(block, edges, 0.0, "f", second = -1e-12))
        assertIs<Outcome.Failed>(Blends.chamfer(block, edges, Double.POSITIVE_INFINITY, "f", second = 0.0))
    }

    @Test
    fun aChamferOfSmoothEdgesAloneIsTheBodyAsItIsAndOfOthersWithThemCutsTheOthers() {
        val smooth = smooth(rounded)
        assertEquals(2, smooth.size, "the lines where the round end meets the sides")
        assertSame(rounded, Blends.chamfer(rounded, smooth, 1.0, "c").orThrow())
        val alone = checkedProperties(Blends.chamfer(rounded, listOf(corner(rounded)), 1.0, "c").orThrow()).volume
        val with = checkedProperties(Blends.chamfer(rounded, smooth + corner(rounded), 1.0, "c").orThrow()).volume
        assertEquals(checkedProperties(rounded).volume - 10.0, alone, 1e-6)
        assertEquals(alone, with, 1e-9)
        val unevenAlone = checkedProperties(Blends.chamfer(rounded, listOf(corner(rounded)), 1.0, "c", second = 2.0).orThrow()).volume
        val unevenWith = checkedProperties(Blends.chamfer(rounded, smooth + corner(rounded), 1.0, "c", second = 2.0).orThrow()).volume
        assertEquals(unevenAlone, unevenWith, 1e-9)
    }

    @Test
    fun aFilletWithSmoothEdgeAndRoundedRimRoundsTheRimInBothCornerModes() {
        val column = Blends.fillet(block, block.edges.filter(::upright), 2.0, "u").orThrow()
        val rim = column.facesCalled(FaceName("box.top")).single().edges
        val smoothRail = smooth(column).first(::upright)
        BlendCorner.entries.forEach { mode ->
            val alone = checkedProperties(Blends.filletMade(column, rim, 2.0, "f", corner = mode).orThrow()).volume
            val with = checkedProperties(Blends.filletMade(column, rim + smoothRail, 2.0, "f", corner = mode).orThrow()).volume
            assertEquals(alone, with, 1e-9, "$mode")
        }
    }

    @Test
    fun unrelatedBoxesAddNoCornerWorkToAMixedSelection() {
        val arch = arched()
        val rails = smooth(arch)
        val corner = arch.edges.first { upright(it) && it !in rails }
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 + it * 2.0), "box$it").faces }
            val stock = Body(arch.faces + others)
            val before = BlendWork.turns
            val made = Blends.filletMade(stock, rails + corner, 1.0, "round").orThrow()
            assertTrue(made !== stock)
            BlendWork.turns - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aCutAcrossARealCornerLeavesAPrismOrFailsIfNothingWouldRemain() {
        val edges = listOf(corner(block))
        assertIs<Outcome.Failed>(Blends.filletMade(block, edges, 50.0, "f"))
        val prism = Blends.chamfer(block, edges, 50.0, "c").orThrow()
        assertEquals(4000.0, checkedProperties(prism).volume, 1e-8)
        assertIs<Outcome.Failed>(Blends.chamfer(block, edges, 80.0, "c"))
    }

    @Test
    fun aFilletWhereNoRoundRunsIsTheBodyAsItIsAndOfOthersWithItRoundsTheOthers() {
        val arch = arched()
        val smooth = smooth(arch)
        assertTrue(smooth.isNotEmpty())
        assertSame(arch, Blends.filletMade(arch, smooth, 1.0, "f").orThrow())
        assertIs<Outcome.Failed>(Blends.fillet(arch, smooth, 1.0, "f"), "a construction that needs the round is told there is none")
        val sharp = arch.edges.first { upright(it) && it !in smooth }
        val alone = checkedProperties(Blends.filletMade(arch, listOf(sharp), 1.0, "f").orThrow()).volume
        val with = checkedProperties(Blends.filletMade(arch, smooth + sharp, 1.0, "f").orThrow()).volume
        assertTrue(alone < checkedProperties(arch).volume - 1.0, "the sharp edge is rounded")
        assertEquals(alone, with, 1e-9)
    }

    /** A rod of radius 10 lying over a block as wide as it: its sides fall straight into the block's. */
    private fun arched(): Body {
        val base = box(20.0, 10.0, HIGH)
        val rod = Solids.extrude(
            Profile.circle(10.0, Vec2(10.0, HIGH)),
            Frame(Vec3(0.0, 10.0, 0.0), Vec3.X, Vec3.Z),
            10.0,
            "rod",
        ).orThrow()
        return Booleans.union(base, rod).orThrow()
    }

    @Test
    fun aFilletOfTheRadiusARoundHasKeepsIt() {
        val once = Blends.fillet(block, listOf(corner(block)), 4.0, "f").orThrow()
        val rail = smooth(once).first()
        assertSame(once, Blends.filletMade(once, listOf(rail), 4.0, "g").orThrow())
        val larger = checkedProperties(Blends.filletMade(once, listOf(rail), 6.0, "g").orThrow()).volume
        assertEquals(24000.0 - (1 - PI / 4) * 36.0 * 20.0, larger, 1e-6, "another radius sizes the round anew")
    }

    @Test
    fun aBlendTooLargeForTheRoundItsEdgeRunsAlongIsNeverHandedBackUnchanged() {
        val cut = box(20.0, 15.0, 20.0, Vec3(10.0, 7.0, 10.0), "cut")
        val pocket = Booleans.subtract(block, cut).orThrow()
        val inner = pocket.edges.first { upright(it) && it.midpoint.x > 1.0 && it.midpoint.x < 39.0 }
        val softened = Blends.filletMade(pocket, listOf(inner), 0.2, "r").orThrow()
        val round = softened.faces.single { it.name.value.startsWith("r[") }
        val rims = round.edges.filterNot(::upright)
        assertEquals(2, rims.size, "one at the pocket's floor, one at its mouth")
        rims.forEach { rim ->
            listOf(0.1, 0.5, 2.0).forEach { size ->
                val fillet = Blends.filletMade(softened, listOf(rim), size, "f")
                val chamfer = Blends.chamfer(softened, listOf(rim), size, "f")
                listOf(fillet, chamfer).forEach { made ->
                    val body = (made as? Outcome.Done)?.value ?: return@forEach
                    assertTrue(body.edges.none { it.midpoint.distanceTo(rim.midpoint) < 1e-6 }, "$size at ${rim.midpoint}: left sharp")
                }
            }
        }
    }

    @Test
    fun aFilletWiderThanTheWholeLedgeItsEdgeEndsTakesTheLedgeAway() {
        // A ledge of four corners, 0.1 mm high, whose longest side is 0.466 mm.
        val outline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(0.23163, -0.08148), Vec2(0.52638, 0.2143), Vec2(0.38419, 0.26432)))
        val ledge = Solids.extrude(outline, Frame(Vec3(10.0, 10.0, 20.0), Vec3.X, Vec3.Y), 0.1, "ledge").orThrow()
        val ledged = Booleans.union(block, ledge).orThrow()
        val edge = ledged.edges.first { it.midpoint.distanceTo(Vec3(10.192095, 10.13216, 20.1)) < 1e-6 }
        val made = Blends.filletMade(ledged, listOf(edge), 0.5, "f").orThrow()
        assertNear(checkedProperties(block).volume, checkedProperties(made).volume, 1e-6, "the ledge is gone:")
    }

    @Test
    fun aDraftOfNoAngleIsTheBodyAsItIs() {
        val side = setOf(FaceName("box.side0"))
        assertSame(block, Shells.draft(block, side, 0.0, Frame.WORLD).orThrow())
        assertIs<Outcome.Failed>(Shells.draft(block, setOf(FaceName("box.none")), 0.0, Frame.WORLD))
        assertIs<Outcome.Failed>(Shells.draft(block, side, -0.1, Frame.WORLD))
        assertIs<Outcome.Failed>(Shells.draft(block, side, Double.NaN, Frame.WORLD))
        assertIs<Outcome.Failed>(Shells.offset(block, Double.NaN))
        assertSame(block, Shells.offset(block, 0.0).orThrow())
        assertSame(block, Shells.turnFace(block, FaceName("box.top"), Line(Vec3.ZERO, Vec3.X), 0.0).orThrow())
        assertIs<Outcome.Failed>(Shells.turnFace(block, FaceName("box.top"), Line(Vec3.ZERO, Vec3.X), Double.NaN))
    }

    @Test
    fun onlyAFiniteThicknessCanFillTheBody() {
        listOf(Double.NaN, Double.POSITIVE_INFINITY).forEach { size ->
            assertIs<Outcome.Failed>(Shells.shell(block, size, emptySet(), "s"))
        }
    }

    @Test
    fun aShellWhoseWallsFillTheBodyIsTheBodyAsItIs() {
        val plate = box(40.0, 30.0, 4.0)
        val drilled = Booleans.subtract(plate, cylinder(5.0, 10.0, Frame(Vec3(20.0, 15.0, -3.0), Vec3.X, Vec3.Y))).orThrow()
        val rod = cylinder(3.0, 30.0)
        val pin = Solids.twisted(Profile.rectangle(3.0, 3.0), Frame.WORLD, listOf(Twist(20.0, PI / 2)), "pin").orThrow()
        val softened = Blends.fillet(plate, plate.edges.filter(::upright), 6.0, "r").orThrow()
        val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val ring = Solids.revolve(Profile.circle(1.5, Vec2(10.0, 0.0)), upright, axis, 2 * PI, "o").orThrow()
        val flat = Profile.polygon(listOf(Vec2(8.0, 0.0), Vec2(12.0, 0.0), Vec2(12.0, 1.0), Vec2(8.0, 1.0)))
        val washer = Solids.revolve(flat, upright, axis, 2 * PI, "w").orThrow()
        val filled = listOf(
            Triple(plate, 2.0, emptySet()),
            Triple(plate, 3.0, emptySet()),
            Triple(plate, 4.0, setOf("box.top")),
            Triple(plate, 5.0, setOf("box.top")),
            Triple(plate, 3.0, setOf("box.side0")),
            Triple(drilled, 2.5, emptySet()),
            Triple(drilled, 5.0, setOf("box.top")),
            Triple(rod, 3.0, emptySet()),
            Triple(rod, 4.0, setOf("cylinder.top")),
            Triple(pin, 2.0, emptySet()),
            Triple(plate, 2.5, setOf("box.side0", "box.side1")),
            Triple(softened, 2.5, emptySet()),
            Triple(ring, 1.5, emptySet()),
            Triple(ring, 2.0, emptySet()),
            Triple(washer, 0.5, emptySet()),
            Triple(washer, 0.6, setOf("w.side1")),
        )
        val wrong = filled.mapIndexedNotNull { index, (body, walls, open) ->
            val made = Shells.shell(body, walls, open.map(::FaceName).toSet(), "s")
            "$index: $made".takeIf { (made as? Outcome.Done)?.value !== body }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun aShellWithRoomForAHollowIsNeverHandedBackUnchanged() {
        val step = Booleans.union(box(40.0, 30.0, 4.0), box(20.0, 30.0, 20.0, name = "tall")).orThrow()
        listOf(
            Triple(block, 9.9, emptySet<FaceName>()),
            Triple(block, 2.0, setOf(FaceName("box.top"))),
            Triple(step, 3.0, emptySet()),
            Triple(step, 3.0, setOf(FaceName("box.side1"))),
            Triple(cylinder(3.0, 30.0), 2.9, emptySet()),
        ).forEach { (body, walls, open) ->
            val made = Shells.shell(body, walls, open, "s")
            assertTrue(checkedProperties(made.orThrow()).volume < checkedProperties(body).volume - 1e-6, "walls $walls, open $open")
        }
    }

    private companion object {
        const val HIGH = 12.0
    }
}
