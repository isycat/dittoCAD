package dittocad.render

import de.fabmax.kool.math.Vec3i
import de.fabmax.kool.modules.ksl.KslComputeShader
import de.fabmax.kool.modules.ksl.lang.KslComputeStage
import de.fabmax.kool.modules.ksl.lang.KslExprFloat1
import de.fabmax.kool.modules.ksl.lang.KslExprFloat3
import de.fabmax.kool.modules.ksl.lang.KslExprFloat4
import de.fabmax.kool.modules.ksl.lang.KslExprInt1
import de.fabmax.kool.modules.ksl.lang.KslFloat1
import de.fabmax.kool.modules.ksl.lang.KslFloat4
import de.fabmax.kool.modules.ksl.lang.KslInt1
import de.fabmax.kool.modules.ksl.lang.KslPrimitiveStorage
import de.fabmax.kool.modules.ksl.lang.KslPrimitiveStorageType
import de.fabmax.kool.modules.ksl.lang.KslScopeBuilder
import de.fabmax.kool.modules.ksl.lang.KslValueFloat3
import de.fabmax.kool.modules.ksl.lang.KslVertexStage
import de.fabmax.kool.modules.ksl.lang.const
import de.fabmax.kool.modules.ksl.lang.dot
import de.fabmax.kool.modules.ksl.lang.float1Var
import de.fabmax.kool.modules.ksl.lang.float3Value
import de.fabmax.kool.modules.ksl.lang.float3Var
import de.fabmax.kool.modules.ksl.lang.float4Value
import de.fabmax.kool.modules.ksl.lang.float4Var
import de.fabmax.kool.modules.ksl.lang.fori
import de.fabmax.kool.modules.ksl.lang.get
import de.fabmax.kool.modules.ksl.lang.gt
import de.fabmax.kool.modules.ksl.lang.`if`
import de.fabmax.kool.modules.ksl.lang.int1Var
import de.fabmax.kool.modules.ksl.lang.length
import de.fabmax.kool.modules.ksl.lang.lt
import de.fabmax.kool.modules.ksl.lang.max
import de.fabmax.kool.modules.ksl.lang.min
import de.fabmax.kool.modules.ksl.lang.minus
import de.fabmax.kool.modules.ksl.lang.mix
import de.fabmax.kool.modules.ksl.lang.plus
import de.fabmax.kool.modules.ksl.lang.plusAssign
import de.fabmax.kool.modules.ksl.lang.set
import de.fabmax.kool.modules.ksl.lang.step
import de.fabmax.kool.modules.ksl.lang.storage
import de.fabmax.kool.modules.ksl.lang.texture2d
import de.fabmax.kool.modules.ksl.lang.times
import de.fabmax.kool.modules.ksl.lang.toInt1
import de.fabmax.kool.modules.ksl.lang.uniformFloat1
import de.fabmax.kool.modules.ksl.lang.uniformFloat3
import de.fabmax.kool.modules.ksl.lang.uniformInt1
import de.fabmax.kool.modules.ksl.lang.w
import de.fabmax.kool.modules.ksl.lang.x
import de.fabmax.kool.modules.ksl.lang.xyz
import de.fabmax.kool.modules.ksl.lang.y
import de.fabmax.kool.modules.ksl.lang.z
import de.fabmax.kool.pipeline.BufferUsage
import de.fabmax.kool.pipeline.ComputePass
import de.fabmax.kool.pipeline.GpuBuffer
import de.fabmax.kool.pipeline.GpuType
import de.fabmax.kool.pipeline.StorageBuffer
import de.fabmax.kool.util.Int32Buffer

/** A batch's lines on the GPU, [LINE_FLOATS] floats a line, as [LineCorner] has them. */
internal const val LINES = "sLines"

/** The lines a frame draws, by their index in [LINES], as the culling pass wrote them. */
internal const val VISIBLE = "sVisible"

/** The draw arguments of a batch's lines: index count, instance count (as the culling pass counted), and three zeros. */
internal const val DRAW_ARGS = "sDrawArgs"

