package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.VertexTable
import dittocad.kernel.boolean.overlapping
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.ScanWork
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A cut costs what its tool reaches, not what the solid already holds: one more hole through a plate of a hundred is
 * checked, traced and looked for as one through a plate of twenty-five is, the plate's own holes left as they stand.
 * The work is counted, never timed, and the solids are what cutting hole by hole has always made.
 */
class LocalCutTest {
    private fun side(across: Int) = PITCH * (across + 1)

    private fun hole(x: Double, y: Double, radius: Double, name: String): Body =
        Solids.cylinder(radius, 3 * THICK, name, Frame.WORLD.copy(origin = Vec3(x, y, -THICK))).orThrow()

    /** A plate with [across] by [across] round holes through it, each a cut of its own. */
    private fun holed(across: Int): Body = (0 until across * across).fold(
        Solids.box(Vec3(side(across), side(across), THICK), "plate", Frame.WORLD).orThrow(),
    ) { plate, k -> Booleans.subtract(plate, hole(PITCH * (1 + k % across), PITCH * (1 + k / across), RADIUS, "hole$k")).orThrow() }

    /** What one cut did: loops and edges its check held against the rest, loops walked and holes sought to split faces, edges scanned. */
    private data class Work(val loops: Long, val edges: Long, val walked: Long, val sought: Long, val scanned: Long)

    private fun cut(plate: Body, tool: Body): Pair<Body, Work> {
        val before = Work(CheckWork.loops, CheckWork.edges, BooleanWork.loops, BooleanWork.holes, ScanWork.edges)
        val made = Booleans.subtract(plate, tool).orThrow()
        return made to Work(
            CheckWork.loops - before.loops,
            CheckWork.edges - before.edges,
            BooleanWork.loops - before.walked,
            BooleanWork.holes - before.sought,
            ScanWork.edges - before.scanned,
        )
    }

    private fun plateVolume(across: Int) = side(across) * side(across) * THICK

    private fun plateArea(across: Int) = 2.0 * side(across) * side(across) + 4.0 * side(across) * THICK

    private fun disc(radius: Double) = PI * radius * radius

    private fun wall(radius: Double) = 2.0 * PI * radius * THICK

    @Test
    fun oneMoreHoleCostsAPlateOfAHundredWhatItCostsAPlateOfTwentyFive() {
        val between = PITCH * 1.5
        val (few, many) = listOf(FEW, MANY).map { across -> cut(holed(across), hole(between, between, RADIUS, "more")) }
        listOf(FEW to few.first, MANY to many.first).forEach { (across, made) ->
            val holes = across * across + 1
            assertSolid(
                made,
                plateVolume(across) - holes * disc(RADIUS) * THICK,
                plateArea(across) - 2.0 * holes * disc(RADIUS) + holes * wall(RADIUS),
                faces = BOX_FACES + holes,
            )
        }
        // The plate's two faces each hold their outline and the new hole against the rest, the new wall its two rims.
        assertEquals(few.second.loops, many.second.loops, "loops held against the rest: $few, $many")
        assertTrue(many.second.loops <= LOOPS_HELD, "loops held against the rest: ${many.second}")
        assertEquals(few.second.edges, many.second.edges, "edges held against the rest")
        assertEquals(few.second.walked, many.second.walked, "loops walked to split the faces")
        assertEquals(few.second.sought, many.second.sought, "holes looked for in the faces split")
        // A scan across the plate passes the holes of one row: twice as many, where the plate holds four times as many.
        assertTrue(many.second.scanned < 2 * few.second.scanned, "edges scanned: ${few.second.scanned}, ${many.second.scanned}")
    }

    @Test
    fun theHolesAHoleCutLeavesAloneStayTheVeryFacesTheyWere() {
        val plate = holed(FEW)
        val made = Booleans.subtract(plate, hole(PITCH * 1.5, PITCH * 1.5, RADIUS, "more")).orThrow()
        val walls = plate.faces.filter { it.name.value.startsWith("hole") }
        assertEquals(FEW * FEW, walls.size, "walls of the plate's holes")
        walls.forEach { wall -> assertSame(wall, made.faces.single { it.name == wall.name }, "${wall.name} after the cut") }
    }

