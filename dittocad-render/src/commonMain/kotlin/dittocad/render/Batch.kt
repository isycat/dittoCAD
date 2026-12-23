package dittocad.render

import de.fabmax.kool.modules.ksl.KslComputeShader
import de.fabmax.kool.modules.ksl.KslShader
import de.fabmax.kool.pipeline.BufferUsage
import de.fabmax.kool.pipeline.GpuBuffer
import de.fabmax.kool.pipeline.GpuType
import de.fabmax.kool.pipeline.MipMapping
import de.fabmax.kool.pipeline.SamplerSettings
import de.fabmax.kool.pipeline.StorageBuffer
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
internal const val TRIANGLE_CORNERS = 3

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
 * A body a batch holds in its [slot], where its corners, triangles and lines lie in the batch's buffers ([range]), drawn
 * as [mesh] was while anything else holds that mesh: a mesh only the batch held would never be shown again, as no scene
 * could give it, and held so it kept the kernel's mesh, the buggy's every old mesh after an edit, as long as the batch
 * stood. Its [triangles] count still, shown or not.
 */
internal class HeldBody(mesh: BodyMesh, val slot: Int, val range: BodyRange) {
    private val weak = Weak(mesh)

    val mesh: BodyMesh? get() = weak.get()

    val triangles: Long = (range.indices / TRIANGLE_CORNERS).toLong()
}

/**
 * A body's mesh as batches hold it, and whether it is drawn under a placement that [reflects]: a reflection turns its
 * triangles round, and what leaves out back faces is fixed for a draw, so it is held only by a batch of its hand.
 */
internal class HandedMesh(val mesh: BodyMesh, val reflects: Boolean)

/** Where the bodies a batch holds lie in its buffers, a range each in place order, and how many lines each part holds. */
internal class BatchLayout(val meshes: List<BodyMesh>, val ranges: List<BodyRange>, val parts: IntArray) {
    val vertices: Int = ranges.sumOf { it.vertices }
    val indices: Int = ranges.sumOf { it.indices }
}

/** The triangles of [mesh]. */
internal fun trianglesOf(mesh: BodyMesh): Int = mesh.faces.sumOf { it.triangles.size / TRIANGLE_CORNERS }

/** The bytes [count] values of [floats] floats each take. */
private fun bytesOf(count: Int, floats: Int): Long = count.toLong() * floats * Float.SIZE_BYTES

/**
 * Bodies drawn together: their faces' triangles in one mesh and their lines in a list or a few, each corner and line
 * with its body's place among them, so the whole batch is two draws however many bodies it holds. Its bodies have the
 * slots from [base] on, one each in order, which its draws add the place to. Its corners, indices and lines are in GPU
 * buffers alone: uploaded from the [run] it is made of, let go once the GPU holds it, or, made of other batches,
 * written there by copies on the GPU ([BatchJoins]). A body that leaves it is left out by its slot ([Slots.hide]) until
 * the batch is made again. Its bodies are all drawn under placements that [reflect][reflects], or none is.
 */
internal class Batch(layout: BatchLayout, val base: Int, culling: LineCulling?, run: BatchRun?, val reflects: Boolean) : Node("batch") {
    /** The slot of each body the batch holds, and the mesh it was given for it. */
    val held: List<HeldBody> = layout.meshes.mapIndexed { place, mesh -> HeldBody(mesh, base + place, layout.ranges[place]) }

    private val first = MeshInstanceList(BatchInstance, 1).apply { addInstance { set(BatchInstance.base, base.toFloat()) } }

    /** The corners and indices, a corner [FACE_FLOATS] floats as [FaceCorner] has them. */
    val vertices = GpuBuffer(GpuType.Float1, BufferUsage.makeUsage(storage = true, vertex = true), maxOf(1, layout.vertices * FACE_FLOATS))
    val indices = GpuBuffer(GpuType.Int1, BufferUsage.makeUsage(storage = true, index = true), maxOf(1, layout.indices))

    init {
        run?.let {
            vertices.uploadData = it.faces.vertexData.buffer
            indices.uploadData = it.faces.indices
        }
    }

    private val list = IndexedVertexList(FaceCorner).apply {
        drawFrom(IndexedVertexList.GpuSource(vertices, this@Batch.indices), layout.vertices, layout.indices)
    }

    val faces = Mesh(list, first, name = "batch faces").also { mesh ->
        mesh.isFrustumChecked = false
        addNode(mesh)
    }

