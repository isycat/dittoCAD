package dittocad.render

import de.fabmax.kool.modules.ksl.KslComputeShader
import de.fabmax.kool.modules.ksl.KslShader
import de.fabmax.kool.pipeline.MipMapping
import de.fabmax.kool.pipeline.SamplerSettings
import de.fabmax.kool.pipeline.TexFormat
import de.fabmax.kool.pipeline.Texture2d
import de.fabmax.kool.scene.Mesh
import de.fabmax.kool.scene.MeshInstanceList
import de.fabmax.kool.scene.Node
import de.fabmax.kool.scene.geometry.IndexedVertexList
import de.fabmax.kool.util.Float32Buffer
import dittocad.kernel.math.Transform
import dittocad.kernel.mesh.BodyMesh
import dittocad.viewport.Weak

/** Floats a texel holds. */
private const val TEXEL_FLOATS = 4

/** A slot's texels: the three rows of its placement's matrix, then its own values (first face id, drawn or not). */
private const val ROW_Y = 1
private const val ROW_Z = 2
private const val OWN = 3

/** The fourth of a texel's floats. */
private const val LAST_FLOAT = 3

/** Batches beyond this many are made into one: each costs two draws a frame. */
private const val MOST_BATCHES = 8

/** Corners of a triangle. */
private const val TRIANGLE_CORNERS = 3

/**
 * Each slot's placement and own values on the GPU ([SLOTS]): the rows of its placement's matrix, the id of its body's
 * first face, and whether its batch draws it. Moving a body writes its slot alone; the texture is given to the GPU once a
 * frame at most, and only where a slot changed.
 */
internal class Slots {
    var texture: Texture2d = textureOf(1)
        private set
    private var rows = 1
    private var values: Float32Buffer = Float32Buffer(SLOT_ROW * TEXEL_FLOATS)
    private var changed = true

    /** How many times the slots have been given to the GPU since this was made. */
    var uploads = 0
        private set

    /** Makes room for slots up to [slot]; true where that took a new, larger texture. */
    fun room(slot: Int): Boolean {
        val needed = slot / SLOTS_PER_ROW + 1
        if (needed <= rows) return false
        val grown = Float32Buffer(SLOT_ROW * TEXEL_FLOATS * needed)
        for (i in 0 until SLOT_ROW * TEXEL_FLOATS * rows) grown[i] = values[i]
        values = grown
        rows = needed
        texture.release()
        texture = textureOf(rows)
        changed = true
        return true
    }

    /** Slot [slot] holds a body under [motion] (null: as it is), whose first face has id [first], drawn by its batch or not. */
    fun put(slot: Int, motion: Transform?, first: Int, shown: Boolean) {
        val at = slot * SLOT_TEXELS * TEXEL_FLOATS
        if (motion == null) {
            row(at, 1f, 0f, 0f, 0f)
            row(at + ROW_Y * TEXEL_FLOATS, 0f, 1f, 0f, 0f)
            row(at + ROW_Z * TEXEL_FLOATS, 0f, 0f, 1f, 0f)
        } else {
            val x = motion.row0
            val y = motion.row1
            val z = motion.row2
            val to = motion.translation
            row(at, x.x.toFloat(), x.y.toFloat(), x.z.toFloat(), to.x.toFloat())
            row(at + ROW_Y * TEXEL_FLOATS, y.x.toFloat(), y.y.toFloat(), y.z.toFloat(), to.y.toFloat())
            row(at + ROW_Z * TEXEL_FLOATS, z.x.toFloat(), z.y.toFloat(), z.z.toFloat(), to.z.toFloat())
        }
        row(at + OWN * TEXEL_FLOATS, first.toFloat(), if (shown) 1f else 0f, 0f, 0f)
    }

    /** Slot [slot]'s batch draws nothing of it. */
    fun hide(slot: Int) {
        val at = (slot * SLOT_TEXELS + OWN) * TEXEL_FLOATS + 1
        changed = changed || values[at] != 0f
        values[at] = 0f
    }

