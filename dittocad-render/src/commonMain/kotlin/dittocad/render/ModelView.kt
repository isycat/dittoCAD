// It draws meshes, where they are drawn from where they stand.
@file:OptIn(MeshPlacing::class)

package dittocad.render

import de.fabmax.kool.KoolSystem
import de.fabmax.kool.math.Mat4f
import de.fabmax.kool.math.Vec2f
import de.fabmax.kool.math.Vec2i
import de.fabmax.kool.math.Vec3f
import de.fabmax.kool.math.Vec4f
import de.fabmax.kool.math.rad
import de.fabmax.kool.modules.ksl.KslComputeShader
import de.fabmax.kool.modules.ksl.KslShader
import de.fabmax.kool.pipeline.AttachmentConfig
import de.fabmax.kool.pipeline.ClearColorFill
import de.fabmax.kool.pipeline.ComputePass
import de.fabmax.kool.pipeline.DrawPipeline
import de.fabmax.kool.pipeline.FilterMethod
import de.fabmax.kool.pipeline.GpuPass
import de.fabmax.kool.pipeline.ImageData
import de.fabmax.kool.pipeline.MipMapping
import de.fabmax.kool.pipeline.OffscreenPass2d
import de.fabmax.kool.pipeline.SamplerSettings
import de.fabmax.kool.pipeline.TexFormat
import de.fabmax.kool.pipeline.Texture2d
import de.fabmax.kool.scene.MatrixTransformF
import de.fabmax.kool.scene.Mesh
import de.fabmax.kool.scene.MeshInstanceList
import de.fabmax.kool.scene.Node
import de.fabmax.kool.scene.OrthographicCamera
import de.fabmax.kool.scene.PerspectiveCamera
import de.fabmax.kool.scene.geometry.IndexedVertexList
import de.fabmax.kool.scene.geometry.PrimitiveType
import de.fabmax.kool.util.Uint8Buffer
import de.fabmax.kool.util.Viewport
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Framing
import dittocad.viewport.GridLine
import dittocad.viewport.GridLines
import dittocad.viewport.GridShown
import dittocad.viewport.GroundField
import dittocad.viewport.HiddenLayer
import dittocad.viewport.Look
import dittocad.viewport.MeshPlacing
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Sheet
import dittocad.viewport.Smoothing
import dittocad.viewport.drawnBox
import dittocad.viewport.drawnMeshOf
import dittocad.viewport.isAfter
import dittocad.viewport.seenAfter
import kotlinx.coroutines.CompletableDeferred
import de.fabmax.kool.scene.Scene as KoolScene

/** The painter's near plane, as a share of the camera's distance to its target (View.NEAR). */
private const val NEAR = 0.01

/** How far past the scene's bounds a parallel view's depth range reaches, as a share of their size, so nothing is cut. */
private const val DEPTH_MARGIN = 0.5

/**
 * Draw groups: opaque faces first, then the edges over them, then the grid where the model does not hide it, then what
 * is seen through, farthest first; then the faded layer over all of it: its depth, its faces where that depth is, and
 * its edges. A group of what is seen through each, however many, comes before the faded layer's.
 */
private const val OPAQUE_FACES = 1
private const val OPAQUE_EDGES = 2
private const val GRID = 3
private const val SEEN_THROUGH = 4
private const val FADED_DEPTH = Int.MAX_VALUE / 2
private const val FADED_FACES = FADED_DEPTH + 1
private const val FADED_EDGES = FADED_DEPTH + 2
private const val OVER_FADED = FADED_DEPTH + 3

/** How much of the light bloom spreads round what glows is added to the picture, and how much smaller it is drawn. */
private const val BLOOM_AMOUNT = 1f
private const val BLOOM_SHRINK = 4

/** Drawn after everything: the pass that makes the frame opaque. */
private const val LAST = Int.MAX_VALUE

/** The hidden layers, after the model and before the frame is made opaque, in the order given. */
private const val HIDDEN = LAST - 1

/** The corners of the square covering the whole image, in clip space, in order round it. */
internal val WHOLE_IMAGE = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)

/** The middle of two places, as a share of their sum. */
private const val HALF = 0.5

/** Where in its picture each corner of a rectangle showing one is, in turn from the bottom left. */
private val IMAGE_CORNERS = listOf(Vec2f(0f, 1f), Vec2f(1f, 1f), Vec2f(1f, 0f), Vec2f(0f, 0f))

private const val CHANNEL = 255f
private const val ALPHA_SHIFT = 24
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val BYTE = 0xff

/**
 * The model on the GPU, drawn as the painter draws it: faces lit and marked, edges and outlines, sheets and see-through
 * bodies blended over what is behind, the grid over what lies behind the ground, on the background. Each body's meshes are uploaded once, when it first shows,
 * and kept for as long as each frame shows the same body mesh; hovering or selecting changes only the face states.
 * Opaque bodies are drawn in batches ([Batches]), two draws a batch however many bodies it holds; a body seen through is
 * drawn alone, in its place in the order of what is seen through.
 */
class ModelView(cullLines: Boolean = true, private val packs: BodyPacks = PacksMadeHere()) {
    /** What a context draws: the model's picture, shown on the surface. */
    val kool: KoolScene = KoolScene("model view")

    /** Everything of the model: drawn into its picture, never straight onto the surface. */
    private val model = Node("model")

    /** The nodes the view draws from: its scene and the model its passes draw, for what they hold to be counted. */
    internal val roots: List<Node> get() = listOf(kool, model)
    private val plain = pictureShader(fast = false)
    private val fast by lazy { pictureShader(fast = true) }
    private val shown = Mesh(ScreenCorner, name = "picture").also { quad ->
        WHOLE_IMAGE.forEach { (x, y) -> quad.geometry.addVertex { set(ScreenCorner.position, Vec2f(x, y)) } }
        for (corner in 1 until WHOLE_IMAGE.size - 1) quad.geometry.addIndices(0, corner, corner + 1)
        quad.isFrustumChecked = false
        quad.shader = plain
        kool.addNode(quad)
    }
    private val perspective = PerspectiveCamera()
    private val parallel = OrthographicCamera().apply { isKeepAspectRatio = true }
    private var eyes: de.fabmax.kool.scene.Camera = perspective
    private val states = FaceStates()
    private val shaders = BodyShaders(states)
    private val slots = Slots()

    /** Where lines are culled on the GPU each frame before they are drawn: with [cullLines], else every line is drawn. */
    private val culling = if (cullLines) LineCulling(ComputePass("line culling").also(kool::addComputePass)) else null

    /** Where batches are made of others on the GPU, before their lines are culled or anything draws them. */
    private val joins = culling?.let { lines ->
        BatchJoins(ComputePass("batch joins").also { pass -> kool.addComputePass(pass) }).also { lines.pass.dependsOn(it.pass) }
    }

    /** Has [pass], which draws the batches, drawn after the batches made of others are copied. */
    private fun <P : GpuPass> afterJoins(pass: P): P = pass.also { joins?.let { j -> it.dependsOn(j.pass) } }

    /**
     * The meshes showing [scene] would join into batches on the calling thread, the frames': none where it is the scene
     * shown last, else those no batch holds, or all where the batches would be made again, less those joined ahead.
     */
    fun toJoin(scene: Scene): List<BodyMesh> =
        if (synced?.first === scene) emptyList() else packs.outsideRuns(batches.toJoin(scene.bodies.map { it.placed().handed }))

