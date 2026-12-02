package dittocad.render

import de.fabmax.kool.math.Vec3i
import de.fabmax.kool.modules.ksl.KslComputeShader
import de.fabmax.kool.modules.ksl.lang.KslComputeStage
import de.fabmax.kool.modules.ksl.lang.KslExprInt1
import de.fabmax.kool.modules.ksl.lang.KslFloat1
import de.fabmax.kool.modules.ksl.lang.KslInt1
import de.fabmax.kool.modules.ksl.lang.KslPrimitiveStorage
import de.fabmax.kool.modules.ksl.lang.KslPrimitiveStorageType
import de.fabmax.kool.modules.ksl.lang.KslScopeBuilder
import de.fabmax.kool.modules.ksl.lang.const
import de.fabmax.kool.modules.ksl.lang.div
import de.fabmax.kool.modules.ksl.lang.eq
import de.fabmax.kool.modules.ksl.lang.float1Var
import de.fabmax.kool.modules.ksl.lang.fori
import de.fabmax.kool.modules.ksl.lang.get
import de.fabmax.kool.modules.ksl.lang.`if`
import de.fabmax.kool.modules.ksl.lang.int1Var
import de.fabmax.kool.modules.ksl.lang.le
import de.fabmax.kool.modules.ksl.lang.lt
import de.fabmax.kool.modules.ksl.lang.minus
import de.fabmax.kool.modules.ksl.lang.plus
import de.fabmax.kool.modules.ksl.lang.plusAssign
import de.fabmax.kool.modules.ksl.lang.set
import de.fabmax.kool.modules.ksl.lang.storage
import de.fabmax.kool.modules.ksl.lang.times
import de.fabmax.kool.modules.ksl.lang.toFloat1
import de.fabmax.kool.modules.ksl.lang.toInt1
import de.fabmax.kool.modules.ksl.lang.uniformInt1
import de.fabmax.kool.modules.ksl.lang.x
import de.fabmax.kool.modules.ksl.lang.y
import de.fabmax.kool.pipeline.ComputePass
import de.fabmax.kool.pipeline.GpuBuffer
import de.fabmax.kool.pipeline.GpuType
import de.fabmax.kool.pipeline.StorageBuffer
import de.fabmax.kool.util.Int32Buffer

/** What a join copies from, writes into, and the ranges it copies, each four values: where in the copy, from, to, added. */
private const val JOIN_FROM = "sJoinFrom"
private const val JOIN_TO = "sJoinTo"
private const val JOIN_RANGES = "sJoinRanges"

/** How many records a copy writes, how many ranges it has, and how many halvings find a record's range among them. */
private const val JOIN_RECORDS = "uJoinRecords"
private const val JOIN_RANGE_COUNT = "uJoinRanges"
private const val JOIN_HALVINGS = "uJoinHalvings"

/** Floats a record takes, and which of them is its body's place, which the copy moves by the range's added value. */
private const val JOIN_WIDTH = "uJoinWidth"
private const val JOIN_PLACE_AT = "uJoinPlaceAt"

/** Values a range takes in [JOIN_RANGES], and where each is. */
private const val RANGE_VALUES = 4
private const val RANGE_FROM = 1
private const val RANGE_TO = 2
private const val RANGE_ADDED = 3

/** Floats a corner takes on the GPU, and which of them is its body's place in its batch; the same of a line. */
internal val FACE_FLOATS: Int = FaceCorner.structSize / Float.SIZE_BYTES
internal val FACE_PLACE_AT: Int = FaceCorner.slot.byteOffset / Float.SIZE_BYTES
internal val LINE_PLACE_AT: Int = LineCorner.slot.byteOffset / Float.SIZE_BYTES

/** This invocation's number, its groups laid out in rows [stride] invocations apart. */
private fun KslComputeStage.invocation(stride: KslExprInt1): KslExprInt1 =
    inGlobalInvocationId.x.toInt1() + inGlobalInvocationId.y.toInt1() * stride

/**
 * The range record [at] of a copy falls in: the last whose first is at or before it, found by halving the ranges as
 * many times as their count needs.
 */
