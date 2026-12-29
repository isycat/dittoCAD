package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.viewport.BLACK_LEVEL
import dittocad.viewport.BLACK_LEVEL_MOST
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Finish
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rasterizer
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A face's finish as the GPU draws it: a glow shows whatever the light, a metal mirrors in its own colour, a smoother
 * surface draws its highlight in, and one less than opaque shows what is behind it (owner, 2026-11-16).
 */
class FinishPictureTest {
    private val wide = 320
    private val high = 240
    private val room = Solids.box(Vec3(40.0, 40.0, 40.0), "room", Frame(Vec3(-20.0, -20.0, -20.0), Vec3.X, Vec3.Y)).orThrow()
    private val camera = Camera.framing(room.bounds)

    // The way a face is turned to throw the key light's highlight at the eye, as the view lights it (ModelView's key).
    private val key = (camera.up * KEY_UP - camera.right * KEY_LEFT + camera.facing * KEY_TOWARDS).normalized()
    private val halfway = (key + camera.facing).normalized()

    /** A slab whose large face is turned [towards], so all of that face shines alike. */
    private fun slab(towards: Vec3): Body {
        val x = (camera.up cross towards).normalized()
        val y = towards cross x
        return Solids.box(Vec3(24.0, 24.0, 6.0), "slab", Frame(x * -12.0 + y * -12.0 + towards * -3.0, x, y)).orThrow()
    }

    private val shining = slab(halfway)
    private val mesh = Tessellator(0.02).mesh(shining).orThrow()

    private fun frameOf(vararg bodies: SceneBody, bloom: Boolean = false, blackLevel: Float = BLACK_LEVEL) =
        Scene(bodies.toList()).let { scene ->
            ModelFrame(
                scene,
                emptyList(),
                Look(List(scene.faceCount + 1) { null }, Rgb(14, 15, 18), 1.5, blackLevel = blackLevel),
                Framing(camera, wide, high),
                Backdrop(BACKGROUND, null),
                emptyList(),
                bloom = bloom,
            )
        }

    private fun drawn(name: String, vararg bodies: SceneBody): Pixels =
        ReadbackImage().pictureOf(frameOf(*bodies)).pixels().also { writeImage("finish-$name", it) }

    private fun body(colour: Rgb, finish: Finish = Finish.PLAIN) = SceneBody("slab", shining, mesh, colour, finish = finish)

    /** The pixels well inside the slab's face turned to the eye: the face seen most. */
    private val face: List<Pair<Int, Int>> = run {
        val reference = Rasterizer().render(Scene(listOf(body(GREY))), camera, wide, high)
        val around = (-INSET..INSET).flatMap { dy -> (-INSET..INSET).map { dx -> dx to dy } }
        fun inside(x: Int, y: Int) = around.all { (dx, dy) -> reference.idAt(x + dx, y + dy) == reference.idAt(x, y) }
        (INSET until high - INSET).flatMap { y -> (INSET until wide - INSET).map { x -> x to y } }
            .filter { (x, y) -> reference.idAt(x, y) != 0 && inside(x, y) }
            .groupBy { (x, y) -> reference.idAt(x, y) }.values.maxBy { it.size }
    }

    private fun Pixels.channels(at: Pair<Int, Int>): List<Int> {
        val argb = this[at.first, at.second]
        return listOf(argb shr 16 and 0xff, argb shr 8 and 0xff, argb and 0xff)
    }

    private fun Pixels.brightness() = face.sumOf { channels(it).sum() } / (face.size * 3)

    @Test
    fun aPlainFinishIsDrawnAsAColourAloneIs() {
        assertTrue(face.size > 2000, "the face covers ${face.size} pixels")
        val alone = ReadbackImage().pictureOf(frameOf(SceneBody("slab", shining, mesh, GREY))).pixels()
        val plain = drawn("plain", body(GREY, Finish(metallic = 0.0, roughness = 0.5)))
        assertEquals(0, face.count { alone[it.first, it.second] != plain[it.first, it.second] })
        // The painter's highlight, a tenth of white, on a face turned to throw it at the eye.
        val shine = plain.brightness() - drawn("matt", body(GREY, Finish(roughness = 1.0))).brightness()
        assertTrue(shine in 20..30, "the plain highlight adds $shine levels")
    }

    @Test
    fun aBlackFaceIsLitAsTheGreyItsBlackLevelSays() {
        val matt = Finish(roughness = 1.0)
        fun at(level: Float) = ReadbackImage().pictureOf(frameOf(body(BLACK, matt), blackLevel = level)).pixels().brightness()
        val (none, standard, most) = listOf(0f, BLACK_LEVEL, BLACK_LEVEL_MOST).map(::at)
        assertTrue(none < standard && standard < most, "brighter as the level rises: $none, $standard, $most")
        assertTrue(none <= NO_LIFT, "with none, black stays black but for its gloss: $none")
    }