    private val batches = Batches(model, packs, culling, joins) { batch ->
        batch.shade(shaders.batchFor(batch.reflects))
        batch.faces.drawGroupId = OPAQUE_FACES
        batch.edges.forEach { it.drawGroupId = OPAQUE_EDGES }
        batch.fadedDepth.drawGroupId = FADED_DEPTH
        batch.fadedFaces.drawGroupId = FADED_FACES
        batch.fadedEdges.forEach { it.drawGroupId = FADED_EDGES }
        batch.fading = states.fading
        batch.marks.forEach { it.bindTexture2d(SLOTS).set(slots.texture) }
        shaders.bindSlots(slots.texture)
    }

    /** The bodies drawn alone, as they are seen through, by mesh and whether they are drawn under a placement that reflects. */
    private var alone: Map<Pair<BodyMesh, Boolean>, List<BodyNode>> = emptyMap()

    /** The bodies drawn alone for the last scene and look, by their index in the scene. */
    private var aloneFor: Triple<Scene, BooleanArray, List<Pair<Int, BodyNode>>>? = null
    private var aloneUploads = 0
    private val rasters = RasterTextures()

    /** How many pictures were taken to the GPU: once each while shown, however their sheets move. */
    val rastersTaken: Int get() = rasters.taken
    private var sheets: Pair<List<Sheet>, List<SheetNode>> = emptyList<Sheet>() to emptyList()
    private val grid = GridNode().also {
        it.drawGroupId = GRID
        model.addNode(it, 0)
    }

    // The move handle, drawn in a picture of its own and laid over the model's as it is shown.
    private val gizmo = GizmoNode()
    private val gizmoPass = GizmoPass(gizmo).also {
        it.isEnabled = false
        kool.addOffscreenPass(it)
    }
    private val noGizmo = de.fabmax.kool.pipeline.SingleColorTexture(de.fabmax.kool.util.Color(0f, 0f, 0f, 0f))

    /** How many times the move handle's mesh has been made: once for each change of its parts. */
    val gizmoBuilds: Int get() = gizmo.builds
    private var hidden: List<HiddenNode> = emptyList()

    // Each opaque face's glow alone, at half the picture's size, and the light bloom spreads round it: drawn only
    // where the frame asks for bloom and a face glows, else neither is drawn at all.
    private val glow = SeenFaces(
        model,
        { mesh -> batches.reflects(mesh)?.let(shaders::glowFor) },
        AttachmentConfig {
            addColor(TexFormat.RGBA_F16, filterMethod = FilterMethod.LINEAR)
            defaultDepth()
        },
        "glow",
    ).also {
        it.isEnabled = false
        kool.addOffscreenPass(afterJoins(it))
    }
    private val bloom = BloomBlur(kool::addOffscreenPass).also { it.isEnabled = false }
    private val noBloom = de.fabmax.kool.pipeline.SingleColorTexture(de.fabmax.kool.util.Color.BLACK)

    /** How many of the passes that make bloom a frame runs: none where it is off or nothing glows. */
    val bloomPasses: Int get() = (if (glow.isEnabled) 1 else 0) + bloom.passes

    private val seen = SeenFaces(model, { mesh -> batches.reflects(mesh)?.let(shaders::seenFor) }).also {
        it.isEnabled = false
        kool.addOffscreenPass(afterJoins(it))
    }

    // After the pass of the faces seen, which the picture's hidden layers read: passes are drawn in the order added.
    private var picture = PicturePass(model, Smoothing.OFF).also(::addPicture)

    /** Adds [pass] to what is drawn each frame, after the lines it draws are culled. */
    private fun addPicture(pass: PicturePass) {
        culling?.let { pass.dependsOn(it.pass) }
        afterJoins(pass)
        kool.addOffscreenPass(pass)
    }

    init {
        model.addNode(
            Mesh(ScreenCorner, name = "opaque").apply {
                WHOLE_IMAGE.forEach { (x, y) -> geometry.addVertex { set(ScreenCorner.position, Vec2f(x, y)) } }
                for (corner in 1 until WHOLE_IMAGE.size - 1) geometry.addIndices(0, corner, corner + 1)
                shader = opaqueShader()
                drawGroupId = LAST
            },
        )
    }

    /** How many times the faces' states have been given to the GPU: once for each change of a colour or a mark. */
    val stateUploads: Int get() = states.uploads

    /** How many faces' states have been written: only those of faces whose colour or mark changed. */
    val faceStateWrites: Int get() = states.faceWrites

    /** How many faces have been asked their marks: only those of bodies whose marks may have changed. */
    val faceMarksAsked: Long get() = states.facesAsked

    /** How many shaders this view has made for its bodies: the same few however many bodies it draws. */
    val bodyShaders: Int get() = shaders.count

    /** How many body meshes this view has uploaded since it was made: one per body shown, and one per body changed. */
    val uploads: Int get() = batches.uploads + aloneUploads

    /** How many batches the view draws its opaque bodies in. */
    val batchCount: Int get() = batches.each.size

    /** How many bodies have been copied on the GPU into batches made of others, none of them worked out again. */
    val bodiesCopied: Int get() = joins?.bodiesCopied ?: 0

    /** How many lines the batches hold. */
    val linesHeld: Int get() {
        var held = 0
        batches.forEach { held += it.lineCount }
        return held
    }

    /**
     * How many lines the batches drew in the frame drawn last: as the culling pass counted them, read back from the GPU;
     * every line held where lines are not culled.
     */
    suspend fun linesDrawn(): Int {
        var drawn = 0
        // As they stand: a scene shown while they are read changes them.
        for (batch in batches.each.toList()) drawn += batch.linesDrawn()
        return drawn
    }

    /**
     * How many draws the bodies take a frame, besides those seen through: a batch's faces, and each part of its lines;
     * and while a face is in the faded layer, the layer's depth, its faces and each part of its lines again.
     */
    val bodyDraws: Int get() {
        var draws = 0
        batches.forEach { draws += 1 + it.edges.size + if (it.fading) 2 + it.fadedEdges.size else 0 }
        return draws
    }

    /** Whether the GPU times each of the view's passes, for [gpuNanos]. */
    private var profiled = false

    /** Has the GPU time each of the view's passes from now on: a few timestamps a frame. */
    fun profileGpu() {
        profiled = true
        listOf(picture, seen, gizmoPass, kool.mainRenderPass).forEach { it.isProfileGpu = true }
    }

    /** The GPU's time for the view's passes, as last read back (a frame or two late); 0 unless [profileGpu] was asked. */
    val gpuNanos: Long
        get() = picture.tGpu.inWholeNanoseconds + (if (seen.isEnabled) seen.tGpu.inWholeNanoseconds else 0L) +
            (if (gizmoPass.isEnabled) gizmoPass.tGpu.inWholeNanoseconds else 0L) +
            kool.mainRenderPass.tGpu.inWholeNanoseconds

    /** Whether the picture changed size or kind with the frame shown last: such a frame is drawn at the old size. */
    private var unsettled = false

    /**
     * Whether the frame shown last must be drawn once more to show as it should, asked once after each [show]: a picture
     * takes a new size with the frame after the one it is given it in.
     */
    fun takeUnsettled(): Boolean = unsettled.also { unsettled = false }

