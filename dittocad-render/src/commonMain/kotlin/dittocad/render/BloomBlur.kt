package dittocad.render

import de.fabmax.kool.math.Vec2f
import de.fabmax.kool.math.Vec2i
import de.fabmax.kool.modules.ksl.KslShader
import de.fabmax.kool.modules.ksl.lang.KslColorSampler2d
import de.fabmax.kool.modules.ksl.lang.KslExprFloat1
import de.fabmax.kool.modules.ksl.lang.KslExprFloat2
import de.fabmax.kool.modules.ksl.lang.KslExprFloat3
import de.fabmax.kool.modules.ksl.lang.KslExprFloat4
import de.fabmax.kool.modules.ksl.lang.KslExprInt1
import de.fabmax.kool.modules.ksl.lang.KslExprMat4
import de.fabmax.kool.modules.ksl.lang.KslExpression
import de.fabmax.kool.modules.ksl.lang.KslFloat4
import de.fabmax.kool.modules.ksl.lang.KslInt1
import de.fabmax.kool.modules.ksl.lang.KslInterStageInterpolation
import de.fabmax.kool.modules.ksl.lang.KslScopeBuilder
import de.fabmax.kool.modules.ksl.lang.a
import de.fabmax.kool.modules.ksl.lang.abs
import de.fabmax.kool.modules.ksl.lang.clamp
import de.fabmax.kool.modules.ksl.lang.const
import de.fabmax.kool.modules.ksl.lang.discard
import de.fabmax.kool.modules.ksl.lang.div
import de.fabmax.kool.modules.ksl.lang.dot
import de.fabmax.kool.modules.ksl.lang.dpdx
import de.fabmax.kool.modules.ksl.lang.dpdy
import de.fabmax.kool.modules.ksl.lang.float1Var
import de.fabmax.kool.modules.ksl.lang.float2Value
import de.fabmax.kool.modules.ksl.lang.float2Var
import de.fabmax.kool.modules.ksl.lang.float3Value
import de.fabmax.kool.modules.ksl.lang.float3Var
import de.fabmax.kool.modules.ksl.lang.float4Value
import de.fabmax.kool.modules.ksl.lang.float4Var
import de.fabmax.kool.modules.ksl.lang.floor
import de.fabmax.kool.modules.ksl.lang.fract
import de.fabmax.kool.modules.ksl.lang.get
import de.fabmax.kool.modules.ksl.lang.gt
import de.fabmax.kool.modules.ksl.lang.`if`
import de.fabmax.kool.modules.ksl.lang.int1Var
import de.fabmax.kool.modules.ksl.lang.int2Value
import de.fabmax.kool.modules.ksl.lang.int4Value
import de.fabmax.kool.modules.ksl.lang.interStageFloat1
import de.fabmax.kool.modules.ksl.lang.interStageFloat2
import de.fabmax.kool.modules.ksl.lang.interStageFloat3
import de.fabmax.kool.modules.ksl.lang.interStageFloat4
import de.fabmax.kool.modules.ksl.lang.interStageInt1
import de.fabmax.kool.modules.ksl.lang.length
import de.fabmax.kool.modules.ksl.lang.load
import de.fabmax.kool.modules.ksl.lang.mat4Value
import de.fabmax.kool.modules.ksl.lang.mat4Var
import de.fabmax.kool.modules.ksl.lang.max
import de.fabmax.kool.modules.ksl.lang.min
import de.fabmax.kool.modules.ksl.lang.minus
import de.fabmax.kool.modules.ksl.lang.mix
import de.fabmax.kool.modules.ksl.lang.normalize
import de.fabmax.kool.modules.ksl.lang.plus
import de.fabmax.kool.modules.ksl.lang.pow
import de.fabmax.kool.modules.ksl.lang.r
import de.fabmax.kool.modules.ksl.lang.rem
import de.fabmax.kool.modules.ksl.lang.rgb
import de.fabmax.kool.modules.ksl.lang.round
import de.fabmax.kool.modules.ksl.lang.sample
import de.fabmax.kool.modules.ksl.lang.set
import de.fabmax.kool.modules.ksl.lang.sign
import de.fabmax.kool.modules.ksl.lang.smoothStep
import de.fabmax.kool.modules.ksl.lang.step
import de.fabmax.kool.modules.ksl.lang.storage
import de.fabmax.kool.modules.ksl.lang.texture2d
import de.fabmax.kool.modules.ksl.lang.texture2dInt
import de.fabmax.kool.modules.ksl.lang.times
import de.fabmax.kool.modules.ksl.lang.toInt1
import de.fabmax.kool.modules.ksl.lang.uniformFloat1
import de.fabmax.kool.modules.ksl.lang.uniformFloat2
import de.fabmax.kool.modules.ksl.lang.uniformFloat3
import de.fabmax.kool.modules.ksl.lang.uniformFloat4
import de.fabmax.kool.modules.ksl.lang.uniformInt1
import de.fabmax.kool.modules.ksl.lang.w
import de.fabmax.kool.modules.ksl.lang.x
import de.fabmax.kool.modules.ksl.lang.xy
import de.fabmax.kool.modules.ksl.lang.xyz
import de.fabmax.kool.modules.ksl.lang.y
import de.fabmax.kool.modules.ksl.lang.z
import de.fabmax.kool.modules.ksl.lang.zw
import de.fabmax.kool.pipeline.AttachmentConfig
import de.fabmax.kool.pipeline.BlendMode
import de.fabmax.kool.pipeline.ClearColorFill
import de.fabmax.kool.pipeline.CullMethod
import de.fabmax.kool.pipeline.DepthCompareOp
import de.fabmax.kool.pipeline.FilterMethod
import de.fabmax.kool.pipeline.OffscreenPass2d
import de.fabmax.kool.pipeline.PipelineConfig
import de.fabmax.kool.pipeline.TexFormat
import de.fabmax.kool.pipeline.Texture2d
import de.fabmax.kool.scene.Mesh
import de.fabmax.kool.scene.Node
import de.fabmax.kool.scene.vertexAttrib
import de.fabmax.kool.util.Color