    @Test
    fun aGlowShowsWhateverTheLightAndIsAddedToWhatTheLightShows() {
        val dark = drawn("dark", body(BLACK))
        val lamp = drawn("glow", body(BLACK, Finish(emissive = Rgb(0, 200, 255), roughness = 1.0)))
        // A black face is lit as a dark grey, so its form shows, and no more (f407ce4f).
        assertTrue(dark.brightness() in 10..90, "a black face shows as a dark grey: ${dark.brightness()}")
        // The same black, as rough, without its glow: the glow is added to it.
        val matt = drawn("dark-matt", body(BLACK, Finish(roughness = 1.0)))
        face.forEach { at ->
            val (red, green, blue) = lamp.channels(at)
            val (mattRed, mattGreen) = matt.channels(at)
            assertTrue(
                red <= mattRed + 2 && green >= minOf(255, mattGreen + 197) && blue == 255,
                "a glowing black face is its glow over its dark grey: $red $green $blue over $mattRed $mattGreen",
            )
        }
        val lit = drawn("glow-lit", body(GREY, Finish(emissive = Rgb(60, 0, 0), roughness = 1.0)))
        val unlit = drawn("matt", body(GREY, Finish(roughness = 1.0)))
        face.forEach { at ->
            assertEquals(unlit.channels(at)[0] + 60, lit.channels(at)[0], "the glow is added to the lit colour")
            assertEquals(unlit.channels(at)[1], lit.channels(at)[1], "and only where it glows")
        }
    }

    /**
     * Bloom spreads a glow's light round it, over what is beside it, and costs nothing where it is off or nothing glows:
     * none of its passes runs (counted, never timed).
     */
    @Test
    fun bloomSpreadsAGlowRoundItAndRunsNoPassWhereOffOrNothingGlows() {
        val lamp = body(BLACK, Finish(emissive = Rgb(0, 200, 255), roughness = 1.0, glowIntensity = 3.0))
        val image = ReadbackImage()
        val off = image.imageOf(frameOf(lamp)).pixels()
        assertEquals(0, image.bloomPasses, "off, no pass runs")
        val on = image.imageOf(frameOf(lamp, bloom = true)).pixels().also { writeImage("finish-bloom", it) }
        assertEquals(3, image.bloomPasses, "on, with a face glowing: the glow and its blur across and down")
        // Just outside the slab, where only the background is drawn: brighter with bloom than without.
        val reference = Rasterizer().render(Scene(listOf(body(GREY))), camera, wide, high)
        val beside = (0 until high).flatMap { y -> (0 until wide).map { x -> x to y } }.filter { (x, y) ->
            reference.idAt(x, y) == 0 && listOf(-3 to 0, 3 to 0, 0 to -3, 0 to 3).any { (dx, dy) ->
                x + dx in 0 until wide && y + dy in 0 until high && reference.idAt(x + dx, y + dy) != 0
            }
        }
        fun blue(pixels: Pixels, at: Pair<Int, Int>) = pixels[at.first, at.second] and 0xff
        val brighter = beside.count { blue(on, it) > blue(off, it) + 4 }
        assertTrue(brighter > beside.size / 2, "the glow spreads beside the slab: $brighter of ${beside.size} pixels")
        image.imageOf(frameOf(body(GREY), bloom = true))
        assertEquals(0, image.bloomPasses, "on, with nothing glowing, no pass runs")
    }

    @Test
    fun aGlowsIntensityMultipliesItsColour() {
        val unlit = drawn("matt", body(GREY, Finish(roughness = 1.0)))
        val strong = drawn("glow-strong", body(GREY, Finish(emissive = Rgb(30, 0, 0), roughness = 1.0, glowIntensity = 3.0)))
        face.forEach { at -> assertEquals(unlit.channels(at)[0] + 90, strong.channels(at)[0], "three times the glow's colour is added") }
        val off = drawn("glow-off", body(GREY, Finish(emissive = Rgb(30, 0, 0), roughness = 1.0, glowIntensity = 0.0)))
        face.forEach { at -> assertEquals(unlit.channels(at)[0], off.channels(at)[0], "none at all, nothing") }
    }

