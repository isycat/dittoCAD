package dittocad.render

import de.fabmax.kool.modules.ksl.KslComputeShader
import de.fabmax.kool.modules.ksl.KslShader
import de.fabmax.kool.modules.ksl.lang.KslInputRate
import de.fabmax.kool.modules.ksl.makeBindGroupLayout
import de.fabmax.kool.pipeline.ComputePipeline
import de.fabmax.kool.pipeline.DrawPipeline
import de.fabmax.kool.pipeline.InputRate
import de.fabmax.kool.pipeline.VertexLayout
import de.fabmax.kool.pipeline.backend.wgsl.WgslGenerator
import de.fabmax.kool.pipeline.gpuType
import de.fabmax.kool.scene.geometry.PrimitiveType
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every shader the renderer draws or computes with, written as WGSL on the CPU alone, as the GPU's backend writes it,
 * with every name it uses declared before it is used: a shader the GPU would refuse to take (the edge shader's
 * `f1_60`, 2026-11-17, which failed every frame) fails here, where no GPU is needed.
 */
class ShaderSourceTest {
    private val draws: Map<String, () -> KslShader> = mapOf(
        "faces" to { faceShader(seeThrough = false) },
        "faces seen through" to { faceShader(seeThrough = true) },
        "faces batched" to { faceShader(seeThrough = false, batched = true) },
        "faces of the model" to { faceShader(seeThrough = false, batched = true, layer = LayerPass.MODEL) },
        "faded depth" to { faceShader(seeThrough = false, batched = true, layer = LayerPass.FADED_DEPTH) },
        "faded faces" to { faceShader(seeThrough = false, batched = true, layer = LayerPass.FADED) },
        "lines" to { lineShader() },
        "lines batched" to { lineShader(batched = true) },
        "lines pulled" to { lineShader(batched = true, pulled = true) },
        "lines of the model" to { lineShader(batched = true, pulled = true, faces = LayerPass.MODEL) },
        "faded lines" to { lineShader(batched = true, faces = LayerPass.FADED) },
        "faded lines pulled" to { lineShader(batched = true, pulled = true, faces = LayerPass.FADED) },
        "seen" to { seenShader() },
        "seen batched" to { seenShader(batched = true) },
        "grid" to { gridShader() },
        "sheet" to { sheetShader() },
        "opaque" to { opaqueShader() },
        "hidden" to { hiddenShader() },
        "picture" to { pictureShader(fast = false) },
        "picture fast" to { pictureShader(fast = true) },
        "scene edges" to { edgeShader() },
        "scene shading" to { shadingShader() },
    )

    private val computes: Map<String, () -> KslComputeShader> = mapOf(
        "line marks" to ::lineMarkShader,
        "line blocks" to ::lineBlockShader,
        "line spans" to ::lineSpanShader,
        "line scan" to ::lineScanShader,
        "line offsets" to ::lineOffsetShader,
        "line writes" to ::lineWriteShader,
    )

    @Test
    fun everyShaderIsWrittenWithEveryNameDeclaredBeforeItIsUsed() {
        val faults = draws.flatMap { (name, make) ->
            val (vertex, fragment) = sourcesOf(make())
            undeclared(vertex).map { "$name, vertex: $it" } + undeclared(fragment).map { "$name, fragment: $it" }
        } + computes.flatMap { (name, make) -> undeclared(sourceOf(make())).map { "$name: $it" } }
        assertEquals(emptyList(), faults)
    }

    @Test
    fun aNameUsedBeforeItIsDeclaredIsFound() {
        val written = "fn main() {\n    let a = f1_60 + 1.0;\n    var f1_61 = a;\n}\n"
        assertEquals(listOf("f1_60 used at line 2 and never declared before it"), undeclared(written))
    }