    /**
     * Where on its surface the view draws: the rectangle [place], in the surface's pixels from its top left, or all of
     * the surface where it is null.
     */
    fun place(place: ModelPlace?) {
        val pass = kool.mainRenderPass
        pass.isFillFrame = place == null
        if (place != null) pass.viewport = Viewport(place.x, place.y, place.width, place.height)
    }

    /**
     * Asks the GPU for the model's picture as it was last drawn, before it is shown: what a bug report's screenshot
     * shows of the model, whatever covers the window or wherever it is. Read back with the next frame, drawn or not: one
     * its surface gives no texture for reads the picture as it stands.
     */
    fun readPicture(): CompletableDeferred<ImageData> = CompletableDeferred<ImageData>().also {
        KoolSystem.requireContext().backend.downloadTextureData(picture.picture, it)
    }

    /** Sets the view up to draw [frame]: what changed since the last frame uploaded, the rest kept. */
    fun show(frame: ModelFrame) {
        batches.settle()
        val nodes = sync(frame.scene)
        val rebind = states.show(frame.scene, frame.look)
        syncSheets(frame.sheets)
        gizmo.show(frame.gizmo)
        grid.show(frame.backdrop.grid, frame.smoothing.scale, pictureSize(frame))
        syncHidden(frame.scene, frame.hidden)
        smooth(frame.smoothing)
        look(frame, nodes, rebind)
        val size = picture.width to picture.height
        picture.drawAt(frame.framing.width, frame.framing.height, eyes, ClearColorFill(frame.backdrop.background.toColor()))
        if (size != picture.width to picture.height) unsettled = true
        val shader = if (frame.smoothing.fast) fast else plain
        shown.shader = shader
        shader.bindTexture2d(PICTURE).set(picture.picture)
        val handle = frame.gizmo != null
        gizmoPass.isEnabled = handle
        if (handle) gizmoPass.drawAt(frame.framing.width, frame.framing.height, eyes)
        shader.bindTexture2d(GIZMO_PICTURE).set(if (handle) gizmoPass.picture else noGizmo)
        val blooming = frame.bloom && states.glowing
        glow.isEnabled = blooming
        bloom.isEnabled = blooming
        if (blooming) {
            val (w, h) = (picture.width / BLOOM_SHRINK).coerceAtLeast(1) to (picture.height / BLOOM_SHRINK).coerceAtLeast(1)
            glow.drawAt(w, h, eyes)
            bloom.blur(checkNotNull(glow.colorTexture), w, h)
        }
        // A blur never drawn is no texture to read: without bloom, black, adding nothing.
        shader.bindTexture2d(BLOOM).set(if (blooming) bloom.output else noBloom)
        shader.bindUniformFloat1(BLOOM_STRENGTH).set(if (blooming) BLOOM_AMOUNT else 0f)
        shader.bindUniformFloat2(TEXEL).set(Vec2f(1f / picture.width, 1f / picture.height))
    }

    /** Has the picture drawn as [smoothing] says: another pass where the samples a pixel differ, which a pass keeps for life. */
    private fun smooth(smoothing: Smoothing) {
        if (smoothing == picture.smoothing) return
        val before = picture
        picture = PicturePass(model, smoothing).also {
            it.isProfileGpu = profiled
            addPicture(it)
        }
        unsettled = true
        kool.removeOffscreenPass(before)
        before.isReleaseDrawNode = false
        before.release()
    }

    /**
     * Each body of [scene] in a slot of a batch, kept from the last frame where it shows the same mesh, or a rigid move
     * of the same mesh, which only sets its slot's placement; built into a new batch where the mesh is new.
     */
    private fun sync(scene: Scene): Placing {
        // The scene of the last frame again, as every frame of a view being turned is: nothing to look over, and nothing made.
        synced?.let { (last, placing) -> if (last === scene) return placing }
        // The bodies after the scene's own drawn where it carries them from where they stand ([Scene.afterSeen]).
        val placed = scene.bodies.mapIndexed { at, body -> body.placed().let { if (scene.isAfter(at)) it.seenBy(scene) else it } }
        val (held, unused) = batches.hold(placed.map { it.handed })
        if (slots.room(batches.slotsUsed)) {
            shaders.bindSlots(slots.texture)
            batches.forEach { batch ->
                batch.marks.forEach { it.bindTexture2d(SLOTS).set(slots.texture) }
            }
        }
        unused.forEach(slots::hide)
        return Placing(held, placed).also { synced = scene to it }
    }

    /** The scene last given its slots, and its bodies' slots and placements. */
    private var synced: Pair<Scene, Placing>? = null

    private fun syncSheets(given: List<Sheet>) {
        if (given == sheets.first) return
        sheets.second.forEach {
            model.removeNode(it)
            it.release()
        }
        rasters.keep(given.mapNotNullTo(HashSet()) { it.raster })
        sheets = given to given.map { sheet -> SheetNode(sheet, sheet.raster?.let(rasters::of)).also(model::addNode) }
    }

    /**
     * One node per hidden layer, kept from frame to frame: a node, its shader and its textures are made only when
     * there are more layers than before, and each writes its faces again only where they are other faces.
     */
    private fun syncHidden(scene: Scene, layers: List<HiddenLayer>) {
        seen.isEnabled = layers.isNotEmpty()
        hidden.drop(layers.size).forEach {
            model.removeNode(it)
            // Forgotten by the passes that drew it, which held its mesh and so the node and the scene it showed last.
            seen.forget(it.drawn)
            glow.forget(it.drawn)
            it.release()
        }
        hidden = layers.mapIndexed { index, layer ->
            val node = hidden.getOrNull(index) ?: HiddenNode(seen.ids).also(model::addNode)
            node.drawGroupId = HIDDEN - layers.size + index
            node.also { it.show(scene, layer) }
        }
    }

    private fun look(frame: ModelFrame, placing: Placing, rebind: Boolean) {
        val camera = frame.framing.camera
        val eye = camera.eye
        val toEye = camera.facing
        val forward = -toEye
        // The painter's lights (View): a key light above and left of the view, and the halfway direction for the highlight.
        val key = (camera.up * KEY_UP - camera.right * KEY_LEFT + toEye * KEY_TOWARDS).normalized()
        eyes = aim(camera, boundsOf(frame), frame.framing, frame.backdrop.grid)
        val edgeRgb = frame.look.edges.let { Vec3f(it.red / CHANNEL, it.green / CHANNEL, it.blue / CHANNEL) }
        val shading = Shading(
            Light(key.toVec3f(), toEye.toVec3f(), (key + toEye).normalized().toVec3f()),
            Sight(eye.toVec3f(), camera.orthographic, camera.up.toVec3f()),
            // As wide as the look says, in the picture's pixels: more of them where it is drawn larger than the view.
            EdgeStyle(edgeRgb, (frame.look.lineWidth * frame.smoothing.scale).toFloat(), pictureSize(frame), frame.look.tangentEdges.shows),
            frame.look.blackLevel,
            frame.look.fadedOpacity.coerceIn(0.0, 1.0).toFloat(),
        )
        if (seen.isEnabled) {
            seen.drawAt(frame.framing.width * frame.smoothing.scale, frame.framing.height * frame.smoothing.scale, eyes)
            // Resizing makes the pass a new texture: each layer reads the one drawn this frame.
            hidden.forEach { it.read(seen.ids) }
        }
        if (rebind) shaders.rebind()
        val seeThrough = mutableListOf<Pair<Double, Node>>()
        val throughs = seenThrough(frame)
        aloneOf(frame.scene, throughs, placing).forEach { (_, node) -> seeThrough += node.distanceFrom(eye, forward) to node }
        slots.upload()
        shaders.shade(shading, seeThrough.isNotEmpty())
        batches.forEach { batch ->
            batch.fading = states.fading
            batch.marks.forEach { it.shadeCulling(shading) }
        }
        sheets.second.forEachIndexed { index, sheet ->
            sheet.colour(frame.look.sheets.getOrElse(index) { 0 })
            seeThrough += sheet.distanceFrom(eye, forward) to sheet
        }
        // Farthest first, so each is blended over what is behind it.
        seeThrough.sortedByDescending { it.first }.forEachIndexed { rank, (_, node) ->
            when (node) {
                is BodyNode -> node.drawn(SEEN_THROUGH + rank)
                is SheetNode if node.overFaded -> node.drawGroupId = OVER_FADED
                else -> node.drawGroupId = SEEN_THROUGH + rank
            }
        }
    }