    private fun row(at: Int, a: Float, b: Float, c: Float, d: Float) {
        put(at, a)
        put(at + 1, b)
        put(at + 2, c)
        put(at + LAST_FLOAT, d)
    }

    private fun put(at: Int, value: Float) {
        changed = changed || values[at] != value
        values[at] = value
    }

    /** Gives the slots to the GPU, where one changed since they were last given. */
    fun upload() {
        if (!changed) return
        changed = false
        uploads++
        texture.uploadLazy(imageOf(values, SLOT_ROW, rows, TexFormat.RGBA_F32))
    }

    fun release() = texture.release()

    private companion object {
        fun textureOf(rows: Int) = Texture2d(
            TexFormat.RGBA_F32,
            MipMapping.Off,
            SamplerSettings().nearest(),
            "body slots $rows",
        ).apply { uploadLazy(imageOf(Float32Buffer(SLOT_ROW * TEXEL_FLOATS * rows), SLOT_ROW, rows, TexFormat.RGBA_F32)) }
    }
}

/**
 * A body a batch holds in its [slot], drawn as [mesh] was while anything else holds that mesh: a mesh only the batch
 * held would never be shown again, as no scene could give it, and held so it kept its pack and the kernel's mesh, the
 * buggy's every old mesh after an edit, as long as the batch stood. Its [triangles] count still, shown or not.
 */
internal class HeldBody(mesh: BodyMesh, val slot: Int) {
    private val weak = Weak(mesh)

    val mesh: BodyMesh? get() = weak.get()

    val triangles: Long = trianglesOf(mesh).toLong()
}

/**
 * Bodies drawn together: their faces' triangles in one mesh and their lines in a list or a few ([BatchRun]), each corner and line with its
 * body's place among them, so the whole batch is two draws however many bodies it holds. Its bodies have the slots from
 * [base] on, one each in order, which its draws add the place to. Built once, of a [run] joined anywhere; a body that
 * leaves it is left out by its slot ([Slots.hide]) until the batch is made again.
 */
internal class Batch(run: BatchRun, val base: Int, culling: LineCulling?) : Node("batch") {
    /** The slot of each body the batch holds, and the mesh it was given for it. */
    val held: List<HeldBody> = run.meshes.mapIndexed { place, mesh -> HeldBody(mesh, base + place) }

    private val first = MeshInstanceList(BatchInstance, 1).apply { addInstance { set(BatchInstance.base, base.toFloat()) } }

    // The run is the batch's own, joined for it and never changed after: once the GPU holds it, nothing reads it again
    // (a batch made again is joined anew from the packs), so it is let go rather than held twice.
    val faces = Mesh(run.faces.apply { letsGoOnUpload = true }, first, name = "batch faces").also { mesh ->
        mesh.isFrustumChecked = false
        addNode(mesh)
    }

    /**
     * The faded layer's draws of the same faces, from the same buffers: its depth, then its faces blended where that
     * depth is. Shown only while a face is in the layer ([fading]).
     */
    val fadedDepth = layerDraw(Mesh(run.faces, first, name = "batch faded depth"))
    val fadedFaces = layerDraw(Mesh(run.faces, first, name = "batch faded faces"))

    /** The batch's lines, a part a list of its run's: each culled by its own culler, and drawn by its own draw. */
    private val parts = run.lines.map { lines -> LinePart(lines, culling?.cullerFor(lines, base), base) }.onEach { addNode(it.edges) }

    /** What marks the lines kept, each culled part's. */
    val marks: List<KslComputeShader> = parts.mapNotNull { it.culler?.mark }

    /** How many parts of the batch's lines are culled. */
    val culled: Int = parts.count { it.culler != null }

    /** How many lines the batch holds. */
    val lineCount: Int = parts.sumOf { it.count }

