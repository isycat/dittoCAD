package dittocad.viewport

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The painter's order against the reference rasterizer's depth buffer: painting the triangles back to front with no
 * depth test must show, at every pixel, the face the depth buffer shows, but within a pixel of where faces meet.
 */
class PaintingTest {
    private val plate: Body = Booleans.subtract(
        Solids.box(Vec3(60.0, 40.0, 20.0), "plate").orThrow(),
        Solids.cylinder(6.0, 40.0, "drill", Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()

    private val boss: Body = Booleans.union(
        Solids.box(Vec3(60.0, 40.0, 8.0), "base").orThrow(),
        Solids.cylinder(10.0, 30.0, "boss", Frame(Vec3(30.0, 20.0, 0.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()

    private val block: Body = Solids.box(Vec3(30.0, 30.0, 30.0), "block").orThrow()
    private val rod: Body = Solids.cylinder(8.0, 60.0, "rod", Frame(Vec3(15.0, 15.0, -15.0), Vec3.X, Vec3.Y)).orThrow()

    private fun scene(vararg bodies: Pair<String, Body>) = Scene(
        bodies.map { (id, body) -> SceneBody(id, body, Tessellator(0.05).mesh(body).orThrow(), Rgb(150, 160, 175)) },
    )

    private val width = 200
    private val height = 150

    private fun cameras(scene: Scene): List<Camera> {
        val bounds = scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }
        return listOf(
            Camera.framing(bounds),
            Camera.framing(bounds, yaw = 2.2, pitch = -0.6),
            Camera.framing(bounds, yaw = 0.3, pitch = 1.2),
            Camera.framing(bounds, yaw = -PI / 2, pitch = 0.02),
            Camera.framing(bounds).let { it.copy(distance = it.distance * 0.45) },
        ).flatMap { camera ->
            // Each in perspective and parallel; the last parallel one with its eye inside the scene, which a parallel
            // view shows all the same.
            listOf(camera.copy(projection = Projection.PERSPECTIVE), camera.copy(projection = Projection.ORTHOGRAPHIC))
        } + Camera.framing(bounds, projection = Projection.ORTHOGRAPHIC).let { it.copy(distance = it.distance * 0.1) }
    }

    @Test
    fun aPlateWithAHolePaintsAsTheDepthBufferShowsIt() = agrees(scene("plate" to plate))

    @Test
    fun aBossOnABasePaintsAsTheDepthBufferShowsIt() = agrees(scene("boss" to boss))

    @Test
    fun twoBodiesThroughEachOtherPaintAsTheDepthBufferShowsThem() = agrees(scene("block" to block, "rod" to rod))

    // Apart from the plate, across a plane no body crosses: the block with the rod through it, and a second plate.
    private val farBlock: Body = Solids.box(Vec3(30.0, 30.0, 30.0), "far", Frame(Vec3(90.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
    private val farRod: Body = Solids.cylinder(8.0, 60.0, "farRod", Frame(Vec3(105.0, 15.0, -15.0), Vec3.X, Vec3.Y)).orThrow()
    private val above: Body = Solids.box(Vec3(60.0, 40.0, 5.0), "above", Frame(Vec3(0.0, 0.0, 40.0), Vec3.X, Vec3.Y)).orThrow()

    @Test
    fun bodiesKeptApartAndOrderedApartPaintAsTheDepthBufferShowsThem() {
        val scene = scene("plate" to plate, "far" to farBlock, "rod" to farRod, "above" to above)
        assertEquals(3, DepthOrder.of(scene).pieces.size, "the plate, the plate above it, and the block with the rod through it")
        agrees(scene)
    }

    @Test
    fun aGroupUnchangedKeepsItsOrderAndOnlyWhatChangedIsOrderedAgain() {
        val first = scene("plate" to plate, "far" to farBlock, "rod" to farRod)
        val before = DepthOrder.of(first)
        val moved = Solids.box(Vec3(60.0, 40.0, 20.0), "plate2", Frame(Vec3(0.0, 0.0, -50.0), Vec3.X, Vec3.Y)).orThrow()
        val next = Scene(first.bodies.drop(1) + scene("plate" to moved).bodies)
        val after = DepthOrder.of(next, previous = before)
        val kept = before.pieces.single { it.bodies.size == 2 }
        assertTrue(after.pieces.any { it === kept }, "the block and rod, unchanged, keep their order")
        assertTrue(after.pieces.none { it === before.pieces.single { piece -> piece.bodies.size == 1 } }, "the plate changed")
        agrees(next)
    }

    @Test
    fun anEmptySceneIsOrderedAndPaintsNothing() {
        val empty = DepthOrder.of(Scene(emptyList()))
        assertEquals(0, empty.order(Viewer.at(Vec3(0.0, 0.0, 100.0))).size)
    }

    private fun agrees(scene: Scene) {
        val painter = Painter(DepthOrder.of(scene))
        cameras(scene).forEach { camera ->
            val reference = Rasterizer().render(scene, camera, width, height)
            val painted = paintIds(painter.paint(camera, width, height, Look(emptyList(), Rgb(0, 0, 0), 1.0)))
            val compared = pixels(step = 1).count { (x, y) -> reference.idAt(x, y) != 0 || painted[y * width + x] != 0 }
            assertTrue(compared > 500, "the scene covers too little of the image from $camera: $compared pixels")
            pixels(step = 1).forEach { (x, y) ->
                val actual = painted[y * width + x]
                assertTrue(
                    actual == reference.idAt(x, y) || onBoundary(reference, x, y),
                    "$camera: pixel ($x, $y) shows face $actual where the depth buffer shows ${reference.idAt(x, y)}",
                )
            }
        }
    }

    @Test
    fun pickingFindsTheFaceTheDepthBufferShowsButAtBoundaries() {
        val scene = scene("block" to block, "rod" to rod)
        val picking = Picking(scene)
        cameras(scene).forEach { camera ->
            val reference = Rasterizer().render(scene, camera, width, height)
            pixels(step = 3).forEach { (x, y) ->
                val picked = picking.faceAt(camera.ray(x + 0.5, y + 0.5, width, height))
                assertTrue(
                    picked == scene.keyOf(reference.idAt(x, y)) || onBoundary(reference, x, y),
                    "$camera: pixel ($x, $y) picks $picked where the depth buffer shows ${scene.keyOf(reference.idAt(x, y))}",
                )
            }
        }
    }

    /** Every [step]th pixel of the image but its border, row by row. */
    private fun pixels(step: Int): List<Pair<Int, Int>> =
        (1 until height - 1 step step).flatMap { y -> (1 until width - 1 step step).map { x -> x to y } }

    /** Whether pixel ([x], [y]) is within a pixel of a place where [frame] changes face. */
    private fun onBoundary(frame: RenderedFrame, x: Int, y: Int): Boolean =
        (-1..1).flatMap { dy -> (-1..1).map { dx -> frame.idAt(x + dx, y + dy) } }.toSet().size > 1

    @Test
    fun aSheetThroughABlockShowsWhereItIsInFrontAndIsHiddenWhereTheBlockIs() {
        val scene = scene("block" to block)
        // Across the block's middle, wider than it, as a construction plane is drawn.
        val sheet = Sheet.square(Vec3(15.0, 15.0, 15.0), Vec3.X, Vec3.Y, 60.0)
        val see = 0x80FF0000.toInt()
        val camera = Camera.framing(block.bounds, pitch = 1.2)
        val painted = Painter(
            DepthOrder.of(scene, listOf(sheet)),
        ).paint(camera, width, height, Look(emptyList(), Rgb(0, 0, 0), 1.0, listOf(see)))
        val ids = paintIds(painted)
        val sheetId = scene.faces.size + 1
        fun idAt(point: Vec3) = camera.project(point, width, height)?.pixel
            ?.takeIf { it.x in 0.0..width - 1.0 && it.y in 0.0..height - 1.0 }?.let { ids[it.y.toInt() * width + it.x.toInt()] }
        val top = idAt(Vec3(15.0, 15.0, 30.0))
        assertTrue(top != sheetId && top != 0, "over the block's top, the top, in front of the sheet, shows: $top")
        // Points of the sheet a little way out from the block, in the image.
        val beside = (0 until 16).map { it * PI / 8 }.mapNotNull { idAt(Vec3(15.0 + 25 * cos(it), 15.0 + 25 * sin(it), 15.0)) }
        assertTrue(beside.isNotEmpty() && sheetId in beside, "beside the block, the sheet shows: $beside")
        val sheetColours = painted.faces.indices.filter { painted.faces[it] == sheetId }.map { painted.colors[it * 3] ushr 24 }
        assertTrue(sheetColours.isNotEmpty() && sheetColours.all { it <= 0x80 }, "the sheet is see-through: $sheetColours")
    }

    /**
     * Owner report 357: a construction plane is a crisp, flat, see-through fill. Rendered alone, square to the eye and
     * slanted, it paints no stroke at all, every pixel it covers shows its one colour at its one opacity, and across its
     * edge that opacity drops from all of it to none within a pixel: no outline, no feather, no gradient.
     */
    @Test
    fun aSheetRendersAsAFlatFillWithSharpEdgesAndNoOutline() {
        val sheet = Sheet.square(Vec3.ZERO, Vec3.X, Vec3.Y, 20.0)
        val colour = 0x52FF8000
        val look = Look(emptyList(), Rgb(255, 255, 255), 2.0, listOf(colour))
        val bounds = dittocad.kernel.math.Aabb(Vec3(-20.0, -20.0, -1.0), Vec3(20.0, 20.0, 1.0))
        val cameras = listOf(Camera.framing(bounds, yaw = 0.0, pitch = PI / 2 - 0.01), Camera.framing(bounds, yaw = 0.5, pitch = 0.7))
        cameras.forEach { camera ->
            val painted = Painter(DepthOrder.of(Scene(emptyList()), listOf(sheet))).paint(camera, width, height, look)
            val strokes = painted.faces.count { it == 0 }
            assertTrue(painted.faces.isNotEmpty() && strokes == 0, "$camera: no stroke painted, $strokes are")
            assertEquals(setOf(colour), painted.colors.toSet(), "$camera: every corner in the sheet's one colour and opacity")
            val alpha = paintAlphas(painted)
            val full = (colour ushr 24) / 255.0
            val covered = alpha.count { it > 0.0 }
            assertTrue(covered > 2000, "$camera: the sheet covers $covered pixels")
            // Each pixel all of its opacity or none, so across its edge it steps from one to the other: no ramp between.
            assertTrue(alpha.all { it == 0.0 || abs(it - full) < 1e-6 }, "$camera: only all of its opacity or none: ${alpha.toSet()}")
        }
    }

    @Test
    fun aParallelViewDrawsEqualEdgesEquallyLongWhateverTheirDepth() {
        val camera = Camera.framing(block.bounds, projection = Projection.ORTHOGRAPHIC)
        fun onScreen(from: Vec3, to: Vec3): Double {
            val (a, b) = listOf(from, to).map { checkNotNull(camera.project(it, width, height)).pixel }
            return (b - a).length
        }
        val near = onScreen(Vec3(0.0, 0.0, 30.0), Vec3(30.0, 0.0, 30.0))
        val far = onScreen(Vec3(0.0, 30.0, 0.0), Vec3(30.0, 30.0, 0.0))
        assertEquals(near, far, 1e-9, "a parallel view draws the box's near and far edges the same length")
        val perspective = camera.copy(projection = Projection.PERSPECTIVE)
        val nearer = listOf(Vec3(0.0, 0.0, 30.0), Vec3(30.0, 0.0, 30.0)).map { checkNotNull(perspective.project(it, width, height)).pixel }
        val target = listOf(block.bounds.center, block.bounds.center + perspective.right * 30.0).map {
            checkNotNull(perspective.project(it, width, height)).pixel
        }
        val parallel = listOf(block.bounds.center, block.bounds.center + camera.right * 30.0).map {
            checkNotNull(camera.project(it, width, height)).pixel
        }
        assertEquals((target[1] - target[0]).length, (parallel[1] - parallel[0]).length, 1e-9, "both show the target the same size")
        assertTrue((nearer[1] - nearer[0]).length != near, "perspective draws the near edge longer than a parallel view")
    }

    @Test
    fun aViewTurnedAboutAPointKeepsThatPointWhereItIsOnTheScreen() {
        listOf(Projection.PERSPECTIVE, Projection.ORTHOGRAPHIC).forEach { projection ->
            val camera = Camera.framing(block.bounds, projection = projection)
            val pivot = Vec3(30.0, 0.0, 30.0)
            val before = checkNotNull(camera.project(pivot, width, height)).pixel
            val turned = camera.orbitedAbout(pivot, 0.4, -0.3)
            val after = checkNotNull(turned.project(pivot, width, height)).pixel
            assertEquals(before.x, after.x, 1e-9, "$projection")
            assertEquals(before.y, after.y, 1e-9, "$projection")
            assertEquals(camera.yaw + 0.4, turned.yaw, 1e-12)
            assertEquals(camera.distance, turned.distance, 1e-12)
        }
    }

    @Test
    fun perspectiveWithOrthoFacesIsParallelOnlyLookingStraightAlongAnAxis() {
        val camera = Camera.framing(block.bounds)
        assertEquals(Projection.PERSPECTIVE_WITH_ORTHO_FACES, camera.projection, "the default")
        assertTrue(!camera.orthographic, "in perspective from the front-right, above")
        listOf(Vec3.X, Vec3.Y, Vec3.Z, -Vec3.X, -Vec3.Y, -Vec3.Z).forEach { face ->
            assertTrue(camera.turnedTo(face).orthographic, "parallel looking from $face")
        }
        assertTrue(!camera.turnedTo(Vec3(1.0, 1.0, 0.0)).orthographic, "in perspective from an edge of the view cube")
        assertTrue(!camera.turnedTo(Vec3.Z).orbited(0.0, -0.01).orthographic, "in perspective once turned off the face")
        // Orbited until it looks straight down, it stays in perspective unless asked otherwise.
        val overhead = camera.orbited(0.0, Camera.MAX_PITCH)
        assertTrue(!overhead.orthographic, "orbiting face-on keeps perspective")
        assertTrue(overhead.copy(orthoWhenFaceOn = true).orthographic, "unless the option says so")
    }

    @Test
    fun orbitingWithinTheLockAngleOfAFaceLocksTheViewToItAboutThePivot() {
        val degree = PI / 180
        val front = Camera.framing(block.bounds).turnedTo(-Vec3.Y)
        val pivot = Vec3(10.0, 5.0, 3.0)
        val near = front.orbitedAbout(pivot, 3 * degree, -2 * degree).copy(orthoWhenFaceOn = true, faceOnWithin = 5 * degree)
        assertTrue(!near.orthographic, "a few degrees off the front, it is in perspective")
        val locked = near.lockedAbout(pivot)
        assertTrue(locked.orthographic, "locked, it looks straight along the axis and is parallel")
        assertEquals(0.0, (locked.facing - (-Vec3.Y)).length, 1e-12, "along the axis it was nearest")
        // Seen in perspective still, the pivot is where it was on the screen.
        val before = checkNotNull(near.project(pivot, width, height)).pixel
        val after = checkNotNull(locked.copy(orthoWhenFaceOn = false).project(pivot, width, height)).pixel
        assertEquals(0.0, (after - before).length, 1e-6, "the pivot stays put")
        val far = front.orbited(7 * degree, 0.0).copy(orthoWhenFaceOn = true, faceOnWithin = 5 * degree)
        assertEquals(far, far.lockedAbout(pivot), "further off than the angle, nothing locks")
        assertEquals(near.copy(orthoWhenFaceOn = false), near.copy(orthoWhenFaceOn = false).lockedAbout(pivot), "nor without the option")
        val above = front.orbited(0.4, Camera.MAX_PITCH - 4 * degree).copy(orthoWhenFaceOn = true, faceOnWithin = 5 * degree)
        assertTrue(above.lockedAbout(pivot).orthographic, "looking nearly straight down locks to the top")
    }

    @Test
    fun aCameraInsideABodyPaintsOnlyWhatIsInFrontOfIt() {
        val scene = scene("block" to block)
        val inside = Camera(Vec3(15.0, 15.0, 15.0), 5.0, 0.4, 0.3)
        val painted = Painter(DepthOrder.of(scene)).paint(inside, width, height, Look(emptyList(), Rgb(0, 0, 0), 1.0))
        assertTrue(painted.faces.isNotEmpty(), "the walls around the eye are painted")
        assertTrue(painted.positions.all { it.isFinite() }, "nothing behind the eye is projected")
        assertEquals(painted.positions.size, painted.colors.size * 2)
        assertEquals(painted.colors.size, painted.faces.size * 3)
    }

    @Test
    fun theEdgesArePaintedOverTheFacesTheyBound() {
        val scene = scene("block" to block)
        val camera = Camera.framing(block.bounds)
        val painted = Painter(DepthOrder.of(scene)).paint(camera, width, height, Look(emptyList(), Rgb(0, 0, 0), 1.0))
        val strokes = painted.faces.count { it == 0 }
        // Three faces of a box are seen, bounded by nine visible edges; each edge is at least one stroke.
        assertTrue(strokes >= 9 * 4, "edges painted: ${strokes / 4} strokes")
        val lastFace = painted.faces.indexOfLast { it != 0 }
        val firstStroke = painted.faces.indexOfFirst { it == 0 }
        assertTrue(firstStroke in 0..lastFace, "strokes are painted among the faces, each over the faces behind it")
    }

    /**
     * The opacity each pixel ends with when [painted]'s triangles are filled over a clear image, each corner's opacity
     * blended across its triangle as the GPU does, strokes included, so a stroke or a fade anywhere shows.
     */
    private fun paintAlphas(painted: Painted): DoubleArray {
        val alphas = DoubleArray(width * height)
        painted.faces.indices.forEach { t ->
            val xs = DoubleArray(3) { painted.positions[(t * 3 + it) * 2].toDouble() }
            val ys = DoubleArray(3) { painted.positions[(t * 3 + it) * 2 + 1].toDouble() }
            val corner = DoubleArray(3) { (painted.colors[t * 3 + it] ushr 24) / 255.0 }
            val area = (xs[1] - xs[0]) * (ys[2] - ys[0]) - (ys[1] - ys[0]) * (xs[2] - xs[0])
            if (area == 0.0) return@forEach
            val rows = max(0, ys.min().toInt())..min(height - 1, ys.max().toInt() + 1)
            val columns = max(0, xs.min().toInt())..min(width - 1, xs.max().toInt() + 1)
            rows.flatMap { y -> columns.map { x -> x to y } }.forEach { (x, y) ->
                val w = DoubleArray(3) { k ->
                    val (a, b) = (k + 1) % 3 to (k + 2) % 3
                    ((xs[b] - xs[a]) * (y + 0.5 - ys[a]) - (ys[b] - ys[a]) * (x + 0.5 - xs[a])) / area
                }
                // The sheet's two sides, each painted whole, count once.
                if (w.none { it < 0.0 }) alphas[y * width + x] = maxOf(alphas[y * width + x], w.indices.sumOf { w[it] * corner[it] })
            }
        }
        return alphas
    }

    /** Fills each face triangle of [painted] in order, with no depth test, as the GPU paints it. */
    private fun paintIds(painted: Painted): IntArray {
        val ids = IntArray(width * height)
        painted.faces.forEachIndexed { t, face ->
            val xs = DoubleArray(3) { painted.positions[(t * 3 + it) * 2].toDouble() }
            val ys = DoubleArray(3) { painted.positions[(t * 3 + it) * 2 + 1].toDouble() }
            if (face != 0) fill(ids, xs, ys, face)
        }
        return ids
    }

    private fun fill(ids: IntArray, xs: DoubleArray, ys: DoubleArray, face: Int) {
        val area = (xs[1] - xs[0]) * (ys[2] - ys[0]) - (ys[1] - ys[0]) * (xs[2] - xs[0])
        if (area == 0.0) return
        val columns = max(0, xs.min().toInt())..min(width - 1, xs.max().toInt() + 1)
        val rows = max(0, ys.min().toInt())..min(height - 1, ys.max().toInt() + 1)
        rows.forEach { y -> columns.filter { x -> inside(xs, ys, area, x + 0.5, y + 0.5) }.forEach { x -> ids[y * width + x] = face } }
    }

    private fun inside(xs: DoubleArray, ys: DoubleArray, area: Double, px: Double, py: Double): Boolean = (0 until 3).all { k ->
        val next = (k + 1) % 3
        ((xs[next] - xs[k]) * (py - ys[k]) - (ys[next] - ys[k]) * (px - xs[k])) * area >= 0.0
    }
}