    /** kool's camera for [framing]; a parallel one reaches past [bounds] and the visible [grid] in depth, so nothing is cut. */
    private fun aim(camera: Camera, bounds: Pair<Vec3, Double>?, framing: Framing, grid: GridLines?): de.fabmax.kool.scene.Camera {
        val (eye, up, target) = Triple(camera.eye.toVec3f(), camera.up.toVec3f(), camera.target.toVec3f())
        return if (camera.orthographic) {
            parallel.apply {
                setupCamera(position = eye, up = up, lookAt = target)
                val forward = -camera.facing
                val depth = bounds?.let { (centre, radius) -> ((centre - camera.eye) dot forward) to radius * (1 + DEPTH_MARGIN) }
                val (middle, reach) = depth ?: (camera.distance to camera.distance)
                val (near, far) = gridDepthRange(camera, framing, grid, middle - reach, middle + reach)
                val height = 2 * camera.distance * kotlin.math.tan(camera.fieldOfView / 2)
                setCentered(height.toFloat(), near.toFloat(), far.toFloat())
            }
        } else {
            perspective.apply {
                setupCamera(position = eye, up = up, lookAt = target)
                fovY = camera.fieldOfView.toFloat().rad
                clipNear = (camera.distance * NEAR).toFloat()
            }
        }
    }

    /** Depth range along a parallel view covering both the model ([modelNear]..[modelFar]) and the ground [grid] across [framing]. */
    private fun gridDepthRange(
        camera: Camera,
        framing: Framing,
        grid: GridLines?,
        modelNear: Double,
        modelFar: Double,
    ): Pair<Double, Double> {
        if (grid == null) return modelNear to modelFar
        val forward = -camera.facing
        val ground = (camera.turn.point(Vec3.Z) - camera.turn.point(Vec3.ZERO)).normalized()
        val tilt = forward dot ground
        if (tilt == 0.0) return modelNear to modelFar
        val mid = (grid.centre - camera.eye) dot forward
        val cap = grid.reach * GridLines.RING
        val w = framing.width.toDouble()
        val h = framing.height.toDouble()
        val hits = listOf(0.0 to 0.0, w to 0.0, 0.0 to h, w to h).map { (x, y) ->
            val origin = camera.ray(x, y, framing.width, framing.height).origin
            (((grid.centre - origin) dot ground) / tilt).coerceIn(mid - cap, mid + cap)
        }
        val near = minOf(modelNear, hits.min())
        val far = maxOf(modelFar, hits.max())
        val pad = (far - near) * NEAR
        return (near - pad) to (far + pad)
    }

    /**
     * Writes each body's slot where the scene or which bodies are seen through changed, and has a node of its own for
     * each body seen through, kept from the last frame where it is of the same mesh: the bodies drawn alone, by index.
     */
    private fun aloneOf(scene: Scene, throughs: BooleanArray, placing: Placing): List<Pair<Int, BodyNode>> {
        aloneFor?.let { (lastScene, lastThroughs, nodes) -> if (lastScene === scene && lastThroughs === throughs) return nodes }
        slotWrites++
        val spare = alone.mapValues { it.value.toMutableList() }
        val nodes = ArrayList<Pair<Int, BodyNode>>()
        var first = 1
        scene.bodies.forEachIndexed { index, body ->
            val through = throughs[index]
            val (source, motion) = placing.placed[index].let { it.source to it.motion }
            slots.put(placing.slots[index], motion, first, shown = !through)
            if (through) {
                val reflects = motion?.reflects == true
                val node =
                    spare[source to reflects]?.removeFirstOrNull() ?: BodyNode(source, reflects, shaders, packs.packOf(source)).also {
                        aloneUploads++
                        model.addNode(it)
                    }
                node.place(scene.drawnBox(index), motion)
                node.show(first, body.givesWay)
                nodes += index to node
            }
            first += body.mesh.faces.size
        }
        spare.values.flatten().forEach {
            model.removeNode(it)
            seen.forget(it.meshes)
            glow.forget(it.meshes)
            it.release()
        }
        alone = nodes.map { it.second }.groupBy { it.mesh to it.reflects }
        aloneFor = Triple(scene, throughs, nodes)
        return nodes
    }

    /** The scene and look last asked which bodies are seen through, and the answer, a body's each in the scene's order. */
    private var throughOf: Triple<Scene, Look, BooleanArray>? = null

    /** Which of [frame]'s bodies have a face its look or its own finish draws seen through: found once for a scene and a look. */
    private fun seenThrough(frame: ModelFrame): BooleanArray {
        throughOf?.let { (scene, look, found) -> if (scene === frame.scene && look === frame.look) return found }
        val marks = frame.look.marks
        var first = 1
        val found = BooleanArray(frame.scene.bodies.size) { index ->
            val count = frame.scene.bodies[index].mesh.faces.size
            var through = frame.scene.bodies[index].seenThrough
            for (face in first until first + count) if ((marks.getOrNull(face)?.opacity ?: 1.0) < 1.0) through = true
            first += count
            through
        }
        // Hovering changes the look and seldom which bodies are seen through: the same answer is the same array, so the
        // bodies' slots and the nodes of those drawn alone are not looked over again.
        val same = throughOf?.let { (scene, _, last) -> if (scene === frame.scene && last.contentEquals(found)) last else null }
        return (same ?: found).also { throughOf = Triple(frame.scene, frame.look, it) }
    }

    /** How many times the bodies' slots have been written, scene or seen-through bodies changed: never for a hover. */
    var slotWrites = 0
        private set

    /** The middle and radius of a sphere round everything [frame] shows, or null where it shows nothing. */
    private fun boundsOf(frame: ModelFrame): Pair<Vec3, Double>? {
        bounded?.let { (scene, sheets, bounds) -> if (scene === frame.scene && sheets === frame.sheets) return bounds }
        return measured(frame).also { bounded = Triple(frame.scene, frame.sheets, it) }
    }