/** How many lines [LINES] holds, and how many invocations apart two rows of the culling pass's groups are. */
internal const val LINE_COUNT = "uLineCount"
internal const val CULL_STRIDE = "uCullStride"

/** Floats a line takes in [LINES], as [LineCorner] has them, and the floats of one of its points. */
internal val LINE_FLOATS: Int = LineCorner.structSize / Float.SIZE_BYTES
private const val POINT_FLOATS = 3

// Where in a line its two faces start, and its two normals' codes: after its two ends.
private const val FACES_AT = 2 * POINT_FLOATS
private const val TURNS_AT = FACES_AT + 2

/** Each line's mark: 1 where the frame may draw it. */
internal const val KEEP = "sKeep"

/** Lines a block takes, blocks a span: the counts are added up in these steps, each invocation a block or a span. */
internal const val BLOCK = 64
internal const val SPAN = 128

/** The marked lines a block holds, and where among those drawn its first goes; the same for spans. */
internal const val BLOCK_COUNT = "sBlockCount"
internal const val BLOCK_START = "sBlockStart"
internal const val SPAN_SUM = "sSpanSum"
internal const val SPAN_START = "sSpanStart"
internal const val BLOCKS = "uBlocks"
internal const val SPANS = "uSpans"

/** Invocations in a group of the culling pass, and the most groups a row of them may have. */
internal const val CULL_GROUP = 64
internal const val CULL_ROW = 65_535

/** Where in [DRAW_ARGS] the instance count is. */
private const val INSTANCE_COUNT = 1

/**
 * How near to zero a facing test counts as a tie, as a share of the eye's distance: the culling pass keeps such a line,
 * so whatever the vertex shader's own sums say, every line it would draw is among those kept.
 */
private const val TIE = 1e-4f

/**
 * How far a face must turn away from the eye, as the cosine of its normal with the sight line, for an edge it bounds to
 * count as facing away by it ([behindOwnBody]): about 11.5 degrees, more than the turn between the normal at a curved
 * face's edge and that of the triangle beside it, which is what the screen shows.
 */
private const val EDGE_ON = 0.2f

/** A normal shorter than this, squared, is none: a line along the rim of one face has no second face. */
private const val KNOWN = 0.25f

/**
 * What a line says of itself, wherever it is read from, as [LineCorner]'s eleven floats: its two ends, its faces, its
 * normals there with its kind ([TurnCode]), and its body's slot.
 */
internal class LineData(
    val at: KslExprFloat3,
    val other: KslExprFloat3,
    faces: Pair<KslExprFloat1, KslExprFloat1>,
    turns: Pair<KslExprFloat3, KslExprFloat3>,
    val kind: KslExprFloat1,
    val slot: KslExprFloat1,
) {
    val faceA: KslExprFloat1 = faces.first
    val faceB: KslExprFloat1 = faces.second
    val turnA: KslExprFloat3 = turns.first
    val turnB: KslExprFloat3 = turns.second
}

/** A line from its floats as [LineCorner] has them: the normals and kind read from their codes. */
private fun KslScopeBuilder.lineData(
    at: KslExprFloat3,
    other: KslExprFloat3,
    faces: Pair<KslExprFloat1, KslExprFloat1>,
    turns: Pair<KslExprFloat1, KslExprFloat1>,
    slot: KslExprFloat1,
): LineData {
    val (turnA, turnB) = float1Var(turns.first) to float1Var(turns.second)
    return LineData(at, other, faces, normalOf(turnA) to normalOf(turnB), kindOf(turnA), slot)
}

/** The line of this instance, from its instance attributes. */
internal fun KslScopeBuilder.lineFromAttributes(stage: KslVertexStage): LineData = with(stage) {
    lineData(
        float3Var(instanceAttribFloat3(LineCorner.at.name)),
        float3Var(instanceAttribFloat3(LineCorner.other.name)),
        float1Var(instanceAttribFloat1(LineCorner.faceA.name)) to float1Var(instanceAttribFloat1(LineCorner.faceB.name)),
        instanceAttribFloat1(LineCorner.turnA.name) to instanceAttribFloat1(LineCorner.turnB.name),
        float1Var(instanceAttribFloat1(LineCorner.slot.name)),
    )
}