    /** How many lines the frame drawn last drew, as each culled part counted them; every line of a part not culled. */
    suspend fun linesDrawn(): Int {
        var drawn = 0
        for (part in parts) drawn += part.culler?.drawn() ?: part.count
        return drawn
    }

    /** The batch's line draws, a part's each, which the view draws with the edges. */
    val edges: List<Mesh<*>> = parts.map { it.edges }

    /** The faded layer's draws of the same lines, a part's each, from the same buffers. */
    val fadedEdges: List<Mesh<*>> = parts.map { layerDraw(it.faded) }

    private fun <M : Mesh<*>> layerDraw(mesh: M): M = mesh.also {
        it.isFrustumChecked = false
        it.isVisible = false
        addNode(it)
    }

    /** Whether the faded layer's draws are drawn: only while a face is in it, so a frame without one draws no more. */
    var fading: Boolean = false
        set(value) {
            if (value == field) return
            field = value
            fadedDepth.isVisible = value
            fadedFaces.isVisible = value
            fadedEdges.forEach { it.isVisible = value }
        }

    /**
     * Draws the batch's faces and lines with [shaders]: the view's for every batch, each part's lines with those for
     * lines culled where they are, its own values bound to its draw ([BatchEdges]).
     */
    fun shade(shaders: BatchShaders) {
        faces.shader = shaders.faces
        fadedDepth.shader = shaders.fadedDepth
        fadedFaces.shader = shaders.fadedFaces
        parts.forEach {
            it.edges.shader = shaders.lines.of(it.culler != null)
            it.faded.shader = shaders.fadedLines.of(it.culler != null)
        }
    }

    override fun doRelease() {
        parts.forEach { it.culler?.release() }
        super.doRelease()
    }
}

/**
 * A part of a batch's lines: culled by [culler] each frame and only those kept drawn, or, where null, every line drawn
 * as an instance. Its draw holds its own values ([BatchEdges]): its batch's first slot, and the culler's storage.
 */
private class LinePart(lines: MeshInstanceList<LineCorner>, val culler: LineCuller?, base: Int) {
    val count = lines.numInstances

    init {
        // Drawn as instances, the lines are let go once the GPU holds them, as the batch's faces are; culled, they are
        // given to the GPU as the culler's storage and not held here at all.
        lines.letsGoOnUpload = true
    }

    val edges = draw(lines, base)

    /** The same lines, of the faded layer: the same strip, lines and culling, drawn again. */
    val faded = draw(lines, base)

    private fun draw(lines: MeshInstanceList<LineCorner>, base: Int) =
        BatchEdges(stripOfFour(), if (culler == null) lines else null, base, culler?.data, culler?.visible).also { mesh ->
            mesh.isFrustumChecked = false
            mesh.indirectArgs = culler?.args
        }

    private fun stripOfFour() = IndexedVertexList(LineQuad).apply {
        for (corner in 0 until STRIP_CORNERS) addVertex { set(LineQuad.side, STRIP_SIDES[corner]) }
        for (corner in STRIP_TRIANGLES) addIndex(corner)
    }
}

/** The triangles of [mesh]. */
internal fun trianglesOf(mesh: BodyMesh): Int = mesh.faces.sumOf { it.triangles.size / TRIANGLE_CORNERS }

/**
 * The batches a view's bodies are drawn in, and each body's slot. A scene is given its bodies' meshes in order: each
 * takes the slot of a body of the same mesh already held, so turning, moving or editing the model keeps what is held;
 * the meshes none holds are made into one new batch. Batches left with nothing shown are released, and the batches are
 * made into one where there are many or most of what they hold has left.
 */
