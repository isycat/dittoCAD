package dittocad.render

import de.fabmax.kool.pipeline.MipMapping
import de.fabmax.kool.pipeline.SamplerSettings
import de.fabmax.kool.pipeline.TexFormat
import de.fabmax.kool.pipeline.Texture2d
import de.fabmax.kool.util.Uint8Buffer
import dittocad.viewport.Finish
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.MarkLayer
import dittocad.viewport.MarkRuns
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.math.roundToInt

private const val RGBA = 4

/** Where a texel's alpha lies among its four bytes. */
private const val ALPHA = 3
private const val LEVELS = 255

/** Where a face's glow and its roughness lie among its texels, after its own colour and its mark. */
private const val GLOW = 2
private const val ROUGH = 3
private const val FACES_PER_ROW = STATE_ROW / TEXELS_PER_FACE

/**
 * Every face's state on the GPU, by face id: its own colour and opacity, its mark's colour and weight, and its finish:
 * the colour it glows in, how metallic and how rough; and, in a texture of a byte a face of its own ([layers]), whether it
 * is in the faded layer. Hovering, selecting, fading or refinishing a face changes these textures, never a mesh.
 */
internal class FaceStates {
    var texture: Texture2d = textureOf(1)
        private set
    private var buffer: Uint8Buffer = Uint8Buffer(STATE_ROW * RGBA)
    private var rows = 1

    /** Each face's layer by id ([FACE_LAYERS]): [IN_FADED] where it is in the faded layer, else 0. */
    var layers: Texture2d = layersOf(1)
        private set
    private var layerBuffer: Uint8Buffer = Uint8Buffer(STATE_ROW)
    private var layerRows = 1
    private var layersChanged = true

    // The faces in the faded layer, by id.
    private val fadedFaces = HashSet<Int>()

    /** Whether any face of the scene shown is in the faded layer: where none is, the layer is not drawn at all. */
    val fading: Boolean get() = fadedFaces.isNotEmpty()
    private var shown: Pair<Scene, Look>? = null

    /** Whether a texel written since the last upload differs from what the GPU holds. */
    private var changed = true

    /** How many times the states have been given to the GPU since this was made. */
    var uploads = 0
        private set

    /**
     * The scene's own bodies whose faces the states hold and the id of each one's first face; then those drawn after
     * them, theirs, and the scene that drew them; and the marks they were written with, and how many faces they have.
     */
    private var ownBodies: List<SceneBody> = emptyList()
    private var ownFirsts = IntArray(0)
    private var afterBodies: List<SceneBody> = emptyList()
    private var afterFirsts = IntArray(0)
    private var afterOf: Scene? = null
    private var marks: List<Mark?> = emptyList()
    private var faces = 0

    // The faces that glow, by id.
    private val glowingFaces = HashSet<Int>()

    /** Whether any face of the scene shown glows: where none does, bloom draws nothing. */
    val glowing: Boolean get() = glowingFaces.isNotEmpty()

    /** How many faces' states have been written since this was made: those of faces whose colour or mark changed. */
    var faceWrites = 0
        private set

    /**
     * How many faces' marks have been asked since this was made: those of the bodies whose marks may be others, never a
     * face of a body marked as it was ([MarkRuns]). Work, counted and never timed.
     */
    var facesAsked = 0L
        private set