private fun KslScopeBuilder.rangeOf(
    ranges: KslPrimitiveStorage<KslPrimitiveStorageType<KslInt1>>,
    count: KslExprInt1,
    halvings: KslExprInt1,
    at: KslExprInt1,
): KslExprInt1 {
    val low = int1Var(0.const)
    val high = int1Var(count)
    fori(0.const, halvings) {
        val middle = int1Var((low + high) / 2.const)
        `if`(ranges[middle * RANGE_VALUES.const] le at) { low set middle }.`else` { high set middle }
    }
    return low
}

/**
 * Copies records of floats from one batch's buffer into another's, each range its own run of records, and adds the
 * range's value to the float of each record that holds its body's place: a corner's or a line's place moves with its
 * body's place in the batch it is copied into.
 */
internal fun joinFloatsShader() = KslComputeShader("dittoCAD join floats", sharedBy = "dittoCAD join floats") {
    val from = storage<KslFloat1>(JOIN_FROM)
    val to = storage<KslFloat1>(JOIN_TO)
    val ranges = storage<KslInt1>(JOIN_RANGES)
    val records = uniformInt1(JOIN_RECORDS)
    val count = uniformInt1(JOIN_RANGE_COUNT)
    val halvings = uniformInt1(JOIN_HALVINGS)
    val width = uniformInt1(JOIN_WIDTH)
    val placeAt = uniformInt1(JOIN_PLACE_AT)
    val stride = uniformInt1(CULL_STRIDE)
    computeStage(CULL_GROUP) {
        main {
            val at = int1Var(invocation(stride))
            `if`(at lt records) {
                val range = int1Var(rangeOf(ranges, count, halvings, at) * RANGE_VALUES.const)
                val into = int1Var(at - ranges[range])
                val read = int1Var((ranges[range + RANGE_FROM.const] + into) * width)
                val write = int1Var((ranges[range + RANGE_TO.const] + into) * width)
                val added = float1Var(ranges[range + RANGE_ADDED.const].toFloat1())
                fori(0.const, width) { k ->
                    val value = float1Var(from[read + k])
                    `if`(k eq placeAt) { value += added }
                    to[write + k] = value
                }
            }
        }
    }
}

/** Copies indices from one batch's buffer into another's, each range adding its value: where its corners now start. */
internal fun joinIndicesShader() = KslComputeShader("dittoCAD join indices", sharedBy = "dittoCAD join indices") {
    val from = storage<KslInt1>(JOIN_FROM)
    val to = storage<KslInt1>(JOIN_TO)
    val ranges = storage<KslInt1>(JOIN_RANGES)
    val records = uniformInt1(JOIN_RECORDS)
    val count = uniformInt1(JOIN_RANGE_COUNT)
    val halvings = uniformInt1(JOIN_HALVINGS)
    val stride = uniformInt1(CULL_STRIDE)
    computeStage(CULL_GROUP) {
        main {
            val at = int1Var(invocation(stride))
            `if`(at lt records) {
                val range = int1Var(rangeOf(ranges, count, halvings, at) * RANGE_VALUES.const)
                val into = int1Var(at - ranges[range])
                to[ranges[range + RANGE_TO.const] + into] =
                    from[ranges[range + RANGE_FROM.const] + into] + ranges[range + RANGE_ADDED.const]
            }
        }
    }
}

/** A run of records a join copies: from [from] in the batch read to [to] in the batch written, [count] of them, each moved by [added]. */
internal class CopiedRange(val from: Int, val to: Int, val count: Int, val added: Int) {
    /** Whether [next] follows on from this range in both buffers, moved by the same value. */
    fun isFollowedBy(next: CopiedRange): Boolean = from + count == next.from && to + count == next.to && added == next.added
}

/** [ranges] with each range that follows on from the one before it, in both buffers and by the same value, made one with it. */
internal fun joined(ranges: List<CopiedRange>): List<CopiedRange> = ranges.filter { it.count > 0 }.fold(mutableListOf()) { all, range ->
    val last = all.lastOrNull()
    if (last != null && last.isFollowedBy(range)) {
        all[all.lastIndex] = CopiedRange(last.from, last.to, last.count + range.count, last.added)
    } else {
        all += range
    }
    all
}

/**
 * The batches made of others on the GPU: each such batch's corners, indices and lines are copied by compute shaders from
 * the batches it replaces, in a pass run before anything draws them, and nothing of them is worked out or held on the
 * CPU. The batches copied from are released once the frame that copied them was drawn ([settle]).
 */