    @Test
    fun aMetalMirrorsInItsOwnColourAndAPlainFaceHighlightsInWhite() {
        val plain = drawn("green", body(GREEN))
        val metal = drawn("green-metal", body(GREEN, Finish(metallic = 1.0, roughness = 0.3)))
        assertTrue(face.all { plain.channels(it)[0] > 0 }, "a plain face's highlight is white: it adds red to green")
        assertTrue(face.all { metal.channels(it)[0] == 0 && metal.channels(it)[2] == 0 }, "a metal shows nothing but its own colour")
        assertTrue(face.all { metal.channels(it)[1] > 0 }, "and shows it")
        // Turned up to the studio's light it is light, turned down to its floor it is dark.
        fun turned(towards: Vec3, name: String): Int {
            val slab = slab(towards.normalized())
            val finish = Finish(metallic = 1.0, roughness = 0.3)
            val seen = drawn(name, SceneBody("slab", slab, Tessellator(0.02).mesh(slab).orThrow(), GREEN, finish = finish))
            // The slab stands where the view looks: its large face is at the picture's middle.
            return seen[wide / 2, high / 2] shr 8 and 0xff
        }
        val up = turned(camera.facing + camera.up * 0.5, "metal-up")
        val down = turned(camera.facing - camera.up * 0.5, "metal-down")
        assertTrue(up > down + 60, "a metal turned up shows $up of its green, turned down $down")
    }

    @Test
    fun aSmootherSurfaceDrawsItsHighlightInBrighterAndAMattOneSpreadsItThin() {
        val polished = drawn("polished", body(DIM, Finish(roughness = 0.2)))
        val plain = drawn("dim", body(DIM))
        val matt = drawn("dim-matt", body(DIM, Finish(roughness = 1.0)))
        assertTrue(face.all { polished.channels(it) == listOf(255, 255, 255) }, "a polished face that throws the light at the eye is white")
        val between = (matt.brightness() + 15)..(polished.brightness() - 100)
        assertTrue(plain.brightness() in between, "matt ${matt.brightness()}, plain ${plain.brightness()}")
        // Turned a little away, the polished face has lost the highlight the plain one still shows some of.
        val away = slab((halfway + camera.right * 0.25).normalized())
        val awayMesh = Tessellator(0.02).mesh(away).orThrow()
        fun brightest(finish: Finish): Int {
            val seen = ReadbackImage().pictureOf(frameOf(SceneBody("slab", away, awayMesh, DIM, finish = finish))).pixels()
            return (0 until high).maxOf { y -> (0 until wide).maxOf { x -> seen[x, y] and 0xff } }
        }
        assertTrue(brightest(Finish(roughness = 0.2)) < brightest(Finish.PLAIN), "a highlight drawn in is gone sooner as a face turns away")
    }

    @Test
    fun aFinishLessThanOpaqueShowsWhatIsBehindIt() {
        val far = Frame(halfway * -14.0 + Vec3(-30.0, -30.0, 0.0), Vec3.X, Vec3.Y)
        val behind = Solids.box(Vec3(60.0, 60.0, 2.0), "wall", far).orThrow()
        val wall = SceneBody("wall", behind, Tessellator(0.02).mesh(behind).orThrow(), Rgb(230, 60, 60))
        val opaque = ReadbackImage().pictureOf(frameOf(wall, body(GREY, Finish(roughness = 1.0)))).pixels()
        val glass = drawn("glass", wall, body(GREY, Finish(roughness = 1.0, opacity = 0.4)))
        val bare = ReadbackImage().pictureOf(frameOf(wall)).pixels()
        val mixed = face.count { at ->
            val (through, front, back) = Triple(glass.channels(at)[0], opaque.channels(at)[0], bare.channels(at)[0])
            through in (minOf(front, back) + 1) until maxOf(front, back)
        }
        // All of it but where the slab's own far edges show through it too, drawn dark.
        assertTrue(mixed * 10 > face.size * 9, "$mixed of ${face.size} pixels of the face lie between its colour and what is behind")
        assertTrue(face.any { glass.channels(it) != opaque.channels(it) } && mixed < face.size, "its far edges show through it")
    }

    /** A finish is the face's state, never its mesh: refinishing a body writes its faces' states and uploads nothing. */
    @Test
    fun refinishingABodyWritesItsFacesStatesAndUploadsNoMesh() {
        val view = ReadbackImage()
        val other = slab(camera.facing).let { SceneBody("other", it, Tessellator(0.02).mesh(it).orThrow(), GREEN) }
        view.imageOf(frameOf(other, body(GREY)))
        val (uploads, writes) = view.uploads to view.faceStateWrites
        view.imageOf(frameOf(other, body(GREY, Finish(metallic = 1.0, roughness = 0.2, emissive = Rgb(9, 0, 0)))))
        assertEquals(uploads, view.uploads, "a body given another finish is the mesh it was: nothing is uploaded")
        assertEquals(mesh.faces.size, view.faceStateWrites - writes, "its faces' states are written, and no other body's")
    }

    private companion object {
        const val INSET = 3

        // The most a black face shows with no black level: only its gloss, a few levels.
        const val NO_LIFT = 12
        const val KEY_UP = 0.6
        const val KEY_LEFT = 0.4
        const val KEY_TOWARDS = 0.7
        val GREY = Rgb(150, 160, 175)
        val BLACK = Rgb(0, 0, 0)
        val GREEN = Rgb(0, 180, 0)
        val DIM = Rgb(60, 60, 60)
    }
}
