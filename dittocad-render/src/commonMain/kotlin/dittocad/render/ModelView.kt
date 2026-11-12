package dittocad.render

import de.fabmax.kool.KoolSystem
import de.fabmax.kool.math.Mat4f
import de.fabmax.kool.math.Vec2f
import de.fabmax.kool.math.Vec2i
import de.fabmax.kool.math.Vec3f
import de.fabmax.kool.math.Vec4f
import de.fabmax.kool.math.rad
import de.fabmax.kool.modules.ksl.KslShader
import de.fabmax.kool.pipeline.AttachmentConfig
import de.fabmax.kool.pipeline.BufferedImageData2d
import de.fabmax.kool.pipeline.ClearColorFill
import de.fabmax.kool.pipeline.DrawPipeline
import de.fabmax.kool.pipeline.MipMapping
import de.fabmax.kool.pipeline.OffscreenPass2d
import de.fabmax.kool.pipeline.SamplerSettings
import de.fabmax.kool.pipeline.TexFormat
import de.fabmax.kool.pipeline.Texture2d
import de.fabmax.kool.scene.MatrixTransformF
import de.fabmax.kool.scene.Mesh
import de.fabmax.kool.scene.Node
import de.fabmax.kool.scene.OrthographicCamera
import de.fabmax.kool.scene.PerspectiveCamera
import de.fabmax.kool.scene.geometry.IndexedVertexList
import de.fabmax.kool.scene.geometry.PrimitiveType
import de.fabmax.kool.util.Uint8Buffer
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.viewport.Camera
import dittocad.viewport.GridLine
import dittocad.viewport.GridLines
import dittocad.viewport.HiddenLayer
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Sheet
import de.fabmax.kool.scene.Scene as KoolScene

/** The painter's near plane, as a share of the camera's distance to its target (View.NEAR). */
private const val NEAR = 0.01

/** How far past the scene's bounds a parallel view's depth range reaches, as a share of their size, so nothing is cut. */
private const val DEPTH_MARGIN = 0.5

/** Neighbouring triangles of one face turned by less than this, as a cosine, are flat: no outline between them (Partition). */
private const val FLAT_TURN = 1.0 - 1e-9

/** Draw groups: opaque faces first, then the edges over them, then what is seen through, farthest first. */
private const val OPAQUE_FACES = 1
private const val OPAQUE_EDGES = 2
private const val SEEN_THROUGH = 3

/** Drawn after everything: the pass that makes the frame opaque. */
private const val LAST = Int.MAX_VALUE

/** The hidden layers, after the model and before the frame is made opaque, in the order given. */
private const val HIDDEN = LAST - 1

/** The corners of the square covering the whole image, in clip space, in order round it. */
private val WHOLE_IMAGE = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)

/** The middle of two places, as a share of their sum. */
private const val HALF = 0.5

/** Corners of a triangle. */
private const val CORNERS = 3

private const val CHANNEL = 255f
private const val ALPHA_SHIFT = 24
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val BYTE = 0xff

/**
 * The model on the GPU, drawn as the painter draws it: faces lit and marked, edges and outlines, sheets and see-through
 * bodies blended over what is behind, over the grid, on the background. Each body's meshes are uploaded once, when it first shows,
 * and kept for as long as each frame shows the same body mesh; hovering or selecting changes only the face states.
 */
class ModelView {
    val kool: KoolScene = KoolScene("model")
    private val perspective = PerspectiveCamera()
    private val parallel = OrthographicCamera().apply { isKeepAspectRatio = true }
    private val states = FaceStates()
    private var bodies: Map<BodyMesh, List<BodyNode>> = emptyMap()
    private var sheets: Pair<List<Sheet>, List<SheetNode>> = emptyList<Sheet>() to emptyList()
    private val grid = GridNode().also { kool.addNode(it, 0) }
    private var hidden: List<HiddenNode> = emptyList()
    private var seenBy: Map<Mesh<*>, BodyNode> = emptyMap()
    private val seen = SeenFaces(kool) { mesh -> seenBy[mesh]?.seenShader(mesh) }.also {
        it.isEnabled = false
        kool.addOffscreenPass(it)
    }