    /** [shader]'s vertex and fragment sources, as the WebGPU backend writes them. */
    private fun sourcesOf(shader: KslShader): Pair<String, String> {
        val program = shader.program
        program.prepareGenerate()
        val stage = checkNotNull(program.vertexStage)
        var location = 0
        val bindings = KslInputRate.entries.mapIndexedNotNull { binding, rate ->
            val attributes = stage.attributes.values.filter { it.inputRate == rate }.map {
                VertexLayout.VertexAttribute(location++, 0, it.name, it.expressionType.gpuType)
            }
            attributes.takeIf { it.isNotEmpty() || rate == KslInputRate.Vertex }?.let {
                VertexLayout.Binding(binding, if (rate == KslInputRate.Vertex) InputRate.VERTEX else InputRate.INSTANCE, it, 0)
            }
        }
        val layout = VertexLayout(bindings, PrimitiveType.TRIANGLES)
        val written = runCatching {
            DrawPipeline(program.name, shader.pipelineConfig, layout, program.makeBindGroupLayout(isComputePipeline = false)) {
                val output = WgslGenerator.generateProgram(program, it)
                throw Written(output.vertexSrc, output.fragmentSrc)
            }
        }.exceptionOrNull()
        if (written !is Written) throw AssertionError("${program.name} was not written", written)
        return written.first to written.second
    }

    /** [shader]'s source, as the WebGPU backend writes it. */
    private fun sourceOf(shader: KslComputeShader): String {
        val program = shader.program
        program.prepareGenerate()
        val size = checkNotNull(program.computeStage).workGroupSize
        val written = runCatching {
            ComputePipeline(program.name, program.makeBindGroupLayout(isComputePipeline = true), size) {
                throw Written(WgslGenerator.generateComputeProgram(program, it).computeSrc, "")
            }
        }.exceptionOrNull()
        if (written !is Written) throw AssertionError("${program.name} was not written", written)
        return written.first
    }

    /** The sources a pipeline was given, carried out of its making, which needs nothing more of them. */
    private class Written(val first: String, val second: String) : RuntimeException()
}

/**
 * The names the shader language made ([GENERATED]: `f1_60`, `v4f_3`) that [source] uses where no declaration of them is
 * in scope: declared by `var`, `let` or `const`, or as a function's parameter, in a block that holds the use.
 */
internal fun undeclared(source: String): List<String> {
    val faults = ArrayList<String>()
    val scopes = ArrayDeque<MutableSet<String>>().apply { addLast(HashSet()) }
    var parameters: MutableSet<String>? = null
    source.lines().forEachIndexed { index, line ->
        val code = line.substringBefore("//")
        // A function's parameters belong to the block its body opens.
        if (code.trimStart().startsWith("fn ")) {
            parameters = PARAMETER.findAll(code.substringAfter('(').substringBeforeLast(')')).mapTo(HashSet()) { it.groupValues[1] }
        }
        val declared = DECLARATION.findAll(code).map { it.groups[2]!!.range.first to it.groupValues[2] }.toMap()
        TOKEN.findAll(code).forEach { token ->
            when (val text = token.value) {
                "{" -> scopes.addLast(parameters ?: HashSet()).also { parameters = null }
                "}" -> if (scopes.size > 1) scopes.removeLast()
                else -> {
                    val name = declared[token.range.first]
                    when {
                        name != null -> scopes.last() += name
                        GENERATED.matches(text) && code.getOrNull(token.range.first - 1) != '.' && scopes.none { text in it } &&
                            !(parameters?.contains(text) ?: false) ->
                            faults += "$text used at line ${index + 1} and never declared before it"
                    }
                }
            }
        }
    }
    return faults.distinct()
}

private val TOKEN = Regex("""[{}]|[A-Za-z_][A-Za-z0-9_]*""")
private val DECLARATION = Regex("""\b(?:var|let|const)(?:<[^>]*>)?\s+()([A-Za-z_][A-Za-z0-9_]*)""")
private val PARAMETER = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*:""")
private val GENERATED = Regex("""[a-z][a-z0-9]*_\d+""")