    /** The scene and sheets last measured, and the sphere round them: the same for every frame of a view being turned. */
    private var bounded: Triple<Scene, List<Sheet>, Pair<Vec3, Double>?>? = null

    private fun measured(frame: ModelFrame): Pair<Vec3, Double>? =
        sphereRound(frame.scene.bodies.indices.mapNotNull(frame.scene::drawnBox), frame.sheets)

    fun release() {
        alone.values.flatten().forEach { it.release() }
        batches.release()
        slots.release()
        sheets.second.forEach { it.release() }
        rasters.keep(emptySet())
        grid.release()
        hidden.forEach { it.release() }
        states.release()
        model.release()
        kool.release()
    }

    private companion object {
        const val KEY_UP = 0.6
        const val KEY_LEFT = 0.4
        const val KEY_TOWARDS = 0.7
    }
}

/** A rectangle of a surface, in its pixels: [x] and [y] of its top left corner, and its size. */
class ModelPlace(val x: Int, val y: Int, val width: Int, val height: Int)

/** The painter's lights: the key light's direction, the direction to the eye, and the halfway one for the highlight. */
private class Light(val key: Vec3f, val toEye: Vec3f, val halfway: Vec3f)

/** Where the eye is, whether the view is [parallel], and which way is [up] in it. */
private class Sight(val eye: Vec3f, val parallel: Boolean, val up: Vec3f)

/** The size in pixels of the picture [frame] is drawn into: the view's, times what its smoothing draws it larger by. */
private fun pictureSize(frame: ModelFrame) =
    Vec2f((frame.framing.width * frame.smoothing.scale).toFloat(), (frame.framing.height * frame.smoothing.scale).toFloat())

/** The edges' colour, how wide they are drawn, in pixels of the picture, and the picture's size in them. */
private class EdgeStyle(val rgb: Vec3f, val width: Float, val picture: Vec2f, val tangentShows: Float)

/** What a frame's bodies are drawn with, as their shaders take it; [fadedOpacity] the faded layer's ([FADED_OPACITY]). */
private class Shading(val light: Light, val sight: Sight, val edges: EdgeStyle, val blackLevel: Float, val fadedOpacity: Float)

/** A body's mesh as the GPU holds it: the [source] mesh uploaded, and the rigid [motion] it is drawn under, if any. */
internal class Placed(val source: BodyMesh, val motion: Transform?) {
    /** The source mesh as batches hold it: in one of its hand, as the motion reflects or not. */
    val handed: HandedMesh get() = HandedMesh(source, motion?.reflects == true)
}

/** A scene's bodies' slots in their batches and their placements, a body's each in the scene's order. */
private class Placing(val slots: IntArray, val placed: List<Placed>)

/** This placing drawn further where [scene] carries the bodies after its own ([Scene.afterSeen]). */
private fun Placed.seenBy(scene: Scene): Placed = scene.afterSeen?.let { Placed(source, scene.seenAfter(motion)) } ?: this

/** The mesh this body's is a rigid move of ([BodyMesh.placed]), drawn under that move then the body's own placement. */
internal fun SceneBody.placed(): Placed = mesh.placed().let { mesh ->
    val placement = placement ?: return@let mesh
    Placed(mesh.source, mesh.motion?.let(placement::after) ?: placement)
}

/**
 * The mesh this one is a rigid move of, and the whole motion from it, which may reflect; itself where it is no move. A
 * mesh is uploaded once whichever way it is drawn: drawn reflected, it is drawn by shaders of their own ([Batch.reflects]).
 */
internal fun BodyMesh.placed(): Placed {
    var source = this
    var whole: Transform? = null
    while (true) {
        val motion = source.motion ?: break
        whole = whole?.after(motion.transform) ?: motion.transform
        source = motion.source
    }
    return Placed(source, whole)
}

/** Sets what a line shader draws a frame's lines with. */
private fun KslShader.shadeLines(shading: Shading) {
    bindUniformFloat3(EDGE_RGB).set(shading.edges.rgb)
    bindUniformFloat1(EDGE_WIDTH).set(shading.edges.width)
    bindUniformFloat2(PICTURE_PIXELS).set(shading.edges.picture)
    bindUniformFloat1(TANGENT_SHOWS).set(shading.edges.tangentShows)
    bindUniformFloat3(EYE).set(shading.sight.eye)
    bindUniformFloat3(TO_EYE).set(shading.light.toEye)
    bindUniformFloat1(PARALLEL).set(if (shading.sight.parallel) 1f else 0f)
}

/** Sets what the line culling decides a frame's lines by: where the eye is, and how much of a tangent edge shows. */
private fun KslComputeShader.shadeCulling(shading: Shading) {
    bindUniformFloat3(EYE).set(shading.sight.eye)
    bindUniformFloat3(TO_EYE).set(shading.light.toEye)
    bindUniformFloat1(PARALLEL).set(if (shading.sight.parallel) 1f else 0f)
    bindUniformFloat1(TANGENT_SHOWS).set(shading.edges.tangentShows)
}

/** What a body shader draws, so a frame's values go to the shaders that take them. */
private enum class Drawing { FACES, LINES, SEEN, GLOW }

/**
 * A shader made for the view's bodies: what it draws, whether it draws batches, placing bodies by their slots, and which
 * layer of their faces it takes.
 */
private class Made(val shader: KslShader, val drawing: Drawing, val batched: Boolean, val layer: LayerPass)

/**
 * The shaders every body is drawn with, each made once for the view, the first time it is needed: a body brings its
 * meshes and its own values ([BodyInstance], or its slot in a batch), never a shader of its own.
 */
private class BodyShaders(private val states: FaceStates) {
    private val made = ArrayList<Made>()
    private var slots: Texture2d? = null

    private fun make(shader: KslShader, drawing: Drawing, batched: Boolean, layer: LayerPass = LayerPass.EVERY): KslShader {
        val kept = Made(shader, drawing, batched, layer)
        made += kept
        if (drawing != Drawing.SEEN) kept.bind(states)
        if (batched) slots?.let { shader.bindTexture2d(SLOTS).set(it) }
        return shader
    }

    private fun batchFaces(layer: LayerPass, reflects: Boolean) =
        make(faceShader(seeThrough = false, batched = true, layer = layer, reflects = reflects), Drawing.FACES, batched = true, layer)

    private fun batchLines(layer: LayerPass, pulled: Boolean) =
        make(lineShader(batched = true, pulled = pulled, faces = layer), Drawing.LINES, batched = true, layer)

    // The lines of every batch, of either hand: a line has no front to leave out.
    private val batchLines by lazy {
        LineShaders(batchLines(LayerPass.MODEL, pulled = false), batchLines(LayerPass.MODEL, pulled = true)) to
            LineShaders(batchLines(LayerPass.FADED, pulled = false), batchLines(LayerPass.FADED, pulled = true))
    }

    private fun batchShaders(reflects: Boolean) = BatchShaders(
        batchFaces(LayerPass.MODEL, reflects),
        batchFaces(LayerPass.FADED_DEPTH, reflects),
        batchFaces(LayerPass.FADED, reflects),
        batchLines.first,
        batchLines.second,
    )

    /** What every batch draws with: made with the first batch, the faded layer's too, so a frame that fades makes none. */
    private val batch by lazy { batchShaders(reflects = false) }