    init {
        kool.addNode(
            Mesh(ScreenCorner, name = "opaque").apply {
                WHOLE_IMAGE.forEach { (x, y) -> geometry.addVertex { set(ScreenCorner.position, Vec2f(x, y)) } }
                for (corner in 1 until WHOLE_IMAGE.size - 1) geometry.addIndices(0, corner, corner + 1)
                shader = opaqueShader()
                drawGroupId = LAST
            },
        )
    }

    /** How many body meshes this view has uploaded since it was made: one per body shown, and one per body changed. */
    var uploads = 0
        private set

    /** Sets the view up to draw [frame]: what changed since the last frame uploaded, the rest kept. */
    fun show(frame: ModelFrame) {
        val nodes = sync(frame.scene)
        val rebind = states.show(frame.scene, frame.look)
        syncSheets(frame.sheets)
        grid.show(frame.backdrop.grid)
        syncHidden(frame.scene, frame.hidden)
        kool.clearColor = ClearColorFill(frame.backdrop.background.toColor())
        look(frame, nodes, rebind)
    }

    /**
     * One node per body of [scene], each kept from the last frame where it shows the same mesh, or a rigid move of the
     * same mesh, which only sets its model matrix; made where the mesh is new.
     */
    private fun sync(scene: Scene): List<BodyNode> {
        val spare = bodies.mapValues { it.value.toMutableList() }
        val nodes = scene.bodies.map { body ->
            val placed = body.mesh.placed()
            val node = spare[placed.source]?.removeFirstOrNull() ?: BodyNode(placed.source, states).also {
                uploads++
                kool.addNode(it)
            }
            node.also { it.place(body, placed.motion) }
        }
        spare.values.flatten().forEach {
            kool.removeNode(it)
            seen.forget(it.meshes)
            it.release()
        }
        bodies = nodes.groupBy { it.mesh }
        seenBy = nodes.flatMap { node -> node.meshes.map { it to node } }.toMap()
        return nodes
    }

    private fun syncSheets(given: List<Sheet>) {
        if (given == sheets.first) return
        sheets.second.forEach {
            kool.removeNode(it)
            it.release()
        }
        sheets = given to given.map { SheetNode(it).also(kool::addNode) }
    }

    /**
     * One node per hidden layer, kept from frame to frame: a node, its shader and its textures are made only when
     * there are more layers than before, and each writes its faces again only where they are other faces.
     */
    private fun syncHidden(scene: Scene, layers: List<HiddenLayer>) {
        seen.isEnabled = layers.isNotEmpty()
        hidden.drop(layers.size).forEach {
            kool.removeNode(it)
            it.release()
        }
        hidden = layers.mapIndexed { index, layer ->
            val node = hidden.getOrNull(index) ?: HiddenNode(seen.ids).also(kool::addNode)
            node.drawGroupId = HIDDEN - layers.size + index
            node.also { it.show(scene, layer) }
        }
    }