/** A batch's lines in storage, those the culling listed in [visible], and the batch's first slot ([BATCH_BASE]). */
internal class PulledLines(
    val lines: KslPrimitiveStorage<KslPrimitiveStorageType<KslFloat1>>,
    val visible: KslPrimitiveStorage<KslPrimitiveStorageType<KslInt1>>,
    val base: KslExprFloat1,
)

/** This instance's line: the one the culling listed at its place, pulled from the batch's storage; else its attributes. */
internal fun KslScopeBuilder.lineOf(stage: KslVertexStage, pulled: PulledLines?): LineData =
    if (pulled != null) lineAt(pulled.lines, pulled.visible[stage.inInstanceIndex.toInt1()], pulled.base) else lineFromAttributes(stage)

/** Line [index] of [lines], read from its [LINE_FLOATS]; its slot its place among the batch's bodies counted from [base]. */
internal fun KslScopeBuilder.lineAt(
    lines: KslPrimitiveStorage<KslPrimitiveStorageType<KslFloat1>>,
    index: KslExprInt1,
    base: KslExprFloat1,
): LineData {
    val first = int1Var(index * LINE_FLOATS.const)
    fun at(offset: Int) = float1Var(lines[first + offset.const])
    fun point(offset: Int) = float3Var(float3Value(at(offset), at(offset + 1), at(offset + 2)))
    return lineData(
        point(0),
        point(POINT_FLOATS),
        at(FACES_AT) to at(FACES_AT + 1),
        at(TURNS_AT) to at(TURNS_AT + 1),
        float1Var(at(LINE_FLOATS - 1) + base),
    )
}

/**
 * 1 where an edge lies behind its own body as the eye sees it from [fromAt] and [fromOther], the ways to the eye from its
 * two ends: both faces it bounds, their normals there [turnA] and [turnB], face away from the eye at both ends, each by
 * more than [EDGE_ON]; else 0, and 0 where either face is unknown. A body is a closed solid, so a sight line reaching
 * such an edge has gone into the body through a face nearer the eye: the edge is hidden by its own body, whatever the
 * depth buffer says. Drawn anyway, the far side's edges came through the near faces as the view zoomed out, once the
 * depth offset that keeps a face off its own edges was as deep as the body on the screen.
 */
internal fun KslScopeBuilder.behindOwnBody(
    turnA: KslExprFloat3,
    turnB: KslExprFloat3,
    fromAt: KslExprFloat3,
    fromOther: KslExprFloat3,
): KslExprFloat1 {
    fun away(turn: KslExprFloat3, from: KslExprFloat3): KslExprFloat1 = step(dot(turn, from), 0f.const - EDGE_ON.const * length(from))
    val known = float1Var(step(KNOWN.const, dot(turnA, turnA)) * step(KNOWN.const, dot(turnB, turnB)))
    return float1Var(known * away(turnA, fromAt) * away(turnB, fromAt) * away(turnA, fromOther) * away(turnB, fromOther))
}

/** 1 where two facing tests [a] and [b] may differ in sign, within [tie] of zero; else 0. */
private fun KslScopeBuilder.mayDiffer(a: KslExprFloat1, b: KslExprFloat1, tie: KslExprFloat1): KslExprFloat1 =
    step(min(a, b), tie) * step(0f.const - tie, max(a, b))

/** This invocation's number, its groups laid out in rows [stride] invocations apart. */
private fun KslComputeStage.invocation(stride: KslExprInt1): KslExprInt1 =
    inGlobalInvocationId.x.toInt1() + inGlobalInvocationId.y.toInt1() * stride

/**
 * Marks the lines of a batch a frame may draw: every edge (those between faces meeting smoothly only where the look
 * shows them), and every outline whose two triangles may face different ways from the eye at either end or its middle,
 * of a body the batch draws. [KEEP] holds 1 for each, 0 for the rest.
 */