    /** What every batch of bodies drawn under a placement that reflects draws with: made with the first of them. */
    private val mirrored by lazy { batchShaders(reflects = true) }
    private val batchSeen by lazy { make(seenShader(batched = true), Drawing.SEEN, batched = true) }
    private val mirroredSeen by lazy { make(seenShader(batched = true, reflects = true), Drawing.SEEN, batched = true) }
    private val batchGlow by lazy { make(glowShader(batched = true), Drawing.GLOW, batched = true) }
    private val mirroredGlow by lazy { make(glowShader(batched = true, reflects = true), Drawing.GLOW, batched = true) }
    private val through by lazy { make(faceShader(seeThrough = true), Drawing.FACES, batched = false) }
    private val mirroredThrough by lazy { make(faceShader(seeThrough = true, reflects = true), Drawing.FACES, batched = false) }

    /** What a batch draws with, of bodies drawn under a placement that [reflects] or not. */
    fun batchFor(reflects: Boolean): BatchShaders = if (reflects) mirrored else batch

    /** What a batch's faces are drawn with in the seen-faces pass, and in the glow's. */
    fun seenFor(reflects: Boolean): KslShader = if (reflects) mirroredSeen else batchSeen

    fun glowFor(reflects: Boolean): KslShader = if (reflects) mirroredGlow else batchGlow

    /** What a body seen through draws its faces with, under a placement that [reflects] or not. */
    fun throughFor(reflects: Boolean): KslShader = if (reflects) mirroredThrough else through
    val lines by lazy { make(lineShader(), Drawing.LINES, batched = false) }

    /** How many shaders have been made. */
    val count: Int get() = made.size

    /** The face states are in another texture: every shader that reads them reads the new one. */
    fun rebind() = made.forEach { if (it.drawing != Drawing.SEEN) it.bind(states) }

    /** The slots are in [texture]: every batch's shader reads it. */
    fun bindSlots(texture: Texture2d) {
        slots = texture
        made.forEach { if (it.batched) it.shader.bindTexture2d(SLOTS).set(texture) }
    }

    /** Sets what a frame's bodies are drawn with; [seeThrough] where one of them is seen through. */
    fun shade(shading: Shading, seeThrough: Boolean) {
        val (light, sight) = shading.light to shading.sight
        if (seeThrough) through
        for (kept in made) {
            val shader = kept.shader
            if (kept.layer == LayerPass.FADED) shader.bindUniformFloat1(FADED_OPACITY).set(shading.fadedOpacity)
            when (kept.drawing) {
                Drawing.FACES -> {
                    shader.bindUniformFloat3(KEY_LIGHT).set(light.key)
                    shader.bindUniformFloat3(TO_EYE).set(light.toEye)
                    shader.bindUniformFloat3(HALFWAY).set(light.halfway)
                    shader.bindUniformFloat3(EYE).set(sight.eye)
                    shader.bindUniformFloat1(PARALLEL).set(if (sight.parallel) 1f else 0f)
                    shader.bindUniformFloat3(UP).set(sight.up)
                    shader.bindUniformFloat1(BLACK_LIFT).set(shading.blackLevel)
                }
                Drawing.LINES -> shader.shadeLines(shading)
                Drawing.SEEN, Drawing.GLOW -> Unit
            }
        }
    }
}

/** A mesh's own values ([BodyInstance]), written again only when they change. */
private class BodyValues {
    val list = MeshInstanceList(BodyInstance, 1)
    private var first = -1
    private var layer: EdgeLayer? = null
    private var back = 0f

    fun put(first: Int, layer: EdgeLayer, back: Float) {
        if (first == this.first && layer == this.layer && back == this.back) return
        this.first = first
        this.layer = layer
        this.back = back
        list.clear()
        list.addInstance {
            set(BodyInstance.first, first.toFloat())
            set(BodyInstance.layer, layer.code)
            set(BodyInstance.back, back)
        }
    }
}

/**
 * The strip of four corners a body's lines are drawn as, which carries what the mesh says of itself ([LineQuad]):
 * written again only when that changes.
 */
private class LineValues {
    val strip = IndexedVertexList(LineQuad)
    private var first = -1
    private var layer: EdgeLayer? = null
    private var back = 0f

    fun put(first: Int, layer: EdgeLayer, back: Float) {
        if (first == this.first && layer == this.layer && back == this.back) return
        this.first = first
        this.layer = layer
        this.back = back
        strip.clear()
        for (corner in 0 until STRIP_CORNERS) {
            strip.addVertex {
                set(LineQuad.side, STRIP_SIDES[corner])
                set(LineQuad.first, first.toFloat())
                set(LineQuad.layer, layer.code)
                set(LineQuad.back, back)
            }
        }
        for (corner in STRIP_TRIANGLES) strip.addIndex(corner)
    }
}

/**
 * One body seen through, on the GPU alone: its faces' triangles, blended over what is behind, and its edges and its
 * curved faces' outlines as lines, of the [mesh] it was made with, drawn under the model matrix of the body's motion
 * from it. Its edges behind its faces are drawn under them from a second mesh, the rest over them.
 */
private class BodyNode(val mesh: BodyMesh, val reflects: Boolean, private val shaders: BodyShaders, pack: BodyPack) : Node("body") {
    private val placement = MatrixTransformF().also { transform = it }
    private var motion: Transform? = null
    private var centre = Vec3(0.0, 0.0, 0.0)
    private val faceValues = BodyValues()

    // The pack's own lists, let go once the GPU holds them: the body is not held twice.
    private val faces = Mesh(pack.faces.apply { letsGoOnUpload = true }, faceValues.list, name = "faces").also {
        it.shader = shaders.throughFor(reflects)
    }

    // The body's lines, each held once; a mesh draws them all as instances of its own strip of four corners.
    private val lines = pack.lines.apply { letsGoOnUpload = true }
    private val edgeValues = LineValues()
    private val edges = Mesh(edgeValues.strip, lines, name = "edges").also { it.shader = shaders.lines }

    private val behindValues = LineValues()
    private val behind = Mesh(behindValues.strip, lines, name = "edges behind").also { it.shader = shaders.lines }

    /** The meshes this body draws with. */
    val meshes: List<Mesh<*>> get() = listOf(faces, edges)

    init {
        addNode(behind)
        addNode(faces)
        addNode(edges)
    }

    /** Draws a body whose mesh, drawn, lies in [box], and is this node's under [moved] (null: as it is). */
    fun place(box: Aabb?, moved: Transform?) {
        // The mesh's box, as drawn: the body's own bounds are its exact surfaces', which a body new to the scene, as a
        // part placed anew is, measured on this thread as it was first drawn.
        centre = box?.let { (it.min + it.max) * HALF } ?: centre
        if (moved == motion) return
        motion = moved
        if (moved == null) {
            placement.setIdentity()
        } else {
            val (x, y, z) = Triple(moved.row0, moved.row1, moved.row2)
            val at = moved.translation
            placement.setMatrix(
                Mat4f(
                    Vec4f(x.x.toFloat(), y.x.toFloat(), z.x.toFloat(), 0f),
                    Vec4f(x.y.toFloat(), y.y.toFloat(), z.y.toFloat(), 0f),
                    Vec4f(x.z.toFloat(), y.z.toFloat(), z.z.toFloat(), 0f),
                    Vec4f(at.x.toFloat(), at.y.toFloat(), at.z.toFloat(), 1f),
                ),
            )
        }
    }