    private fun look(frame: ModelFrame, nodes: List<BodyNode>, rebind: Boolean) {
        val camera = frame.framing.camera
        val eye = camera.eye
        val toEye = camera.facing
        val forward = -toEye
        // The painter's lights (View): a key light above and left of the view, and the halfway direction for the highlight.
        val key = (camera.up * KEY_UP - camera.right * KEY_LEFT + toEye * KEY_TOWARDS).normalized()
        kool.camera = aim(camera, boundsOf(frame))
        val edgeRgb = frame.look.edges.let { Vec3f(it.red / CHANNEL, it.green / CHANNEL, it.blue / CHANNEL) }
        val shading = Shading(
            Light(key.toVec3f(), toEye.toVec3f(), (key + toEye).normalized().toVec3f()),
            Sight(eye.toVec3f(), camera.orthographic),
            // Every edge is the GPU's own line, one pixel wide: the look's line width is not used.
            EdgeStyle(edgeRgb),
        )
        if (seen.isEnabled) {
            seen.drawAt(frame.framing.width, frame.framing.height, kool.camera)
            // Resizing makes the pass a new texture: each layer reads the one drawn this frame.
            hidden.forEach { it.read(seen.ids) }
        }
        var first = 1
        val seeThrough = mutableListOf<Pair<Double, Node>>()
        nodes.forEachIndexed { index, node ->
            val body = frame.scene.bodies[index]
            val count = body.mesh.faces.size
            val through = (first until first + count).any { (frame.look.marks.getOrNull(it)?.opacity ?: 1.0) < 1.0 }
            node.show(first, through, shading, rebind)
            if (through) seeThrough += node.distanceFrom(eye, forward) to node else node.drawn(OPAQUE_FACES, OPAQUE_EDGES)
            first += count
        }
        sheets.second.forEachIndexed { index, sheet ->
            sheet.colour(frame.look.sheets.getOrElse(index) { 0 })
            seeThrough += sheet.distanceFrom(eye, forward) to sheet
        }
        // Farthest first, so each is blended over what is behind it.
        seeThrough.sortedByDescending { it.first }.forEachIndexed { rank, (_, node) ->
            when (node) {
                is BodyNode -> node.drawn(SEEN_THROUGH + rank, SEEN_THROUGH + rank)
                else -> node.drawGroupId = SEEN_THROUGH + rank
            }
        }
    }

    /** kool's camera for [camera]; a parallel one reaches past [bounds] in depth, so nothing is cut. */
    private fun aim(camera: Camera, bounds: Pair<Vec3, Double>?): de.fabmax.kool.scene.Camera {
        val (eye, up, target) = Triple(camera.eye.toVec3f(), camera.up.toVec3f(), camera.target.toVec3f())
        return if (camera.orthographic) {
            parallel.apply {
                setupCamera(position = eye, up = up, lookAt = target)
                val depth = bounds?.let { (centre, radius) -> ((centre - camera.eye) dot -camera.facing) to radius * (1 + DEPTH_MARGIN) }
                val (middle, reach) = depth ?: (camera.distance to camera.distance)
                val height = 2 * camera.distance * kotlin.math.tan(camera.fieldOfView / 2)
                setCentered(height.toFloat(), (middle - reach).toFloat(), (middle + reach).toFloat())
            }
        } else {
            perspective.apply {
                setupCamera(position = eye, up = up, lookAt = target)
                fovY = camera.fieldOfView.toFloat().rad
                clipNear = (camera.distance * NEAR).toFloat()
            }
        }
    }

    /** The middle and radius of a sphere round everything [frame] shows, or null where it shows nothing. */
    private fun boundsOf(frame: ModelFrame): Pair<Vec3, Double>? {
        val points = frame.scene.bodies.flatMap { body -> listOf(body.body.bounds.min, body.body.bounds.max) } +
            frame.sheets.flatMap { it.corners }
        if (points.isEmpty()) return null
        val low = Vec3(points.minOf { it.x }, points.minOf { it.y }, points.minOf { it.z })
        val high = Vec3(points.maxOf { it.x }, points.maxOf { it.y }, points.maxOf { it.z })
        return (low + high) / 2.0 to (high - low).length / 2
    }

    fun release() {
        bodies.values.flatten().forEach { it.release() }
        sheets.second.forEach { it.release() }
        grid.release()
        hidden.forEach { it.release() }
        states.release()
        kool.release()
    }

    private companion object {
        const val KEY_UP = 0.6
        const val KEY_LEFT = 0.4
        const val KEY_TOWARDS = 0.7
    }
}

/** The painter's lights: the key light's direction, the direction to the eye, and the halfway one for the highlight. */
private class Light(val key: Vec3f, val toEye: Vec3f, val halfway: Vec3f)

/** Where the eye is, and whether the view is [parallel]. */
private class Sight(val eye: Vec3f, val parallel: Boolean)

/** The edges' colour. */
private class EdgeStyle(val rgb: Vec3f)

/** What a frame's bodies are drawn with, as their shaders take it. */
private class Shading(val light: Light, val sight: Sight, val edges: EdgeStyle)