/** The texture a blur reads, and the step between its samples, a texel along the way it blurs. */
private const val BLUR_INPUT = "tBlurInput"
private const val BLUR_STEP = "uBlurStep"

/**
 * One way of the blur bloom spreads a glow with: each pixel the glow round it along [horizontal] or down, nine samples
 * weighted as a bell, so two of them, one each way, spread it round alike.
 */
private fun blurShader(horizontal: Boolean) = KslShader(
    if (horizontal) "dittoCAD bloom across" else "dittoCAD bloom down",
    PipelineConfig(
        blendMode = BlendMode.DISABLED,
        cullMethod = CullMethod.NO_CULLING,
        depthTest = DepthCompareOp.ALWAYS,
        isWriteDepth = false,
    ),
) {
    val input = texture2d(BLUR_INPUT)
    val step = uniformFloat2(BLUR_STEP)
    val uv = interStageFloat2()
    vertexStage {
        main {
            val corner = vertexAttrib(ScreenCorner.position)
            uv.input set float2Value(corner.x * 0.5f.const + 0.5f.const, 0.5f.const - corner.y * 0.5f.const)
            outPosition set float4Value(corner, 0f.const, 1f.const)
        }
    }
    fragmentStage {
        main {
            val sum = float3Var(input.sample(uv.output).rgb * WEIGHTS[0].const)
            for (tap in 1 until WEIGHTS.size) {
                val away = step * (tap * SPREAD).toFloat().const
                val ahead = float3Var(input.sample(uv.output + away).rgb)
                val behind = float3Var(input.sample(uv.output - away).rgb)
                sum set sum + (ahead + behind) * WEIGHTS[tap].const
            }
            colorOutput(sum, 1f.const)
        }
    }
}

/** A pass drawing [shader] over the whole of a half-float picture, into a texture of its own. */
private class BlurPass(name: String, private val shader: KslShader) :
    OffscreenPass2d(
        Node(name).apply {
            addNode(
                Mesh(ScreenCorner, name = name).apply {
                    WHOLE_IMAGE.forEach { (x, y) -> geometry.addVertex { set(ScreenCorner.position, Vec2f(x, y)) } }
                    for (corner in 1 until WHOLE_IMAGE.size - 1) geometry.addIndices(0, corner, corner + 1)
                    this.shader = shader
                },
            )
        },
        AttachmentConfig { addColor(TexFormat.RGBA_F16, ClearColorFill(Color.BLACK), FilterMethod.LINEAR) },
        Vec2i(1, 1),
        name,
    ) {
    val output: Texture2d get() = checkNotNull(colorTexture)

    /** Blurs [input], [width] by [height], [horizontal]ly or down. */
    fun blur(input: Texture2d, width: Int, height: Int, horizontal: Boolean) {
        if (width != this.width || height != this.height) setSize(width, height)
        shader.bindTexture2d(BLUR_INPUT).set(input)
        shader.bindUniformFloat2(BLUR_STEP).set(if (horizontal) Vec2f(1f / width, 0f) else Vec2f(0f, 1f / height))
    }
}

/**
 * The light bloom spreads round what glows: the glow picture blurred across, then down, at its own size, a quarter of
 * the view's each way, in two passes that cost what so few pixels do. [output] is what the picture adds.
 */
internal class BloomBlur(addPass: (OffscreenPass2d) -> Unit) {
    private val across = BlurPass("bloom across", blurShader(horizontal = true)).also(addPass)
    private val down = BlurPass("bloom down", blurShader(horizontal = false)).also(addPass)

    val output: Texture2d get() = down.output

    /** Whether its passes run: only while bloom is on and something glows. */
    var isEnabled: Boolean
        get() = across.isEnabled
        set(on) {
            across.isEnabled = on
            down.isEnabled = on
        }

    /** How many passes it runs a frame. */
    val passes: Int get() = if (isEnabled) 2 else 0

    /** Blurs [glow], [width] by [height]. */
    fun blur(glow: Texture2d, width: Int, height: Int) {
        across.blur(glow, width, height, horizontal = true)
        down.blur(across.output, width, height, horizontal = false)
    }
}

// A bell's weights, the middle first, and how many texels apart the samples are: a wide spread from few samples.
private val WEIGHTS = floatArrayOf(0.20f, 0.18f, 0.14f, 0.09f, 0.05f)
private const val SPREAD = 1.5