    /**
     * The faded layer's draws of the same faces, from the same buffers: its depth, then its faces blended where that
     * depth is. Shown only while a face is in the layer ([fading]).
     */
    val fadedDepth = layerDraw(Mesh(list, first, name = "batch faded depth"))
    val fadedFaces = layerDraw(Mesh(list, first, name = "batch faded faces"))

    /** The batch's lines, a part each list of them: each culled by its own culler, and drawn by its own draw. */
    private val parts = layout.parts.mapIndexed { index, count ->
        LinePart(count, run?.lines?.get(index), culling?.takeIf { count <= MOST_LINES }, base)
    }.onEach { addNode(it.edges) }

    /**
     * Whether the batch can be copied into another on the GPU: every part of its lines in storage, and its corners and
     * indices each within what one storage buffer binds.
     */
    val joinable: Boolean = parts.all { it.data != null } &&
        bytesOf(layout.vertices, FACE_FLOATS) <= STORAGE_BINDING_BYTES && bytesOf(layout.indices, 1) <= STORAGE_BINDING_BYTES

    /** The storage of part [part]'s lines: null where they are drawn as instances. */
    fun linesOf(part: Int): GpuBuffer? = parts[part].data

    /** What marks the lines kept, each culled part's. */
    val marks: List<KslComputeShader> = parts.mapNotNull { it.culler?.mark }

    /** How many parts of the batch's lines are culled. */
    val culled: Int = parts.count { it.culler != null }

    /** How many lines the batch holds. */
    val lineCount: Int = parts.sumOf { it.count }

    /** How many lines the frame drawn last drew, as each culled part counted them; every line of a part not culled. */
    suspend fun linesDrawn(): Int {
        var drawn = 0
        for (part in parts.toList()) drawn += part.culler?.drawn() ?: part.count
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

    /**
     * Stops culling the batch's lines: it is drawn no more, but kept till the copies from it have run. Its cullers bound
     * the slots as they were, which a texture of more rows may replace before then.
     */
    fun stopCulling() = parts.forEach { it.stopCulling() }

    override fun doRelease() {
        parts.forEach { it.release() }
        vertices.release()
        indices.release()
        super.doRelease()
    }

    companion object {
        /** A batch of [run]'s meshes, uploaded from it, its bodies' slots from [base] on, drawn under placements that [reflects] or not. */
        fun of(run: BatchRun, base: Int, culling: LineCulling?, reflects: Boolean = false): Batch =
            Batch(BatchLayout(run.meshes, run.ranges, run.lines.map { it.numInstances }.toIntArray()), base, culling, run, reflects)
    }
}

/**
 * A part of a batch's lines, [count] of them: in storage, culled by [culler] each frame and only those kept drawn, or,
 * where there is none, every line of [given] drawn as an instance. Uploaded from [given], its run's, where it is made of
 * one; else written by copies on the GPU. Its draw holds its own values ([BatchEdges]): its batch's first slot, and the
 * culler's storage.
 */
private class LinePart(val count: Int, given: MeshInstanceList<LineCorner>?, culling: LineCulling?, base: Int) {
    /** The lines in storage, [LINE_FLOATS] floats each, where they are culled. */
    val data: GpuBuffer? = culling?.let {
        StorageBuffer(GpuType.Float1, maxOf(1, count * LINE_FLOATS)).also { buffer ->
            given?.takeIf { count > 0 }?.let {
                buffer.uploadData =
                    it.instanceData.buffer
            }
        }
    }

    val culler: LineCuller? = data?.let { culling?.cullerFor(it, count, base) }

    // Drawn as instances, the lines are let go once the GPU holds them, as the run's faces are.
    private val instances: MeshInstanceList<LineCorner>? = if (data != null) null else checkNotNull(given).also { it.letsGoOnUpload = true }

    val edges = draw(base)

    /** The same lines, of the faded layer: the same strip, lines and culling, drawn again. */
    val faded = draw(base)

    private fun draw(base: Int) = BatchEdges(stripOfFour(), instances, base, culler?.data, culler?.visible).also { mesh ->
        mesh.isFrustumChecked = false
        mesh.indirectArgs = culler?.args
    }

    private fun stripOfFour() = IndexedVertexList(LineQuad).apply {
        for (corner in 0 until STRIP_CORNERS) addVertex { set(LineQuad.side, STRIP_SIDES[corner]) }
        for (corner in STRIP_TRIANGLES) addIndex(corner)
    }

    private var culling = culler != null

