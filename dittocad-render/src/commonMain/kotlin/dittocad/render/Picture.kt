package dittocad.render

import de.fabmax.kool.math.Vec2i
import de.fabmax.kool.modules.ksl.KslShader
import de.fabmax.kool.modules.ksl.lang.KslColorSampler2d
import de.fabmax.kool.modules.ksl.lang.KslExprFloat2
import de.fabmax.kool.modules.ksl.lang.KslExprFloat3
import de.fabmax.kool.modules.ksl.lang.KslExpression
import de.fabmax.kool.modules.ksl.lang.KslScopeBuilder
import de.fabmax.kool.modules.ksl.lang.a
import de.fabmax.kool.modules.ksl.lang.abs
import de.fabmax.kool.modules.ksl.lang.and
import de.fabmax.kool.modules.ksl.lang.clamp
import de.fabmax.kool.modules.ksl.lang.const
import de.fabmax.kool.modules.ksl.lang.div
import de.fabmax.kool.modules.ksl.lang.dot
import de.fabmax.kool.modules.ksl.lang.float1Var
import de.fabmax.kool.modules.ksl.lang.float2Value
import de.fabmax.kool.modules.ksl.lang.float2Var
import de.fabmax.kool.modules.ksl.lang.float3Var
import de.fabmax.kool.modules.ksl.lang.float4Value
import de.fabmax.kool.modules.ksl.lang.float4Var
import de.fabmax.kool.modules.ksl.lang.gt
import de.fabmax.kool.modules.ksl.lang.`if`
import de.fabmax.kool.modules.ksl.lang.interStageFloat2
import de.fabmax.kool.modules.ksl.lang.lt
import de.fabmax.kool.modules.ksl.lang.max
import de.fabmax.kool.modules.ksl.lang.min
import de.fabmax.kool.modules.ksl.lang.minus
import de.fabmax.kool.modules.ksl.lang.or
import de.fabmax.kool.modules.ksl.lang.plus
import de.fabmax.kool.modules.ksl.lang.rgb
import de.fabmax.kool.modules.ksl.lang.sample
import de.fabmax.kool.modules.ksl.lang.set
import de.fabmax.kool.modules.ksl.lang.texture2d
import de.fabmax.kool.modules.ksl.lang.times
import de.fabmax.kool.modules.ksl.lang.unaryMinus
import de.fabmax.kool.modules.ksl.lang.uniformFloat1
import de.fabmax.kool.modules.ksl.lang.uniformFloat2
import de.fabmax.kool.modules.ksl.lang.x
import de.fabmax.kool.modules.ksl.lang.y
import de.fabmax.kool.pipeline.AttachmentConfig
import de.fabmax.kool.pipeline.BlendMode
import de.fabmax.kool.pipeline.ClearColor
import de.fabmax.kool.pipeline.ClearColorFill
import de.fabmax.kool.pipeline.CullMethod
import de.fabmax.kool.pipeline.DepthCompareOp
import de.fabmax.kool.pipeline.FilterMethod
import de.fabmax.kool.pipeline.OffscreenPass2d
import de.fabmax.kool.pipeline.PipelineConfig
import de.fabmax.kool.pipeline.TexFormat
import de.fabmax.kool.pipeline.Texture2d
import de.fabmax.kool.scene.Camera
import de.fabmax.kool.scene.Node
import de.fabmax.kool.scene.vertexAttrib
import de.fabmax.kool.util.Color
import dittocad.viewport.Smoothing

internal const val PICTURE = "tPicture"
internal const val TEXEL = "uTexel"

/**
 * The picture of the model before it is shown: everything the view draws, drawn into a texture with as many samples a
 * pixel and at as many times the size as its [smoothing] asks, and resolved to one colour a pixel.
 */
internal class PicturePass(model: Node, val smoothing: Smoothing) :
    OffscreenPass2d(
        model,
        AttachmentConfig {
            addColor(TexFormat.RGBA, ClearColorFill(Color.BLACK), FilterMethod.LINEAR)
            defaultDepth()
        },
        Vec2i(1, 1),
        "model picture",
        numSamples = smoothing.samples,
    ) {
    val picture: Texture2d get() = checkNotNull(colorTexture)

    /** Draws at the size a [width] by [height] view needs, with [camera], on [background]. */
    fun drawAt(width: Int, height: Int, camera: Camera, background: ClearColor) {
        val (w, h) = width * smoothing.scale to height * smoothing.scale
        if (w != this.width || h != this.height) setSize(w, h)
        this.camera = camera
        colorAttachments[0].clearColor = background
    }
}

/** The light spread round what glows ([BloomBlur]), and how much of it is added to the picture. */
internal const val BLOOM = "tBloom"
internal const val BLOOM_STRENGTH = "uBloomStrength"

/**
 * Shows the picture: each pixel of the view its colour from [PICTURE], opaque, with the light bloom spreads round what
 * glows added ([BLOOM]), and the move handle's own picture ([GIZMO_PICTURE]) laid over it as its alpha covers it. Where
 * [fast] smoothing is asked for, the model's edges are softened as the picture is shown, from the picture alone
 * ([smoothed]); otherwise it is shown as it is, a picture larger than the view scaled down by the sampler.
 */