/** A body's mesh as the GPU holds it: the [source] mesh uploaded, and the rigid [motion] it is drawn under, if any. */
private class Placed(val source: BodyMesh, val motion: Transform?)

/**
 * The mesh this one is a rigid move of, and the whole motion from it; itself where it is no move. A motion that
 * reflects ends the walk: it turns triangles round, so its mesh is uploaded as it is.
 */
private fun BodyMesh.placed(): Placed {
    var source = this
    var whole: Transform? = null
    while (true) {
        val motion = source.motion?.takeIf { !it.transform.reflects } ?: break
        whole = whole?.after(motion.transform) ?: motion.transform
        source = motion.source
    }
    return Placed(source, whole)
}

/**
 * One body on the GPU: its faces' triangles, and its edges and its curved faces' outlines as lines, of the [mesh] it
 * was made with, drawn under the model matrix of the body's motion from it.
 */
private class BodyNode(val mesh: BodyMesh, private val states: FaceStates) : Node("body") {
    private val placement = MatrixTransformF().also { transform = it }
    private var motion: Transform? = null
    private var centre = Vec3(0.0, 0.0, 0.0)
    private val opaque = faceShader(seeThrough = false)
    private val through by lazy { faceShader(seeThrough = true).also { it.bind(states) } }
    private val edging = lineShader()
    private val faces = facesOf(mesh).also { it.shader = opaque }
    private val edges = edgesOf(mesh).also { it.shader = edging }

    // A body seen through draws its edges behind its faces from a second mesh, made the first time it is seen through.
    private val behind by lazy {
        Mesh(edges.geometry, name = "edges behind").also {
            it.shader = lineShader().also { shader -> shader.bind(states) }
            addNode(it, 0)
        }
    }
    private var seenThrough = false
    private var isSeenThrough = false
    private val seeing = seenShader()

    /** The meshes this body draws with. */
    val meshes: List<Mesh<*>> get() = listOf(faces, edges)

    /** The shader the seen-faces pass draws [mesh] with: its faces' ids, while it is opaque; nothing else. */
    fun seenShader(mesh: Mesh<*>): KslShader? = seeing.takeIf { mesh === faces && !isSeenThrough }

    init {
        listOf(opaque, edging).forEach { it.bind(states) }
        addNode(faces)
        addNode(edges)
    }

    /** Draws [body], whose mesh is this node's under [moved] (null: as it is). */
    fun place(body: SceneBody, moved: Transform?) {
        centre = body.body.bounds.let { (it.min + it.max) * HALF }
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

    fun show(first: Int, seeThrough: Boolean, shading: Shading, rebind: Boolean) {
        val (light, sight) = shading.light to shading.sight
        val shader = if (seeThrough) through else opaque
        faces.shader = shader
        seenThrough = seenThrough || seeThrough
        isSeenThrough = seeThrough
        seeing.bindUniformInt1(FIRST_FACE).set(first)
        val lines = listOfNotNull(edges.shader as KslShader, if (seenThrough) behind.shader as KslShader else null)
        if (rebind) (listOfNotNull(opaque, if (seeThrough) through else null) + lines).forEach { it.bind(states) }
        shader.bindUniformInt1(FIRST_FACE).set(first)
        shader.bindUniformFloat3(KEY_LIGHT).set(light.key)
        shader.bindUniformFloat3(TO_EYE).set(light.toEye)
        shader.bindUniformFloat3(HALFWAY).set(light.halfway)
        lines.forEach { line ->
            line.bindUniformInt1(FIRST_FACE).set(first)
            line.bindUniformFloat3(EDGE_RGB).set(shading.edges.rgb)
            line.bindUniformFloat3(EYE).set(sight.eye)
            line.bindUniformFloat3(TO_EYE).set(light.toEye)
            line.bindUniformFloat1(PARALLEL).set(if (sight.parallel) 1f else 0f)
        }
        edging.bindUniformFloat1(EDGE_LAYER).set(if (seeThrough) EdgeLayer.IN_FRONT.code else EdgeLayer.ALL.code)
        if (seenThrough) {
            behind.isVisible = seeThrough
            (behind.shader as KslShader).bindUniformFloat1(EDGE_LAYER).set(EdgeLayer.BEHIND.code)
        }
    }

    fun drawn(facesGroup: Int, edgesGroup: Int) {
        faces.drawGroupId = facesGroup
        edges.drawGroupId = edgesGroup
        if (seenThrough) behind.drawGroupId = facesGroup
    }

    fun distanceFrom(eye: Vec3, forward: Vec3): Double = (centre - eye) dot forward
}

/** A sheet on the GPU, in the colour the look gives it. */
private class SheetNode(sheet: Sheet) : Node("sheet") {
    private val shader = sheetShader()
    private val centre = sheet.corners.reduce(Vec3::plus) * (1.0 / sheet.corners.size)