    /** Takes the culler's work out of the pass, once. */
    fun stopCulling() {
        if (culling) culler?.release()
        culling = false
    }

    fun release() {
        stopCulling()
        data?.release()
    }
}

/**
 * The batches a view's bodies are drawn in, and each body's slot. A scene is given its bodies' meshes in order: each
 * takes the slot of a body of the same mesh and hand already held, so turning, moving or editing the model keeps what is
 * held; the meshes none holds are made into a new batch of each hand. Batches left with nothing shown are released, and
 * the batches are made into one of each hand where there are many or most of what they hold has left: copied into it on
 * the GPU ([joins]), only the bodies of a batch that cannot be copied so worked out again.
 */
internal class Batches(
    private val parent: Node,
    private val packs: BodyPacks,
    private val culling: LineCulling?,
    private val joins: BatchJoins?,
    private val made: (Batch) -> Unit,
) {
    private val all = mutableListOf<Batch>()

    /** Runs of slots no batch has, free for a batch of as many bodies or fewer: each from its first, as many, in order. */
    private val free = mutableListOf<Pair<Int, Int>>()
    private var next = 0

    /** How many body meshes have been built into batches from their runs since this was made. */
    var uploads = 0
        private set

    /** The batches' faces meshes, which the seen-faces pass draws, and whether each is of bodies drawn reflected. */
    private var faces: Map<Mesh<*>, Boolean> = emptyMap()

    /** Whether [mesh], a batch's faces, is of bodies drawn under placements that reflect; null where it is no batch's faces. */
    fun reflects(mesh: Mesh<*>): Boolean? = faces[mesh]

    /** The highest slot taken so far. */
    val slotsUsed: Int get() = next

    /**
     * Slots for [meshes], a body's each in order, and the slots no body has now, whose batches must leave them out.
     */
    fun hold(meshes: List<HandedMesh>): Pair<IntArray, List<Int>> {
        val plan = planFor(meshes)
        val slots = plan.slots
        if (plan.remake) {
            join(meshes, slots, plan.fresh)
        } else if (plan.fresh.isNotEmpty()) {
            val made = made(plan.fresh.map { meshes[it] })
            plan.fresh.forEachIndexed { place, index -> slots[index] = made[place] }
        }
        val taken = slots.toHashSet()
        // A batch none of whose bodies shows any more goes, and its slots are free again.
        all.filter { batch -> batch.held.none { it.slot in taken } }.forEach(::remove)
        return slots to unusedBy(taken)
    }

    /** Lets go of the batches copied from in a frame drawn since: called as each frame is set up, before it is drawn. */
    fun settle() = joins?.settle()

    private fun unusedBy(taken: Set<Int>) = all.flatMap { batch -> batch.held.map { it.slot }.filter { it !in taken } }

    /**
     * The meshes holding [meshes] would work out into new batches on the calling thread: those no batch holds, and
     * where the batches would be made into one, those of batches that cannot be copied on the GPU. Found as [hold]
     * finds them, and nothing changed: what to work out aside before it is held.
     */
    fun toJoin(meshes: List<HandedMesh>): List<BodyMesh> {
        val plan = planFor(meshes)
        if (!plan.remake) return plan.fresh.map { meshes[it].mesh }
        val taken = plan.slots.toHashSet()
        val again = all.filterNot {
            joins != null && it.joinable
        }.flatMap { batch -> batch.held.filter { it.slot in taken } }.map { it.slot }.toSet()
        return meshes.filterIndexed { index, _ -> plan.slots[index] < 0 || plan.slots[index] in again }.map { it.mesh }
    }

    /** Of [meshes], the slots of those held already, the indices of the rest, and whether the batches are made into one. */
    private class Plan(val slots: IntArray, val fresh: List<Int>, val remake: Boolean)

    private fun planFor(meshes: List<HandedMesh>): Plan {
        val spare = HashMap<Pair<BodyMesh, Boolean>, ArrayDeque<Int>>()
        all.forEach { batch ->
            batch.held.forEach { body -> body.mesh?.let { spare.getOrPut(it to batch.reflects) { ArrayDeque() }.addLast(body.slot) } }
        }
        val slots = IntArray(meshes.size) { -1 }
        val fresh = ArrayList<Int>()
        meshes.forEachIndexed { index, held ->
            val slot = spare[held.mesh to held.reflects]?.removeFirstOrNull()
            if (slot != null) slots[index] = slot else fresh += index
        }
        val taken = slots.toHashSet()
        val kept = all.filter { batch -> batch.held.any { it.slot in taken } }
        // A new batch of each hand among the fresh.
        val count = kept.size + fresh.map { meshes[it].reflects }.distinct().size
        // The new batches' bodies all show.
        val shown = shownTriangles(kept, taken) + fresh.sumOf { trianglesOf(meshes[it].mesh).toLong() }
        return Plan(slots, fresh, count > MOST_BATCHES || unshownTriangles(kept, taken) > shown)
    }

    /**
     * Makes the batches into as few as hold [meshes]: the bodies shown of each batch that can be copied on the GPU are
     * copied into new batches there, each as big as one storage buffer binds; the rest, and the [fresh] meshes no batch
     * holds, are worked out into new batches. Writes each mesh's slot into [slots], where it held its old one.
     */
    private fun join(meshes: List<HandedMesh>, slots: IntArray, fresh: List<Int>) {
        val indexOf = HashMap<Int, Int>().also { at -> slots.forEachIndexed { index, slot -> if (slot >= 0) at[slot] = index } }
        val (copied, again) = all.partition { joins != null && it.joinable }
        val worked = fresh + again.flatMap { batch -> batch.held.mapNotNull { indexOf[it.slot] } }
        val old = all.toList()
        // Each hand's bodies copied into batches of that hand alone.
        val copies = if (joins == null) {
            emptyList()
        } else {
            copied.groupBy { it.reflects }.flatMap { (reflects, batches) ->
                val moved = batches.flatMap { batch -> batch.held.filter { it.slot in indexOf }.map { batch to it } }
                copyInto(moved, slots, indexOf, joins, reflects)
            }
        }
        val moved = copied.sumOf { batch -> batch.held.count { it.slot in indexOf } }
        if (worked.isNotEmpty()) {
            val made = made(worked.map { meshes[it] })
            worked.forEachIndexed { place, index -> slots[index] = made[place] }
        }
        old.forEach { batch -> if (batch in copied) leave(batch) else remove(batch) }
        joins?.start(copies, copied, moved)
    }

    /** Copies [moved], the bodies shown of batches copied on the GPU, into new batches, as few as bind them; their slots into [slots]. */
    private fun copyInto(
        moved: List<Pair<Batch, HeldBody>>,
        slots: IntArray,
        indexOf: Map<Int, Int>,
        joins: BatchJoins,
        reflects: Boolean,
    ): List<BatchJoins.Copy> {
        val copies = ArrayList<BatchJoins.Copy>()
        var start = 0
        while (start < moved.size) {
            var end = start
            var vertices = 0
            var indices = 0
            while (end < moved.size) {
                val range = moved[end].second.range
                val fits = bytesOf(vertices + range.vertices, FACE_FLOATS) <= STORAGE_BINDING_BYTES &&
                    bytesOf(indices + range.indices, 1) <= STORAGE_BINDING_BYTES
                if (end > start && !fits) break
                vertices += range.vertices
                indices += range.indices
                end++
            }
            copies += copyGroup(moved.subList(start, end), slots, indexOf, joins, reflects)
            start = end
        }
        return copies
    }

    /** One new batch of [group], copied on the GPU from the batches they are in. */
    private fun copyGroup(
        group: List<Pair<Batch, HeldBody>>,
        slots: IntArray,
        indexOf: Map<Int, Int>,
        joins: BatchJoins,
        reflects: Boolean,
    ): List<BatchJoins.Copy> {
        val most = minOf(packs.mostLines, MOST_LINES)
        var vertexAt = 0
        var indexAt = 0
        val parts = mutableListOf(0)
        val ranges = group.map { (_, body) ->
            val range = body.range
            if (parts.last() > 0 && parts.last() + range.lines > most) parts += 0
            BodyRange(FaceRange(vertexAt, range.vertices, indexAt, range.indices), parts.lastIndex, parts.last(), range.lines).also {
                vertexAt += range.vertices
                indexAt += range.indices
                parts[parts.lastIndex] = parts.last() + range.lines
            }
        }
        val meshes = group.map { (_, body) -> checkNotNull(body.mesh) { "a body shown keeps its mesh" } }
        val batch = Batch(BatchLayout(meshes, ranges, parts.toIntArray()), take(group.size), culling, run = null, reflects)
        val copies = group.indices.groupBy { group[it].first }.flatMap { (from, places) ->
            fun moved(place: Int) = group[place].second
            val vertices = places.map {
                CopiedRange(
                    moved(it).range.vertexStart,
                    ranges[it].vertexStart,
                    ranges[it].vertices,
                    it - (moved(it).slot - from.base),
                )
            }
            val indices = places.map {
                CopiedRange(
                    moved(it).range.indexStart,
                    ranges[it].indexStart,
                    ranges[it].indices,
                    ranges[it].vertexStart - moved(it).range.vertexStart,
                )
            }
            val lines = places.groupBy { moved(it).range.part to ranges[it].part }.mapNotNull { (parts, inPart) ->
                val (fromPart, toPart) = parts
                joins.floats(
                    checkNotNull(from.linesOf(fromPart)),
                    checkNotNull(batch.linesOf(toPart)),
                    inPart.map {
                        CopiedRange(
                            moved(it).range.lineStart,
                            ranges[it].lineStart,
                            ranges[it].lines,
                            it - (moved(it).slot - from.base),
                        )
                    },
                    LINE_FLOATS,
                    LINE_PLACE_AT,
                )
            }
            listOfNotNull(
                joins.floats(from.vertices, batch.vertices, vertices, FACE_FLOATS, FACE_PLACE_AT),
                joins.indices(from.indices, batch.indices, indices),
            ) + lines
        }
        group.forEachIndexed { place, (_, body) -> indexOf[body.slot]?.let { slots[it] = batch.base + place } }
        add(batch)
        return copies
    }

    /**
     * New batches of [meshes], of each hand among them: one of each run made ahead within that hand's
     * ([BodyPacks.runsWithin]), and one of the rest, worked out here. Each mesh's slot, in order.
     */
    private fun made(meshes: List<HandedMesh>): IntArray {
        val slots = IntArray(meshes.size) { -1 }
        for ((reflects, indices) in meshes.indices.groupBy { meshes[it].reflects }) {
            val handed = indices.map { meshes[it].mesh }
            val at = HashMap<BodyMesh, ArrayDeque<Int>>()
            indices.forEach { index -> at.getOrPut(meshes[index].mesh) { ArrayDeque() }.addLast(index) }
            for (run in packs.runsWithin(handed)) {
                val batch = Batch.of(run, take(run.meshes.size), culling, reflects)
                // A mesh of the run the scene no longer has is held unshown, its slot taken by no body.
                run.meshes.forEachIndexed { place, mesh -> at[mesh]?.removeFirstOrNull()?.let { slots[it] = batch.base + place } }
                add(batch)
            }
            val rest = indices.filter { slots[it] < 0 }
            if (rest.isNotEmpty()) {
                val batch = Batch.of(packs.runOf(rest.map { meshes[it].mesh }), take(rest.size), culling, reflects)
                rest.forEachIndexed { place, index -> slots[index] = batch.base + place }
                add(batch)
            }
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
        if (length > count) free.add(fits, first + count to length - count)
        return first
    }

    /** Frees [count] slots from [first]: made one with the free runs either side, and given back to the end where they reach it. */
    private fun give(first: Int, count: Int) {
        if (count == 0) return
        val at = free.indexOfFirst { it.first > first }.let { if (it < 0) free.size else it }
        free.add(at, first to count)
        // Joined with the run after, then with the run before.
        if (at + 1 < free.size && free[at].first + free[at].second == free[at + 1].first) {
            free[at] = free[at].first to free[at].second + free.removeAt(at + 1).second
        }
        if (at > 0 && free[at - 1].first + free[at - 1].second == free[at].first) {
            free[at - 1] = free[at - 1].first to free[at - 1].second + free.removeAt(at).second
        }
        val last = free.last()
        if (last.first + last.second == next) {
            next = last.first
            free.removeAt(free.lastIndex)
        }
    }

    private fun add(batch: Batch) {
        all += batch
        parent.addNode(batch)
        made(batch)
        faces = all.associate { it.faces to it.reflects }
    }

    /** Takes [batch] out of what is drawn and culled, and frees its slots: released now, or once copied from ([BatchJoins.settle]). */
    private fun leave(batch: Batch) {
        all -= batch
        parent.removeNode(batch)
        batch.stopCulling()
        give(batch.base, batch.held.size)
        faces = all.associate { it.faces to it.reflects }
    }

    private fun remove(batch: Batch) {
        leave(batch)
        batch.release()
    }

    /** Every batch, for setting what they draw with. */
    fun forEach(block: (Batch) -> Unit) = all.forEach(block)

    /** The batches as they are now. */
    val each: List<Batch> get() = all

    fun release() {
        all.toList().forEach(::remove)
        joins?.release()
    }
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