internal fun pictureShader(fast: Boolean) = KslShader(
    if (fast) "dittoCAD picture, smoothed" else "dittoCAD picture",
    PipelineConfig(
        blendMode = BlendMode.DISABLED,
        cullMethod = CullMethod.NO_CULLING,
        depthTest = DepthCompareOp.ALWAYS,
        isWriteDepth = false,
    ),
) {
    val picture = texture2d(PICTURE)
    val texel = uniformFloat2(TEXEL)
    val bloom = texture2d(BLOOM)
    val blooms = uniformFloat1(BLOOM_STRENGTH)
    val handle = texture2d(GIZMO_PICTURE)
    val uv = interStageFloat2()
    vertexStage {
        main {
            val corner by vertexAttrib(ScreenCorner.position)
            // The picture's rows run down from its top, the screen's up from its bottom.
            uv.input set float2Value(corner.x * 0.5f.const + 0.5f.const, 0.5f.const - corner.y * 0.5f.const)
            outPosition set float4Value(corner, 0f.const, 1f.const)
        }
    }
    fragmentStage {
        main {
            val shown = if (fast) smoothed(picture, uv.output, texel) else picture.sample(uv.output).rgb
            // What glows spreads its light round it, as much as [BLOOM_STRENGTH] says: none where bloom is off.
            val over = float4Var(handle.sample(uv.output))
            colorOutput((shown + bloom.sample(uv.output).rgb * blooms) * (1f.const - over.a) + over.rgb, 1f.const)
        }
    }
}

/** How bright a colour looks: its luma. */
private val LUMA = de.fabmax.kool.math.Vec3f(0.299f, 0.587f, 0.114f)

/** Edges fainter than this share of the brightest pixel near them, or than this in all, are left as they are. */
private const val EDGE_SHARE = 0.125f
private const val EDGE_LEAST = 0.0312f

/** How far along an edge the picture is sampled, in pixels at most, and how the direction is steadied on flat areas. */
private const val SPAN_MOST = 8f
private const val STEADY_SHARE = 0.125f
private const val STEADY_LEAST = 1f / 128f

/**
 * The colour of [picture] at [at], softened where an edge crosses it: fast approximate anti-aliasing (FXAA, after
 * Timothy Lottes), from the finished picture alone. The pixel's and its four diagonal neighbours' brightness tell
 * whether an edge is there and which way it runs; along it the picture is averaged from two or four more samples. A
 * pixel on a line is left as it is.
 * [texel] is one pixel of the picture in its own coordinates.
 */
private fun KslScopeBuilder.smoothed(picture: KslExpression<KslColorSampler2d>, at: KslExprFloat2, texel: KslExprFloat2): KslExprFloat3 {
    val middle = colourAt(picture, at)
    val northWest = luma(colourAt(picture, at + float2Value(-texel.x, -texel.y)))
    val northEast = luma(colourAt(picture, at + float2Value(texel.x, -texel.y)))
    val southWest = luma(colourAt(picture, at + float2Value(-texel.x, texel.y)))
    val southEast = luma(colourAt(picture, at + float2Value(texel.x, texel.y)))
    val centre = luma(middle)
    val least = float1Var(min(centre, min(min(northWest, northEast), min(southWest, southEast))))
    val most = float1Var(max(centre, max(max(northWest, northEast), max(southWest, southEast))))
    val result = float3Var(middle)
    // A pixel darker or lighter than both of its neighbours across it is on a line, which is drawn soft-edged already:
    // averaged along a direction guessed from a line a pixel wide, it would come out in dashes.
    val onLine = float1Var(
        max(
            max(min(northWest, southEast) - centre, centre - max(northWest, southEast)),
            max(min(northEast, southWest) - centre, centre - max(northEast, southWest)),
        ),
    )
    `if`(((most - least) gt max(EDGE_LEAST.const, most * EDGE_SHARE.const)) and (onLine lt EDGE_LEAST.const)) {
        // The way the edge runs: square to the way the brightness changes.
        val across = float2Var(
            float2Value(
                -((northWest + northEast) - (southWest + southEast)),
                (northWest + southWest) - (northEast + southEast),
            ),
        )
        val steady = float1Var(max((northWest + northEast + southWest + southEast) * (0.25f * STEADY_SHARE).const, STEADY_LEAST.const))
        val scale = float1Var(1f.const / (min(abs(across.x), abs(across.y)) + steady))
        val along =
            float2Var(
                clamp(across * scale, float2Value((-SPAN_MOST).const, (-SPAN_MOST).const), float2Value(SPAN_MOST.const, SPAN_MOST.const)) *
                    texel,
            )
        val near = float3Var(
            (colourAt(picture, at + along * (1f / 3f - 0.5f).const) + colourAt(picture, at + along * (2f / 3f - 0.5f).const)) * 0.5f.const,
        )
        val far = float3Var(
            near * 0.5f.const + (colourAt(picture, at + along * (-0.5f).const) + colourAt(picture, at + along * 0.5f.const)) * 0.25f.const,
        )
        val farLuma = luma(far)
        // The wider average where it stays within what the neighbours hold; the nearer one where it reached past the edge.
        result set far
        `if`((farLuma lt least) or (farLuma gt most)) {
            result set near
        }
    }
    return result
}

/**
 * [picture]'s colour at [at], held in a variable of the scope it is asked in. Read at the picture's one level, which a
 * browser's shader compiler requires of a sample taken on only some pixels' path.
 */
private fun KslScopeBuilder.colourAt(picture: KslExpression<KslColorSampler2d>, at: KslExprFloat2): KslExprFloat3 =
    float3Var(picture.sample(at, 0f.const).rgb)

/** How bright [colour] looks, held in a variable of the scope it is asked in. */
private fun KslScopeBuilder.luma(colour: KslExprFloat3) = float1Var(dot(colour, LUMA.const))