internal class BatchJoins(val pass: ComputePass) {
    private class Pending(val tasks: List<ComputePass.Task>, val buffers: List<GpuBuffer>, val from: List<Batch>) {
        var copied = false
    }

    private val pending = mutableListOf<Pending>()

    /** How many records were copied on the GPU, and how many bodies, since this was made. */
    var recordsCopied = 0L
        private set
    var bodiesCopied = 0
        private set

    /** Copies records of [width] floats, the place at [placeAt], from [from] into [to] by [ranges]. */
    fun floats(from: GpuBuffer, to: GpuBuffer, ranges: List<CopiedRange>, width: Int, placeAt: Int): Copy? =
        copy(joinFloatsShader(), from, to, ranges) {
            it.bindUniformInt1(JOIN_WIDTH).set(width)
            it.bindUniformInt1(JOIN_PLACE_AT).set(placeAt)
        }

    /** Copies indices from [from] into [to] by [ranges]. */
    fun indices(from: GpuBuffer, to: GpuBuffer, ranges: List<CopiedRange>): Copy? = copy(joinIndicesShader(), from, to, ranges) {}

    /** One copy's task and the buffer of its ranges. */
    class Copy(val task: ComputePass.Task, val ranges: GpuBuffer)

    private fun copy(
        shader: KslComputeShader,
        from: GpuBuffer,
        to: GpuBuffer,
        given: List<CopiedRange>,
        bind: (KslComputeShader) -> Unit,
    ): Copy? {
        val ranges = joined(given)
        if (ranges.isEmpty()) return null
        var at = 0
        val values = Int32Buffer(ranges.size * RANGE_VALUES)
        ranges.forEach { range ->
            values.put(at).put(range.from).put(range.to).put(range.added)
            at += range.count
        }
        val buffer = StorageBuffer(GpuType.Int1, ranges.size * RANGE_VALUES).also { it.uploadData = values }
        shader.bindStorage(JOIN_FROM, from)
        shader.bindStorage(JOIN_TO, to)
        shader.bindStorage(JOIN_RANGES, buffer)
        shader.bindUniformInt1(JOIN_RECORDS).set(at)
        shader.bindUniformInt1(JOIN_RANGE_COUNT).set(ranges.size)
        shader.bindUniformInt1(JOIN_HALVINGS).set(halvingsFor(ranges.size))
        bind(shader)
        recordsCopied += at
        val groups = maxOf(1, (at + CULL_GROUP - 1) / CULL_GROUP)
        val across = groups.coerceAtMost(CULL_ROW)
        shader.bindUniformInt1(CULL_STRIDE).set(across * CULL_GROUP)
        return Copy(pass.addTask(shader, Vec3i(across, (groups + across - 1) / across, 1)), buffer)
    }

    /**
     * Has [copies] run once, in the next frame, and [from], the batches they copy from, released after it: they are no
     * longer drawn, and [bodies] bodies of them are now drawn from the batches copied into.
     */
    fun start(copies: List<Copy>, from: List<Batch>, bodies: Int) {
        bodiesCopied += bodies
        val join = Pending(copies.map { it.task }, copies.map { it.ranges }, from)
        val last = copies.lastOrNull()?.task
        if (last == null) join.copied = true else last.onAfterDispatch { join.copied = true }
        copies.forEach { copy -> copy.task.onAfterDispatch { copy.task.isEnabled = false } }
        pending += join
    }

    /** Lets go of the copies a frame drawn since has run, and of the batches they copied from. */
    fun settle() {
        if (pending.isEmpty()) return
        val done = pending.filter { it.copied }
        done.forEach { join ->
            join.tasks.forEach(pass::removeAndReleaseTask)
            join.buffers.forEach { it.release() }
            join.from.forEach { it.release() }
        }
        pending -= done.toSet()
    }

    /** Whether copies wait for a frame to run them. */
    val waiting: Boolean get() = pending.isNotEmpty()

    fun release() {
        pending.forEach { join ->
            join.tasks.forEach(pass::removeAndReleaseTask)
            join.buffers.forEach { it.release() }
            join.from.forEach { it.release() }
        }
        pending.clear()
    }

    private companion object {
        /** Halvings that narrow [count] ranges to one: the bits of the count, as each halving takes half of what is left. */
        fun halvingsFor(count: Int): Int = Int.SIZE_BITS - count.countLeadingZeroBits()
    }
}