internal fun lineMarkShader() = KslComputeShader("dittoCAD line marks", sharedBy = "dittoCAD line marks") {
    val lines = storage<KslFloat1>(LINES)
    val keep = storage<KslInt1>(KEEP)
    val slots = texture2d(SLOTS, isUnfilterable = true)
    val base = uniformFloat1(BATCH_BASE)
    val eye = uniformFloat3(EYE)
    val toEye = uniformFloat3(TO_EYE)
    val parallel = uniformFloat1(PARALLEL)
    val tangentShows = uniformFloat1(TANGENT_SHOWS)
    val count = uniformInt1(LINE_COUNT)
    val stride = uniformInt1(CULL_STRIDE)
    computeStage(CULL_GROUP) {
        main {
            val index = int1Var(invocation(stride))
            `if`(index lt count) {
                val line = lineAt(lines, index, base)
                val placement = slotPlacement(slots, line.slot)
                val model = placement.model
                val at = float3Var(float4Var(model * float4Value(line.at, 1f.const)).xyz)
                val other = float3Var(float4Var(model * float4Value(line.other, 1f.const)).xyz)
                val turnA = float3Var(float4Var(model * float4Value(line.turnA, 0f.const)).xyz)
                val turnB = float3Var(float4Var(model * float4Value(line.turnB, 0f.const)).xyz)
                val fromAt = float3Var(mix(eye - at, toEye, parallel))
                val fromOther = float3Var(mix(eye - other, toEye, parallel))
                val tie = float1Var(TIE.const * max(length(fromAt), length(fromOther)))
                val tangent = float1Var(step((TANGENT_EDGE - 0.5f).const, line.kind))
                val outline = float1Var(line.kind * (1f.const - tangent))
                // The line shader asks from the line's middle (lineShader); the ends are asked too, within the tie.
                val fromMiddle = float3Var(mix(eye - (at + other) * 0.5f.const, toEye, parallel))
                val turns = float1Var(
                    max(
                        max(
                            mayDiffer(dot(turnA, fromAt), dot(turnB, fromAt), tie),
                            mayDiffer(dot(turnA, fromOther), dot(turnB, fromOther), tie),
                        ),
                        mayDiffer(dot(turnA, fromMiddle), dot(turnB, fromMiddle), tie),
                    ),
                )
                val hidden = float1Var(behindOwnBody(turnA, turnB, fromAt, fromOther))
                val edge = float1Var((1f.const - tangent * (1f.const - step(0.001f.const, tangentShows))) * (1f.const - hidden))
                keep[index] = step(0.5f.const, placement.shown * mix(edge, turns, outline)).toInt1()
            }
        }
    }
}

/** Counts the lines marked in each block of [BLOCK] lines into [BLOCK_COUNT]. */
internal fun lineBlockShader() = KslComputeShader("dittoCAD line blocks", sharedBy = "dittoCAD line blocks") {
    val keep = storage<KslInt1>(KEEP)
    val blockCount = storage<KslInt1>(BLOCK_COUNT)
    val count = uniformInt1(LINE_COUNT)
    val blocks = uniformInt1(BLOCKS)
    val stride = uniformInt1(CULL_STRIDE)
    computeStage(CULL_GROUP) {
        main {
            val block = int1Var(invocation(stride))
            `if`(block lt blocks) {
                val kept = int1Var(0.const)
                fori(block * BLOCK.const, min(count, (block + 1.const) * BLOCK.const)) { i -> kept += keep[i] }
                blockCount[block] = kept
            }
        }
    }
}

/** Adds up the counts of each span of [SPAN] blocks into [SPAN_SUM]. */
internal fun lineSpanShader() = KslComputeShader("dittoCAD line spans", sharedBy = "dittoCAD line spans") {
    val blockCount = storage<KslInt1>(BLOCK_COUNT)
    val spanSum = storage<KslInt1>(SPAN_SUM)
    val blocks = uniformInt1(BLOCKS)
    val spans = uniformInt1(SPANS)
    computeStage(CULL_GROUP) {
        main {
            val span = int1Var(inGlobalInvocationId.x.toInt1())
            `if`(span lt spans) {
                val sum = int1Var(0.const)
                fori(span * SPAN.const, min(blocks, (span + 1.const) * SPAN.const)) { b -> sum += blockCount[b] }
                spanSum[span] = sum
            }
        }
    }
}