    init {
        addNode(
            Mesh(SheetCorner, name = "sheet").apply {
                sheet.corners.forEach { corner ->
                    geometry.addVertex { set(SheetCorner.position, corner.toVec3f()) }
                }
                sheet.triangles.forEach { geometry.addIndex(it) }
                shader = this@SheetNode.shader
            },
        )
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
 * The grid's lines on the GPU, drawn first and under everything else: one node, one shader and one mesh for as long as
 * the view lives. A frame sets where the grid fades; the lines are written again only when they are other lines.
 */
private class GridNode : Node("grid") {
    private val shader = gridShader()
    private val lines = Mesh(IndexedVertexList(GridCorner, primitiveType = PrimitiveType.LINES), name = "grid lines").also {
        it.shader = shader
        addNode(it)
    }
    private var shown: List<GridLine>? = null

    /** Draws [grid], or nothing where it is null. */
    fun show(grid: GridLines?) {
        isVisible = grid != null
        if (grid == null) return
        shader.bindUniformFloat3(GRID_CENTRE).set(grid.centre.toVec3f())
        shader.bindUniformFloat1(GRID_REACH).set(grid.reach.toFloat())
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
            listOf(line.from, line.to).forEach { end ->
                geometry.addIndex(
                    geometry.addVertex {
                        set(GridCorner.at, end.toVec3f())
                        set(GridCorner.colour, colour)
                    },
                )
            }
        }
    }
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
    private var members = membersOf(1)
    private var rows = 1
    private var ids: List<Int>? = null
    private var meshes: List<FaceMesh>? = null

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
        mark(layer.faces.map(scene::idOf), (scene.faces.size + 1 + STATE_ROW - 1) / STATE_ROW)
        fill(layer.faces.mapNotNull(scene::meshOf))
    }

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
        members.uploadLazy(BufferedImageData2d(marks, STATE_ROW, rows, TexFormat.R))
    }

    /** Writes the triangles of [given], unless they are the meshes written last. */
    private fun fill(given: List<FaceMesh>) {
        val written = meshes
        if (written != null && written.size == given.size && written.indices.all { written[it] === given[it] }) return
        meshes = given
        val geometry = faces.geometry
        geometry.clear()
        given.forEach { face ->
            val first = face.positions.map { place -> geometry.addVertex { set(HiddenCorner.position, place.toVec3f()) } }
            face.triangles.forEach { geometry.addIndex(first[it]) }
        }
    }

    /** Reads which face is seen where from [seen]. */
    fun read(seen: Texture2d) = shader.bindTexture2d(SEEN).set(seen)