    /**
     * Writes [scene]'s faces with [look]'s marks, where either changed, and gives them to the GPU where a face's
     * colour, opacity or mark is another: a scene whose bodies only moved gives it nothing. Only what changed is
     * written: a body that is the one held before, at the same first id, keeps its colours, and a face whose mark is the
     * one it had keeps its mark, so a hover writes the faces it lights and unlights, and an edit the body it changes.
     * True where [texture] is a new one to bind.
     */
    fun show(scene: Scene, look: Look): Boolean {
        if (shown?.let { it.first === scene && it.second === look } == true) return false
        shown = scene to look
        val grown = grownTo((scene.faceCount + 1 + FACES_PER_ROW - 1) / FACES_PER_ROW) or
            layersGrownTo((scene.faceCount + 1 + STATE_ROW - 1) / STATE_ROW)
        write(0, 0, 0, 0, LEVELS)
        writeMark(0, 0, 0, 0, 0)
        writeFinish(0, Finish.PLAIN, 0, 1.0)
        val ownFaces = scene.found.faceCount
        val marks = look.marks
        ownFirsts = section(scene.own, 1, if (grown) emptyList() else ownBodies, ownFirsts, marks)
        ownBodies = scene.own
        // The bodies after the scene's own, as they were at the same ids and marked as they were, are passed by whole:
        // each step of one part's edit asked every other part's every face its mark (the RC buggy's chamfer, 2026-11-27).
        val held = afterOf
        val same = !grown && held != null && held.after === scene.after && held.aside == scene.aside &&
            held.found.faceCount == ownFaces
        if (!same || !alike(marks, ownFaces + 1, scene.faceCount)) {
            afterFirsts = section(scene.afterDrawn, ownFaces + 1, if (grown) emptyList() else afterBodies, afterFirsts, marks)
            afterBodies = scene.afterDrawn
        }
        afterOf = scene
        // Faces past the scene's last are no longer shown.
        if (scene.faceCount < faces) {
            glowingFaces.removeAll { it > scene.faceCount }
            fadedFaces.removeAll { it > scene.faceCount }
        }
        faces = scene.faceCount
        this.marks = marks
        upload()
        return grown
    }

    /**
     * Writes [bodies]' faces, the first of id [from], with [marks], where they changed since [held] were written at
     * [heldFirsts], none held in a texture made anew: a body that is the one held before at the same first id keeps its colours, and its faces are asked
     * their marks only where [marks] may mark them otherwise. The id of each body's first face.
     */
    private fun section(bodies: List<SceneBody>, from: Int, held: List<SceneBody>, heldFirsts: IntArray, marks: List<Mark?>): IntArray {
        val firsts = IntArray(bodies.size)
        var id = from
        bodies.forEachIndexed { index, body ->
            firsts[index] = id
            val count = body.mesh.faces.size
            // The same body at the same ids: its colours are what they were.
            val kept = index < held.size && heldFirsts[index] == id && held[index] === body
            if (!kept || !alike(marks, id, id + count - 1)) write(body, id, kept, marks)
            id += count
        }
        return firsts
    }

    // Writes [body]'s faces, the first of id [first], where [kept] says not, or a face's mark is another.
    private fun write(body: SceneBody, first: Int, kept: Boolean, marks: List<Mark?>) {
        body.mesh.faces.forEachIndexed { place, face ->
            val id = first + place
            val mark = marks.getOrNull(id)
            facesAsked++
            if (!kept || mark !== this.marks.getOrNull(id)) {
                writeFace(id, body.colorOf(face.face), body.finishOf(face.face), mark, body.shownAt(place))
            }
        }
    }

    // Whether [marks] mark faces [first] to [last] as those held were, known without a face asked.
    private fun alike(marks: List<Mark?>, first: Int, last: Int): Boolean =
        last < first || marks === this.marks || (marks as? MarkRuns)?.markedAs(this.marks, first, last) == true

    /**
     * Writes face [id]'s state: its [colour] and [finish], and its [mark]; it hides what its finish, its mark and how much
     * of it is [faded] in, as a volume without end fading out, let it. Its edges show as much as it is faded in.
     */
    private fun writeFace(id: Int, colour: Rgb, finish: Finish, mark: Mark?, faded: Double) {
        faceWrites++
        val shown = finish.opacity.coerceIn(0.0, 1.0) * (mark?.opacity?.takeIf { it < 1.0 }?.coerceAtLeast(0.0) ?: 1.0) *
            faded.coerceIn(0.0, 1.0)
        write(id, colour.red, colour.green, colour.blue, if (shown < 1.0) (shown * LEVELS).toInt() else LEVELS)
        writeMark(
            id,
            mark?.color?.red ?: 0,
            mark?.color?.green ?: 0,
            mark?.color?.blue ?: 0,
            mark?.let { (it.weight.coerceIn(0.0, 1.0) * LEVELS).roundToInt() } ?: 0,
        )
        writeFinish(id, finish, mark?.let { (it.edgeWeight.coerceIn(0.0, 1.0) * LEVELS).roundToInt() } ?: 0, faded)
        writeLayer(id, mark?.layer ?: MarkLayer.MODEL)
    }