/**
 * One invocation: where each span's lines start among those drawn ([SPAN_START]), and the draw's arguments: six indices
 * a line, as many instances as there are lines kept.
 */
internal fun lineScanShader() = KslComputeShader("dittoCAD line scan", sharedBy = "dittoCAD line scan") {
    val spanSum = storage<KslInt1>(SPAN_SUM)
    val spanStart = storage<KslInt1>(SPAN_START)
    val args = storage<KslInt1>(DRAW_ARGS)
    val spans = uniformInt1(SPANS)
    computeStage(1) {
        main {
            val running = int1Var(0.const)
            fori(0.const, spans) { s ->
                spanStart[s] = running
                running += spanSum[s]
            }
            args[0.const] = STRIP_TRIANGLES.size.const
            args[INSTANCE_COUNT.const] = running
            args[2.const] = 0.const
            args[3.const] = 0.const
            args[4.const] = 0.const
        }
    }
}

/** Where each block's lines start among those drawn ([BLOCK_START]), from where its span's do. */
internal fun lineOffsetShader() = KslComputeShader("dittoCAD line offsets", sharedBy = "dittoCAD line offsets") {
    val blockCount = storage<KslInt1>(BLOCK_COUNT)
    val spanStart = storage<KslInt1>(SPAN_START)
    val blockStart = storage<KslInt1>(BLOCK_START)
    val blocks = uniformInt1(BLOCKS)
    val spans = uniformInt1(SPANS)
    computeStage(CULL_GROUP) {
        main {
            val span = int1Var(inGlobalInvocationId.x.toInt1())
            `if`(span lt spans) {
                val running = int1Var(spanStart[span])
                fori(span * SPAN.const, min(blocks, (span + 1.const) * SPAN.const)) { b ->
                    blockStart[b] = running
                    running += blockCount[b]
                }
            }
        }
    }
}

/** Writes each block's marked lines' indices to [VISIBLE], from where the block's start: all in index order. */
internal fun lineWriteShader() = KslComputeShader("dittoCAD line writes", sharedBy = "dittoCAD line writes") {
    val keep = storage<KslInt1>(KEEP)
    val blockStart = storage<KslInt1>(BLOCK_START)
    val visible = storage<KslInt1>(VISIBLE)
    val count = uniformInt1(LINE_COUNT)
    val blocks = uniformInt1(BLOCKS)
    val stride = uniformInt1(CULL_STRIDE)
    computeStage(CULL_GROUP) {
        main {
            val block = int1Var(invocation(stride))
            `if`(block lt blocks) {
                val place = int1Var(blockStart[block])
                fori(block * BLOCK.const, min(count, (block + 1.const) * BLOCK.const)) { i ->
                    `if`(keep[i] gt 0.const) {
                        visible[place] = i
                        place += 1.const
                    }
                }
            }
        }
    }
}

/**
 * A view's culling of its batches' lines: one compute pass, run before the picture, with the tasks of each batch whose
 * lines it culls ([LineCuller]).
 */
internal class LineCulling(val pass: ComputePass) {
    /** A culler for [count] lines in [lines], a batch's whose first slot is [base]. */
    fun cullerFor(lines: GpuBuffer, count: Int, base: Int): LineCuller = LineCuller(this, lines, count, base)
}

/**
 * One batch's lines on the GPU as storage; the compute shaders that mark each frame the lines it may draw and list them,
 * in index order, with their count as the draw's arguments; and the line shader that draws those alone, pulling each by
 * the index listed.
 */
internal class LineCuller(private val culling: LineCulling, val data: GpuBuffer, val count: Int, base: Int) {
    private val blocks = (count + BLOCK - 1) / BLOCK
    private val spans = (blocks + SPAN - 1) / SPAN

    private val keep = storage(GpuType.Int1, count)
    private val blockCount = storage(GpuType.Int1, blocks)
    private val blockStart = storage(GpuType.Int1, blocks)
    private val spanSum = storage(GpuType.Int1, spans)
    private val spanStart = storage(GpuType.Int1, spans)