    @Test
    fun aHoleCutAcrossAnothersRimIsTracedThroughBoth() {
        val plate = holed(FEW)
        // Its axis on the first hole's rim: the two rims cross, and the plate loses the two discs less the lens they share.
        val made = Booleans.subtract(plate, hole(PITCH + RADIUS, PITCH, RADIUS, "more")).orThrow()
        val lens = 2.0 * RADIUS * RADIUS * acos(HALF) - HALF * RADIUS * sqrt(3.0) * RADIUS
        val holes = FEW * FEW + 1
        val properties = checkedProperties(made)
        assertNear(plateVolume(FEW) - (holes * disc(RADIUS) - lens) * THICK, properties.volume, what = "volume")
        assertEquals(BOX_FACES + holes, made.faces.size, "faces: ${made.faces.map { it.name }}")
    }

    @Test
    fun aWideCutTakesTheHolesItSwallowsAndLeavesTheRest() {
        val plate = holed(FEW)
        val swallowed = 4
        val made = Booleans.subtract(plate, hole(PITCH * 1.5, PITCH * 1.5, PITCH, "wide")).orThrow()
        val left = FEW * FEW - swallowed
        assertSolid(
            made,
            plateVolume(FEW) - (left * disc(RADIUS) + disc(PITCH)) * THICK,
            plateArea(FEW) - 2.0 * (left * disc(RADIUS) + disc(PITCH)) + left * wall(RADIUS) + wall(PITCH),
            faces = BOX_FACES + left + 1,
        )
    }

    @Test
    fun aVertexIsLookedForInTheCellsItCanLieInAndFoundAsAmongAll() {
        val tolerance = Tolerance.DEFAULT
        val random = Random(SEED)
        val table = VertexTable(tolerance)
        val known = ArrayList<Vertex>()
        repeat(POINTS) {
            // Half the points lie within a few tolerances of one already there, either side of the tolerance.
            val near = known.takeIf { it.isNotEmpty() && random.nextBoolean() }?.random(random)?.position
            val step = Vec3(random.nextDouble(-2.0, 2.0), random.nextDouble(-2.0, 2.0), random.nextDouble(-2.0, 2.0)) * tolerance.linear
            val at = near?.plus(step) ?: Vec3(random.nextDouble(SPREAD), random.nextDouble(SPREAD), random.nextDouble(SPREAD))
            val nearest = known.filter { it.position.distanceTo(at) <= tolerance.linear }.minByOrNull { it.position.distanceTo(at) }
            val looked = table.looked
            val found = table.at(at)
            assertTrue(table.looked - looked <= CORNER_CELLS, "${table.looked - looked} cells looked in for one point")
            if (nearest == null) known += found else assertSame(nearest, found, "the vertex at $at")
        }
        assertTrue(known.size in POINTS / 2 until POINTS, "${known.size} vertices of $POINTS points")
        assertTrue(table.looked < POINTS * CELLS_A_POINT, "${table.looked} cells looked in for $POINTS points")
    }

    @Test
    fun theBoxesThatMeetAreFoundAsHoldingEveryPairFindsThem() {
        val random = Random(SEED)
        val box = { reach: Double ->
            val low = Vec3(random.nextDouble(reach), random.nextDouble(SPREAD), random.nextDouble(SPREAD))
            Aabb(low, low + Vec3(random.nextDouble(BOX), random.nextDouble(BOX), random.nextDouble(BOX)))
        }
        // A small solid's boxes among a large one's: most of the large one's lie clear of all of them.
        val large = List(BOXES) { box(SPREAD) }
        val small = List(BOXES / 10) { box(SPREAD / 10) }
        listOf(large to small, small to large, large to large, large to emptyList()).forEach { (first, second) ->
            val every = first.flatMap { one -> second.filter { one.overlaps(it, MARGIN) }.map { one to it } }
            assertEquals(every, overlapping(first, second, MARGIN, { it }, { it }), "${first.size} boxes against ${second.size}")
        }
    }

    private companion object {
        const val SEED = 20261116
        const val FEW = 5
        const val MANY = 10
        const val PITCH = 20.0
        const val THICK = 5.0
        const val RADIUS = 3.0
        const val HALF = 0.5
        const val BOX_FACES = 6

        /** Two loops of each of the plate's two faces and the two rims of the new hole's wall. */
        const val LOOPS_HELD = 6L
        const val POINTS = 4_000
        const val SPREAD = 100.0

        /** A point in the corner of its cell is looked for in the eight cells that meet there. */
        const val CORNER_CELLS = 8L

        /** Fewer cells than this a point on the whole: all twenty-seven round its own were looked in before. */
        const val CELLS_A_POINT = 5L
        const val BOXES = 400
        const val BOX = 8.0
        const val MARGIN = 1e-6
    }
}
