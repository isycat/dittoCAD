package dittocad.render

import de.fabmax.kool.modules.ksl.KslShaderListener
import de.fabmax.kool.modules.ksl.lang.KslFloat1
import de.fabmax.kool.modules.ksl.lang.KslProgram
import de.fabmax.kool.modules.ksl.lang.KslUniformBuffer
import de.fabmax.kool.modules.ksl.lang.KslUniformScalar
import de.fabmax.kool.pipeline.BindGroupData
import de.fabmax.kool.pipeline.BindGroupScope
import de.fabmax.kool.pipeline.DrawCommand
import de.fabmax.kool.pipeline.GpuBuffer
import de.fabmax.kool.pipeline.ShaderBase
import de.fabmax.kool.pipeline.StorageBufferLayout
import de.fabmax.kool.pipeline.UniformBufferLayout
import de.fabmax.kool.scene.Mesh
import de.fabmax.kool.scene.MeshInstanceList
import de.fabmax.kool.scene.geometry.IndexedVertexList
import de.fabmax.kool.util.setFloat1

/**
 * A part of a batch's lines as one draw: its batch's first slot, and, where its lines are culled, their storage and the
 * list of those kept ([lines], [visible]), bound for this draw alone, so one shader draws every batch's lines and a new
 * batch makes no shader. A shader a batch for its lines had the RC buggy's frames' thread build shaders inside frames
 * of up to 171 ms as batches were made (2026-11-26).
 */
internal class BatchEdges(
    geometry: IndexedVertexList<LineQuad>,
    instances: MeshInstanceList<LineCorner>?,
    val base: Int,
    val lines: GpuBuffer? = null,
    val visible: GpuBuffer? = null,
) : Mesh<LineQuad>(geometry, instances, name = "batch edges") {
    /** The bind group of a draw's own values last written for this draw. */
    var written: BindGroupData? = null
}

/**
 * Binds each [BatchEdges] draw's own values to the line shader: its first slot ([base]) and, where it pulls its lines
 * from storage, the storage, written once for each draw and pipeline.
 */
internal class BatchEdgeBindings(program: KslProgram) : KslShaderListener {
    private val ubo = KslUniformBuffer("uBatchEdges", program, BindGroupScope.MESH).also { program.uniformBuffers += it }

    /** The batch's first slot. */
    val base: KslUniformScalar<KslFloat1> = ubo.uniformFloat1(BATCH_BASE)

    private var baseAt = -1
    private var baseBinding = -1
    private var linesBinding = -1
    private var visibleBinding = -1

    init {
        program.shaderListeners += this
    }

    override fun onShaderCreated(shader: ShaderBase<*>) {
        val pipeline = checkNotNull(shader.createdPipeline)
        pipeline.findBindGroupItem<UniformBufferLayout<*>> { it.hasUniform(BATCH_BASE) }?.second?.let { layout ->
            baseBinding = layout.bindingIndex
            baseAt = layout.indexOfMember(BATCH_BASE)
        }
        linesBinding = (pipeline.findBindGroupItemByName(LINES)?.second as? StorageBufferLayout)?.bindingIndex ?: -1
        visibleBinding = (pipeline.findBindGroupItemByName(VISIBLE)?.second as? StorageBufferLayout)?.bindingIndex ?: -1
    }

    override fun onUpdateDrawData(cmd: DrawCommand) {
        val edges = cmd.mesh as? BatchEdges ?: return
        val data = cmd.mesh.meshPipelineData.getPipelineData(cmd.pipeline)
        if (edges.written === data) return
        edges.written = data
        if (baseBinding >= 0) data.uniformBufferBindingData(baseBinding).set { setFloat1(it, baseAt, edges.base.toFloat()) }
        if (linesBinding >= 0) data.storageBuffer1dBindingData(linesBinding).storageBuffer = edges.lines
        if (visibleBinding >= 0) data.storageBuffer1dBindingData(visibleBinding).storageBuffer = edges.visible
    }
}