    /** The lines kept, by their index, which a draw pulls ([BatchEdges]). */
    val visible = storage(GpuType.Int1, count)
    val args = GpuBuffer(GpuType.Int1, BufferUsage.makeUsage(storage = true, indirect = true), DRAW_WORDS)

    /** The shader that marks the lines, which takes the frame's eye and the slots. */
    val mark = lineMarkShader().also {
        it.bindStorage(LINES, data)
        it.bindStorage(KEEP, keep)
        it.bindUniformInt1(LINE_COUNT).set(count)
        it.bindUniformFloat1(BATCH_BASE).set(base.toFloat())
    }

    // Run in this order in the pass: WebGPU makes each dispatch see what the ones before it wrote.
    private val tasks = listOf(
        task(mark, count),
        task(
            lineBlockShader().also {
                it.bindStorage(KEEP, keep)
                it.bindStorage(BLOCK_COUNT, blockCount)
                it.bindUniformInt1(LINE_COUNT).set(count)
                it.bindUniformInt1(BLOCKS).set(blocks)
            },
            blocks,
        ),
        task(
            lineSpanShader().also {
                it.bindStorage(BLOCK_COUNT, blockCount)
                it.bindStorage(SPAN_SUM, spanSum)
                it.bindUniformInt1(BLOCKS).set(blocks)
                it.bindUniformInt1(SPANS).set(spans)
            },
            spans,
            strided = false,
        ),
        task(
            lineScanShader().also {
                it.bindStorage(SPAN_SUM, spanSum)
                it.bindStorage(SPAN_START, spanStart)
                it.bindStorage(DRAW_ARGS, args)
                it.bindUniformInt1(SPANS).set(spans)
            },
            1,
            strided = false,
        ),
        task(
            lineOffsetShader().also {
                it.bindStorage(BLOCK_COUNT, blockCount)
                it.bindStorage(SPAN_START, spanStart)
                it.bindStorage(BLOCK_START, blockStart)
                it.bindUniformInt1(BLOCKS).set(blocks)
                it.bindUniformInt1(SPANS).set(spans)
            },
            spans,
            strided = false,
        ),
        task(
            lineWriteShader().also {
                it.bindStorage(KEEP, keep)
                it.bindStorage(BLOCK_START, blockStart)
                it.bindStorage(VISIBLE, visible)
                it.bindUniformInt1(LINE_COUNT).set(count)
                it.bindUniformInt1(BLOCKS).set(blocks)
            },
            blocks,
        ),
    )

    /**
     * Adds [shader] to the pass, run for [invocations]: in rows of no more groups than a dispatch takes, as far apart as
     * [strided] shaders are told; the others are run for few enough invocations to fit one row.
     */
    private fun task(shader: KslComputeShader, invocations: Int, strided: Boolean = true): ComputePass.Task {
        val groups = maxOf(1, (invocations + CULL_GROUP - 1) / CULL_GROUP)
        val across = groups.coerceAtMost(CULL_ROW)
        if (strided) shader.bindUniformInt1(CULL_STRIDE).set(across * CULL_GROUP)
        return culling.pass.addTask(shader, Vec3i(across, (groups + across - 1) / across, 1))
    }

    /**
     * How many lines the frame drawn last drew, as the culling counted them: read back from the GPU. None where no frame
     * has culled them yet, as lines made since the last one, or for a GPU come in the place of one that was lost, and none
     * where they are let go while they are read, as by a scene shown without them.
     */
    suspend fun drawn(): Int {
        if (args.gpuBuffer == null) return 0
        val read = Int32Buffer(DRAW_WORDS)
        try {
            args.downloadData(read)
        } catch (failed: IllegalStateException) {
            if (args.isReleased) return 0
            throw failed
        }
        return read[INSTANCE_COUNT]
    }

    fun release() {
        tasks.forEach { culling.pass.removeAndReleaseTask(it) }
        // The lines themselves are their batch's, released with it.
        listOf(keep, blockCount, blockStart, spanSum, spanStart, visible, args).forEach { it.release() }
    }

    private companion object {
        const val DRAW_WORDS = 5

        /** A storage buffer of [size] values, one at least. */
        fun storage(type: GpuType, size: Int) = StorageBuffer(type, maxOf(1, size))
    }
}