    /** Draws the body with [first] the id of its first face; one that [givesWay] put back from what stands where it does. */
    fun show(first: Int, givesWay: Boolean) {
        val back = if (givesWay) GIVES_WAY_BACK else 0f
        faceValues.put(first, EdgeLayer.ALL, back)
        edgeValues.put(first, EdgeLayer.IN_FRONT, back)
        behindValues.put(first, EdgeLayer.BEHIND, back)
    }

    /** Draws the body in draw group [group]: its edges behind, its faces, then its edges in front. */
    fun drawn(group: Int) {
        faces.drawGroupId = group
        edges.drawGroupId = group
        behind.drawGroupId = group
    }

    fun distanceFrom(eye: Vec3, forward: Vec3): Double = (centre - eye) dot forward
}

/** A sheet on the GPU, in the colour the look gives it, over [picture] where it shows one. */
private class SheetNode(sheet: Sheet, picture: Texture2d?) : Node("sheet") {
    val overFaded = sheet.overFaded
    private val shader = if (picture == null) {
        sheetShader()
    } else {
        imageShader(overFaded).also { it.bindTexture2d(SHEET_PICTURE).set(picture) }
    }
    private val centre = sheet.corners.reduce(Vec3::plus) * (1.0 / sheet.corners.size)

    init {
        addNode(if (picture == null) flat(sheet) else pictured(sheet))
    }

    private fun flat(sheet: Sheet) = Mesh(SheetCorner, name = "sheet").apply {
        sheet.corners.forEach { corner -> geometry.addVertex { set(SheetCorner.position, corner.toVec3f()) } }
        sheet.triangles.forEach { geometry.addIndex(it) }
        shader = this@SheetNode.shader
    }

    private fun pictured(sheet: Sheet) = Mesh(ImageCorner, name = "image").apply {
        sheet.corners.zip(IMAGE_CORNERS) { corner, at ->
            geometry.addVertex {
                set(ImageCorner.position, corner.toVec3f())
                set(ImageCorner.at, at)
            }
        }
        sheet.triangles.forEach { geometry.addIndex(it) }
        shader = this@SheetNode.shader
    }

    /** Takes [argb] as its colour, its alpha the most of it that shows. */
    fun colour(argb: Int) = shader.bindUniformFloat4(SHEET_COLOUR).set(
        Vec4f(
            (argb shr RED_SHIFT and BYTE) / CHANNEL,
            (argb shr GREEN_SHIFT and BYTE) / CHANNEL,
            (argb and BYTE) / CHANNEL,
            (argb ushr ALPHA_SHIFT and BYTE) / CHANNEL,
        ),
    )

    fun distanceFrom(eye: Vec3, forward: Vec3): Double = (centre - eye) dot forward
}

/**
 * The grid's lines on the GPU, drawn after the opaque model, where it does not hide them: one node, one shader and one mesh for as long as
 * the view lives. A frame sets where the grid fades; the lines are written again only when they are other lines.
 */
private class GridNode : Node("grid") {
    private val shader = gridShader()
    private val lines = Mesh(IndexedVertexList(GridCorner), name = "grid lines").also {
        it.shader = shader
        addNode(it)
    }
    private var shown: List<GridLine>? = null
    private val field = Texture2d(TexFormat.R, MipMapping.Off, SamplerSettings().linear().clamped(), "grid field")
        .also(shader.bindTexture2d(GRID_FIELD)::set)
    private var strengths: ByteArray? = null

    init {
        write(ByteArray(GroundField.SIZE * GroundField.SIZE))
    }

    /** Puts [strengths] in the texture the lines show by: again only where they are others. */
    private fun write(strengths: ByteArray) {
        if (strengths === this.strengths) return
        this.strengths = strengths
        val bytes = Uint8Buffer(strengths.size)
        for (at in strengths.indices) bytes[at] = strengths[at].toUByte()
        field.uploadLazy(imageOf(bytes, GroundField.SIZE, GroundField.SIZE, TexFormat.R))
    }

    private fun showIn(shown: GridShown?) {
        shader.bindUniformFloat1(GRID_IN_FIELD).set(if (shown == null) 0f else 1f)
        if (shown == null) return
        val (field, ground) = shown.field to shown.ground
        write(field.strengths)

        // A coordinate of the ground, as a share of the way across the field.
        fun share(row: Vec3, from: Double) = Vec4f(
            (row.x / field.side).toFloat(),
            (row.y / field.side).toFloat(),
            (row.z / field.side).toFloat(),
            (from / field.side).toFloat(),
        )
        shader.bindUniformFloat4(GRID_FIELD_X).set(share(ground.row0, ground.translation.x - field.x))
        shader.bindUniformFloat4(GRID_FIELD_Y).set(share(ground.row1, ground.translation.y - field.y))
    }

    override fun release() {
        super.release()
        field.release()
    }

    /** Draws [grid] in a picture of [picture] pixels, its lines [scale] times as wide as it says, or nothing where it is null. */
    fun show(grid: GridLines?, scale: Int, picture: Vec2f) {
        isVisible = grid != null
        if (grid == null) return
        shader.bindUniformFloat1(GRID_WIDTH).set(grid.width * scale)
        shader.bindUniformFloat2(PICTURE_PIXELS).set(picture)
        shader.bindUniformFloat3(GRID_CENTRE).set(grid.centre.toVec3f())
        shader.bindUniformFloat1(GRID_REACH).set(grid.reach.toFloat())
        showIn(grid.shown)
        if (grid.lines === shown) return
        shown = grid.lines
        val geometry = lines.geometry
        geometry.clear()
        grid.lines.forEach { line ->
            val colour = Vec4f(
                (line.argb shr RED_SHIFT and BYTE) / CHANNEL,
                (line.argb shr GREEN_SHIFT and BYTE) / CHANNEL,
                (line.argb and BYTE) / CHANNEL,
                (line.argb ushr ALPHA_SHIFT and BYTE) / CHANNEL,
            )
            // A strip the shader widens to the line on the screen: two corners at each end, each with the other end.
            val first = geometry.numVertices
            for (corner in 0 until STRIP_CORNERS) {
                val (at, other) = if (corner < 2) line.from to line.to else line.to to line.from
                geometry.addVertex {
                    set(GridCorner.at, at.toVec3f())
                    set(GridCorner.colour, colour)
                    set(GridCorner.other, other.toVec3f())
                    set(GridCorner.side, STRIP_SIDES[corner])
                    set(GridCorner.spread, line.spread)
                }
            }
            for (corner in STRIP_TRIANGLES) geometry.addIndex(first + corner)
        }
    }
}

/** A face's mesh and how the scene carries it to where it is drawn ([Scene.drawnMeshOf]); null: drawn where it stands. */
private data class DrawnFace(val mesh: FaceMesh, val placement: Transform?) {
    /** Whether it is the same mesh, placed the same. */
    fun sameAs(other: DrawnFace): Boolean = mesh === other.mesh && placement == other.placement
}

/**
 * A hidden layer on the GPU: its faces' triangles, drawn only where they are behind what is drawn and the face seen
 * there, from [seen], is not one of them. One node, shader and mesh for as long as the layer is shown; a frame writes
 * its triangles again only where its faces' meshes are other meshes, and its members only where their ids are others.
 */