    /** Writes which layer face [id] is drawn in. */
    private fun writeLayer(id: Int, layer: MarkLayer) {
        val byte = (if (layer == MarkLayer.FADED) IN_FADED else 0).toUByte()
        if (layer == MarkLayer.FADED) fadedFaces.add(id) else fadedFaces.remove(id)
        layersChanged = layersChanged || layerBuffer[id] != byte
        layerBuffer[id] = byte
    }

    /**
     * Writes face [id]'s [finish]: its glow and how metallic, then how rough, in steps that put the plain finish exactly,
     * beside how much its mark tints its edges ([edgeWeight], 0 to [LEVELS]), and how much its lines show, [faded].
     */
    private fun writeFinish(id: Int, finish: Finish, edgeWeight: Int, faded: Double) {
        val glow = finish.emissive
        if (finish.glowIntensity > 0.0 && glow != Finish.NO_GLOW) glowingFaces.add(id) else glowingFaces.remove(id)
        put(id * TEXELS_PER_FACE + GLOW, glow.red, glow.green, glow.blue, (finish.metallic.coerceIn(0.0, 1.0) * LEVELS).roundToInt())
        val strength = (finish.glowIntensity.coerceIn(0.0, Finish.MOST_GLOW) * GLOW_STEPS).roundToInt().coerceAtMost(LEVELS)
        put(
            id * TEXELS_PER_FACE + ROUGH,
            (finish.roughness.coerceIn(0.0, 1.0) * ROUGH_LEVELS).roundToInt(),
            edgeWeight,
            strength,
            (faded.coerceIn(0.0, 1.0) * LEVELS).roundToInt(),
        )
    }

    /** Makes room for [needed] rows of faces; true where that took a new, larger texture. */
    private fun grownTo(needed: Int): Boolean {
        if (needed <= rows) return false
        rows = needed
        buffer = Uint8Buffer(STATE_ROW * rows * RGBA)
        texture.release()
        texture = textureOf(rows)
        changed = true
        return true
    }

    /** Makes room for [needed] rows of the faces' layers; true where that took a new, larger texture. */
    private fun layersGrownTo(needed: Int): Boolean {
        if (needed <= layerRows) return false
        layerRows = needed
        layerBuffer = Uint8Buffer(STATE_ROW * layerRows)
        layers.release()
        layers = layersOf(layerRows)
        layersChanged = true
        return true
    }

    /** Gives the states to the GPU, where a texel differs from what it holds. */
    private fun upload() {
        if (!changed && !layersChanged) return
        uploads++
        if (layersChanged) layers.uploadLazy(imageOf(layerBuffer, STATE_ROW, layerRows, TexFormat.R))
        if (changed) texture.uploadLazy(imageOf(buffer, STATE_ROW, rows, TexFormat.RGBA))
        changed = false
        layersChanged = false
    }

    private fun write(id: Int, red: Int, green: Int, blue: Int, alpha: Int) = put(id * TEXELS_PER_FACE, red, green, blue, alpha)

    private fun writeMark(id: Int, red: Int, green: Int, blue: Int, weight: Int) = put(id * TEXELS_PER_FACE + 1, red, green, blue, weight)

    private fun put(texel: Int, red: Int, green: Int, blue: Int, alpha: Int) {
        val at = texel * RGBA
        changed = changed || buffer[at] != red.toUByte() || buffer[at + 1] != green.toUByte() ||
            buffer[at + 2] != blue.toUByte() || buffer[at + ALPHA] != alpha.toUByte()
        buffer[at] = red.toUByte()
        buffer[at + 1] = green.toUByte()
        buffer[at + 2] = blue.toUByte()
        buffer[at + ALPHA] = alpha.toUByte()
    }

    fun release() {
        texture.release()
        layers.release()
    }

    private companion object {
        fun layersOf(rows: Int) = Texture2d(TexFormat.R, MipMapping.Off, SamplerSettings().nearest(), "face layers $rows")
            .apply { uploadLazy(imageOf(Uint8Buffer(STATE_ROW * rows), STATE_ROW, rows, TexFormat.R)) }

        fun textureOf(rows: Int) = Texture2d(
            TexFormat.RGBA,
            MipMapping.Off,
            SamplerSettings().nearest(),
            "face states $rows",
        ).apply { uploadLazy(imageOf(Uint8Buffer(STATE_ROW * rows * RGBA), STATE_ROW, rows, TexFormat.RGBA)) }
    }
}