    override fun doRelease() {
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
private class SeenFaces(model: KoolScene, private val shaderOf: (Mesh<*>) -> KslShader?) :
    OffscreenPass2d(model, AttachmentConfig.singleColorDefaultDepth(TexFormat.R_I32), Vec2i(1, 1), "seen faces") {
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

private fun KslShader.bind(states: FaceStates) {
    bindTexture2d(FACE_STATES).set(states.texture)
}

/** [mesh]'s faces' triangles, each corner with its face's number within the body. */
private fun facesOf(mesh: BodyMesh) = Mesh(FaceCorner, name = "faces").apply {
    mesh.faces.forEachIndexed { number, face ->
        val first = face.positions.indices.map { index ->
            geometry.addVertex {
                set(FaceCorner.position, face.positions[index].toVec3f())
                set(FaceCorner.normal, face.normals[index].toVec3f())
                set(FaceCorner.face, number.toFloat())
            }
        }
        face.triangles.forEach { geometry.addIndex(first[it]) }
    }
}

/**
 * [mesh]'s edges, each piece a quad, tinted by the faces it bounds; and the outlines of its curved faces, a quad between
 * each two neighbouring triangles of one face that turn, shown where one faces the eye and the other faces away.
 */
private fun edgesOf(mesh: BodyMesh) = Mesh(IndexedVertexList(LineCorner, primitiveType = PrimitiveType.LINES), name = "edges").apply {
    val numbers = mesh.faces.withIndex().associate { (number, face) -> face.face to number }
    // Each face's normal at each of its mesh's places, which its edges' points are among.
    val normals = mesh.faces.map { face -> face.positions.indices.associate { face.positions[it] to face.normals[it] } }
    val facesOfEdge = mesh.faces.flatMap { face ->
        face.face.edges.map { it to numbers.getValue(face.face) }
    }.groupBy({ it.first }, { it.second })
    val zero = Vec3f.ZERO
    mesh.edges.forEach { edge ->
        val bounded = facesOfEdge[edge.edge].orEmpty()
        val (a, b) = bounded.getOrElse(0) { -1 } to bounded.getOrElse(1) { -1 }
        fun normal(face: Int, at: Vec3) = normals.getOrNull(face)?.get(at)?.toVec3f() ?: zero
        edge.points.zipWithNext().forEach { (from, to) ->
            val piece = LinePiece(from.toVec3f(), to.toVec3f())
            // The faces' normals at the piece's start stand for the piece.
            line(piece, LineSides(a.toFloat(), b.toFloat(), normal(a, from), normal(b, from)), outline = false)
        }
    }
    mesh.faces.forEachIndexed { number, face ->
        val firstBySide = HashMap<Pair<Int, Int>, Vec3>()
        val triangles = face.triangles
        for (t in triangles.indices step CORNERS) {
            val corners = (0 until CORNERS).map { triangles[t + it] }
            val (p, q, r) = corners.map { face.positions[it] }
            val normal = ((q - p) cross (r - p)).takeIf { it.length > 0.0 }?.normalized() ?: continue
            for (which in 0 until CORNERS) {
                val (from, to) = corners[which] to corners[(which + 1) % CORNERS]
                val side = minOf(from, to) to maxOf(from, to)
                val other = firstBySide.remove(side)
                if (other == null) {
                    firstBySide[side] = normal
                } else if ((other dot normal) <= FLAT_TURN) {
                    val piece = LinePiece(face.positions[from].toVec3f(), face.positions[to].toVec3f())
                    line(piece, LineSides(number.toFloat(), -1f, other.toVec3f(), normal.toVec3f()), outline = true)
                }
            }
        }
    }
}

/** A piece of a line from [from] to [to]. */
private class LinePiece(val from: Vec3f, val to: Vec3f)

/** The numbers within the body of the faces either side of a line piece ([a], [b]; -1 for none), and their normals there. */
private class LineSides(val a: Float, val b: Float, val turnA: Vec3f, val turnB: Vec3f)

/** [piece] as one of the GPU's lines: its two ends. */
private fun Mesh<LineCorner>.line(piece: LinePiece, sides: LineSides, outline: Boolean) {
    listOf(piece.from, piece.to).forEach { end ->
        geometry.addIndex(
            geometry.addVertex {
                set(LineCorner.at, end)
                set(LineCorner.faceA, sides.a)
                set(LineCorner.faceB, sides.b)
                set(LineCorner.turnA, sides.turnA)
                set(LineCorner.turnB, sides.turnB)
                set(LineCorner.outline, if (outline) 1f else 0f)
            },
        )
    }
}