internal class Batches(
    private val parent: Node,
    private val packs: BodyPacks,
    private val culling: LineCulling?,
    private val made: (Batch) -> Unit,
) {
    private val all = mutableListOf<Batch>()

    /** Runs of slots a batch left, free for a batch of as many bodies or fewer: each from its first, as many. */
    private val free = mutableListOf<Pair<Int, Int>>()
    private var next = 0

    /** How many body meshes have been built into batches since this was made. */
    var uploads = 0
        private set

    /** The batches' faces meshes, which the seen-faces pass draws. */
    var faces: Set<Mesh<*>> = emptySet()
        private set

    /** The highest slot taken so far. */
    val slotsUsed: Int get() = next

    /**
     * Slots for [meshes], a body's each in order, and the slots no body has now, whose batches must leave them out.
     */
    fun hold(meshes: List<BodyMesh>): Pair<IntArray, List<Int>> {
        val plan = planFor(meshes)
        if (plan.remake) return remake(meshes)
        val slots = plan.slots
        if (plan.fresh.isNotEmpty()) {
            val made = made(plan.fresh.map { meshes[it] })
            plan.fresh.forEachIndexed { place, index -> slots[index] = made[place] }
        }
        val taken = slots.toHashSet()
        // A batch none of whose bodies shows any more goes, and its slots are free again.
        all.filter { batch -> batch.held.none { it.slot in taken } }.forEach(::remove)
        return slots to unusedBy(taken)
    }

    private fun unusedBy(taken: Set<Int>) = all.flatMap { batch -> batch.held.map { it.slot }.filter { it !in taken } }

    /**
     * The meshes holding [meshes] would join into new batches: those no batch holds, or all of them where the batches
     * would be made again. Found as [hold] finds them, and nothing changed: what to join aside before it is held.
     */
    fun toJoin(meshes: List<BodyMesh>): List<BodyMesh> {
        val plan = planFor(meshes)
        return if (plan.remake) meshes else plan.fresh.map { meshes[it] }
    }

    /** Of [meshes], the slots of those held already, the indices of the rest, and whether every batch is made again. */
    private class Plan(val slots: IntArray, val fresh: List<Int>, val remake: Boolean)

    private fun planFor(meshes: List<BodyMesh>): Plan {
        val spare = HashMap<BodyMesh, ArrayDeque<Int>>()
        all.forEach { batch -> batch.held.forEach { body -> body.mesh?.let { spare.getOrPut(it) { ArrayDeque() }.addLast(body.slot) } } }
        val slots = IntArray(meshes.size) { -1 }
        val fresh = ArrayList<Int>()
        meshes.forEachIndexed { index, mesh ->
            val slot = spare[mesh]?.removeFirstOrNull()
            if (slot != null) slots[index] = slot else fresh += index
        }
        val taken = slots.toHashSet()
        val kept = all.filter { batch -> batch.held.any { it.slot in taken } }
        val count = kept.size + if (fresh.isEmpty()) 0 else 1
        // The new batch's bodies all show.
        val shown = shownTriangles(kept, taken) + fresh.sumOf { trianglesOf(meshes[it]).toLong() }
        return Plan(slots, fresh, count > MOST_BATCHES || unshownTriangles(kept, taken) > shown)
    }

    /** Makes every batch into one holding [meshes] alone, a body's each in order. */
    private fun remake(meshes: List<BodyMesh>): Pair<IntArray, List<Int>> {
        all.toList().forEach(::remove)
        free.clear()
        next = 0
        val slots = if (meshes.isEmpty()) IntArray(0) else made(meshes)
        return slots to unusedBy(slots.toHashSet())
    }

    /**
     * New batches of [meshes]: one of each run joined ahead within them ([BodyPacks.runsWithin]), and one of the rest,
     * joined here. Each mesh's slot, in order.
     */
    private fun made(meshes: List<BodyMesh>): IntArray {
        val slots = IntArray(meshes.size) { -1 }
        val at = HashMap<BodyMesh, ArrayDeque<Int>>()
        meshes.forEachIndexed { index, mesh -> at.getOrPut(mesh) { ArrayDeque() }.addLast(index) }
        for (run in packs.runsWithin(meshes)) {
            val batch = Batch(run, take(run.meshes.size), culling)
            // A mesh of the run the scene no longer has is held unshown, its slot taken by no body.
            run.meshes.forEachIndexed { place, mesh -> at[mesh]?.removeFirstOrNull()?.let { slots[it] = batch.base + place } }
            add(batch)
        }
        val rest = meshes.indices.filter { slots[it] < 0 }
        if (rest.isNotEmpty()) {
            val batch = Batch(packs.runOf(rest.map { meshes[it] }), take(rest.size), culling)
            rest.forEachIndexed { place, index -> slots[index] = batch.base + place }
            add(batch)
        }
        uploads += meshes.size
        return slots
    }

    private fun shownTriangles(batches: List<Batch>, taken: Set<Int>): Long =
        batches.sumOf { batch -> batch.held.sumOf { if (it.slot in taken) it.triangles else 0L } }

    private fun unshownTriangles(batches: List<Batch>, taken: Set<Int>): Long =
        batches.sumOf { batch -> batch.held.sumOf { if (it.slot !in taken) it.triangles else 0L } }

    /** The first of [count] slots in a row for a new batch: where a batch left as many or more, else after every slot taken. */
    private fun take(count: Int): Int {
        val fits = free.indexOfFirst { it.second >= count }
        if (fits < 0) return next.also { next += count }
        val (first, length) = free.removeAt(fits)
        if (length > count) free += first + count to length - count
        return first
    }

    private fun add(batch: Batch) {
        all += batch
        parent.addNode(batch)
        made(batch)
        faces = all.map { it.faces }.toSet()
    }

    private fun remove(batch: Batch) {
        all -= batch
        parent.removeNode(batch)
        if (batch.held.isNotEmpty()) free += batch.base to batch.held.size
        batch.release()
        faces = all.map { it.faces }.toSet()
    }

    /** Every batch, for setting what they draw with. */
    fun forEach(block: (Batch) -> Unit) = all.forEach(block)

    /** The batches as they are now. */
    val each: List<Batch> get() = all

    fun release() = all.toList().forEach(::remove)
}