private class HiddenNode(seen: Texture2d) : Node("hidden") {
    private val shader = hiddenShader()
    private val faces = Mesh(HiddenCorner, name = "hidden faces").also {
        it.shader = shader
        addNode(it)
    }

    /** Its meshes, as the passes that draw them know them. */
    val drawn: List<Mesh<*>> get() = listOf(faces)
    private var members = membersOf(1)
    private var rows = 1
    private var ids: List<Int>? = null
    private var meshes: List<DrawnFace>? = null

    init {
        shader.bindTexture2d(SEEN).set(seen)
        shader.bindTexture2d(MEMBERS).set(members)
    }

    /** Draws [layer] of [scene]. */
    fun show(scene: Scene, layer: HiddenLayer) {
        shader.apply {
            bindUniformFloat3(HIDDEN_RGB).set(
                Vec3f(
                    (layer.argb shr RED_SHIFT and BYTE) / CHANNEL,
                    (layer.argb shr GREEN_SHIFT and BYTE) / CHANNEL,
                    (layer.argb and BYTE) / CHANNEL,
                ),
            )
            bindUniformFloat1(HIDDEN_BEHIND).set(layer.behind)
            bindUniformFloat1(HIDDEN_STRIPE).set(layer.stripe)
            bindUniformFloat1(STRIPE_GAP).set(layer.gap)
            bindUniformFloat1(STRIPE_WIDTH).set(layer.width)
        }
        // The same faces of the same scene, as each frame of a turning view has: nothing to look up or mark again
        // (report 628: highlights are cheap).
        if (scene === shownScene && layer.faces === shownFaces) return
        shownScene = scene
        shownFaces = layer.faces
        mark(layer.faces.map(scene::idOf), (scene.faceCount + 1 + STATE_ROW - 1) / STATE_ROW)
        // Each face where the scene draws it: a placed part's faces are its solid's own, carried by its placement, as
        // its body is drawn; read where the solid stands, a part placed away showed its stripes there (report 180).
        fill(layer.faces.mapNotNull { face -> scene.drawnMeshOf(face)?.let { (mesh, placement) -> DrawnFace(mesh, placement) } })
    }

    // The scene and faces last marked.
    private var shownScene: Scene? = null
    private var shownFaces: List<FaceKey>? = null

    /** Marks the faces of [given] ids as this layer's, in a texture of [needed] rows. */
    private fun mark(given: List<Int>, needed: Int) {
        if (given == ids && needed == rows) return
        ids = given
        if (needed != rows) {
            rows = needed
            members.release()
            members = membersOf(rows)
            shader.bindTexture2d(MEMBERS).set(members)
        }
        val marks = Uint8Buffer(STATE_ROW * rows)
        given.forEach { marks[it] = BYTE.toUByte() }
        marks[0] = 0.toUByte()
        members.uploadLazy(imageOf(marks, STATE_ROW, rows, TexFormat.R))
    }

    /** Writes the triangles of [given] where they are drawn, unless they are the meshes written last, placed as then. */
    private fun fill(given: List<DrawnFace>) {
        val written = meshes
        if (written != null && written.size == given.size && written.indices.all { written[it].sameAs(given[it]) }) return
        meshes = given
        val geometry = faces.geometry
        geometry.clear()
        given.forEach { (face, placement) ->
            val first = face.positions.map { place ->
                val drawn = placement?.point(place) ?: place
                geometry.addVertex { set(HiddenCorner.position, drawn.toVec3f()) }
            }
            face.triangles.forEach { geometry.addIndex(first[it]) }
        }
    }

    /** Reads which face is seen where from [seen]. */
    fun read(seen: Texture2d) = shader.bindTexture2d(SEEN).set(seen)

    // Released, it holds nothing of what it showed: the GPU's own release of its mesh, a few frames later, holds the node.
    override fun doRelease() {
        shownScene = null
        shownFaces = null
        meshes = null
        super.doRelease()
        members.release()
    }

    private companion object {
        fun membersOf(rows: Int) = Texture2d(TexFormat.R, MipMapping.Off, SamplerSettings().nearest(), "hidden members $rows")
    }
}

/**
 * The face seen at each pixel, by id, where the opaque faces drawn are nearest the eye: the same meshes as the view
 * draws, each drawn by [shaderOf]'s shader for it, and nothing else. Drawn only while there are hidden layers.
 */
private class SeenFaces(
    model: Node,
    private val shaderOf: (Mesh<*>) -> KslShader?,
    attachments: AttachmentConfig = AttachmentConfig {
        // Integer ids are read whole, never filtered: a browser's WebGPU refuses a filtering sampler for them.
        addColor(TexFormat.R_I32, filterMethod = FilterMethod.NEAREST)
        defaultDepth()
    },
    name: String = "seen faces",
) : OffscreenPass2d(model, attachments, Vec2i(1, 1), name) {
    private val pipelines = HashMap<Mesh<*>, DrawPipeline?>()

    val ids: Texture2d get() = checkNotNull(colorTexture)

    init {
        onAfterCollectDrawCommands += { viewData ->
            val ctx = KoolSystem.requireContext()
            viewData.drawQueue.forEach { cmd ->
                val pipeline = pipelines.getOrPut(cmd.mesh) { shaderOf(cmd.mesh)?.getOrCreatePipeline(cmd.mesh, ctx) }
                if (pipeline == null || shaderOf(cmd.mesh) == null) cmd.isActive = false else cmd.pipeline = pipeline
            }
        }
    }

    /** Draws at [width] by [height], with the view's [camera]. */
    fun drawAt(width: Int, height: Int, camera: de.fabmax.kool.scene.Camera) {
        if (width != this.width || height != this.height) setSize(width, height)
        this.camera = camera
    }

    /** Forgets the meshes of a body no longer shown. */
    fun forget(meshes: List<Mesh<*>>) = meshes.forEach { pipelines.remove(it) }
}

/** Has the shader read [states]: each face's state, and its layer where it takes faces of one layer. */
private fun Made.bind(states: FaceStates) {
    shader.bindTexture2d(FACE_STATES).set(states.texture)
    if (layer != LayerPass.EVERY) shader.bindTexture2d(FACE_LAYERS).set(states.layers)
}

/**
 * The middle and radius of a sphere round [bodies]' meshes and [sheets]' corners, or null where there are none: what is
 * drawn, from each mesh's box, found once a mesh. The bodies' own bounds, their exact surfaces', were measured on the
 * frames' thread for every body new to a scene: half a second for a frame of a hover or a click on a large assembly
 * (RC buggy, 2026-11-24), the window's frames quick meanwhile.
 */
internal fun sphereRound(boxes: List<Aabb>, sheets: List<Sheet>): Pair<Vec3, Double>? {
    val corners = sheets.flatMap { it.corners }
    if (boxes.isEmpty() && corners.isEmpty()) return null
    val points = boxes.flatMap { listOf(it.min, it.max) } + corners
    val low = Vec3(points.minOf { it.x }, points.minOf { it.y }, points.minOf { it.z })
    val high = Vec3(points.maxOf { it.x }, points.maxOf { it.y }, points.maxOf { it.z })
    return (low + high) / 2.0 to (high - low).length / 2
}