/** The shaders a batch's draws take, the same for every batch: the model's faces and lines, and the faded layer's. */
internal class BatchShaders(
    val faces: KslShader,
    val fadedDepth: KslShader,
    val fadedFaces: KslShader,
    val lines: LineShaders,
    val fadedLines: LineShaders,
)

/** The shaders a part of a batch's lines takes: [pulled] where its lines are culled, else [every]. */
internal class LineShaders(val every: KslShader, val pulled: KslShader) {
    fun of(culled: Boolean): KslShader = if (culled) pulled else every
}

/** Adds [pack]'s corners and triangles, copied in whole, with [slot]: their body's slot drawn alone, its place in a batch. */
internal fun IndexedVertexList<FaceCorner>.addPacked(pack: IndexedVertexList<FaceCorner>, slot: Int) {
    val base = numVertices
    checkBufferSize(pack.numVertices)
    vertexData.put(pack.vertexData)
    if (slot != 0) {
        val inSlot = slot.toFloat()
        for (vertex in base until numVertices) vertexData.set(vertex) { set(FaceCorner.slot, inSlot) }
    }
    checkIndexSize(pack.numIndices)
    for (index in 0 until pack.numIndices) addIndex(base + pack.indices[index])
    incrementModCount()
}

/** Adds [pack]'s lines, copied in whole, with [slot]: their body's slot drawn alone, its place in a batch. */
internal fun MeshInstanceList<LineCorner>.addPacked(pack: MeshInstanceList<LineCorner>, slot: Int) {
    val base = numInstances
    addInstances(pack.numInstances) { it.put(pack.instanceData) }
    if (slot != 0) {
        val inSlot = slot.toFloat()
        for (line in base until numInstances) instanceData.set(line) { set(LineCorner.slot, inSlot) }
    }
}
