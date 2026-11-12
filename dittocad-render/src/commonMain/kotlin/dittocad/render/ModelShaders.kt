package dittocad.render

import de.fabmax.kool.math.Vec4f
import de.fabmax.kool.modules.ksl.KslShader
import de.fabmax.kool.modules.ksl.blocks.CameraData
import de.fabmax.kool.modules.ksl.blocks.cameraData
import de.fabmax.kool.modules.ksl.blocks.modelMatrix
import de.fabmax.kool.modules.ksl.lang.KslColorSampler2d
import de.fabmax.kool.modules.ksl.lang.KslExprFloat1
import de.fabmax.kool.modules.ksl.lang.KslExprFloat3
import de.fabmax.kool.modules.ksl.lang.KslExprFloat4
import de.fabmax.kool.modules.ksl.lang.KslExprInt1
import de.fabmax.kool.modules.ksl.lang.KslExpression
import de.fabmax.kool.modules.ksl.lang.KslInterStageInterpolation
import de.fabmax.kool.modules.ksl.lang.KslScopeBuilder
import de.fabmax.kool.modules.ksl.lang.a
import de.fabmax.kool.modules.ksl.lang.abs
import de.fabmax.kool.modules.ksl.lang.clamp
import de.fabmax.kool.modules.ksl.lang.const
import de.fabmax.kool.modules.ksl.lang.discard
import de.fabmax.kool.modules.ksl.lang.div
import de.fabmax.kool.modules.ksl.lang.dot
import de.fabmax.kool.modules.ksl.lang.float1Var
import de.fabmax.kool.modules.ksl.lang.float2Value
import de.fabmax.kool.modules.ksl.lang.float2Var
import de.fabmax.kool.modules.ksl.lang.float3Value
import de.fabmax.kool.modules.ksl.lang.float4Value
import de.fabmax.kool.modules.ksl.lang.float4Var
import de.fabmax.kool.modules.ksl.lang.floor
import de.fabmax.kool.modules.ksl.lang.fract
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
import de.fabmax.kool.modules.ksl.lang.max
import de.fabmax.kool.modules.ksl.lang.min
import de.fabmax.kool.modules.ksl.lang.minus
import de.fabmax.kool.modules.ksl.lang.mix
import de.fabmax.kool.modules.ksl.lang.plus
import de.fabmax.kool.modules.ksl.lang.pow
import de.fabmax.kool.modules.ksl.lang.r
import de.fabmax.kool.modules.ksl.lang.rem
import de.fabmax.kool.modules.ksl.lang.rgb
import de.fabmax.kool.modules.ksl.lang.set
import de.fabmax.kool.modules.ksl.lang.sign
import de.fabmax.kool.modules.ksl.lang.step
import de.fabmax.kool.modules.ksl.lang.texture2d
import de.fabmax.kool.modules.ksl.lang.texture2dInt
import de.fabmax.kool.modules.ksl.lang.times
import de.fabmax.kool.modules.ksl.lang.toInt1
import de.fabmax.kool.modules.ksl.lang.uniformFloat1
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
import de.fabmax.kool.pipeline.BlendMode
import de.fabmax.kool.pipeline.CullMethod
import de.fabmax.kool.pipeline.DepthCompareOp
import de.fabmax.kool.pipeline.PipelineConfig
import de.fabmax.kool.scene.vertexAttrib
import de.fabmax.kool.util.MemoryLayout
import de.fabmax.kool.util.Struct

internal const val FACE_STATES = "tFaces"
internal const val KEY_LIGHT = "uKey"
internal const val TO_EYE = "uToEye"
internal const val HALFWAY = "uHalfway"
internal const val EYE = "uEye"
internal const val PARALLEL = "uParallel"
internal const val EDGE_RGB = "uEdges"
internal const val SHEET_COLOUR = "uSheet"

/** Which of a body's edges a line mesh draws: all of them, those behind its faces, or those in front. */
internal enum class EdgeLayer(val code: Float) { ALL(0f), BEHIND(1f), IN_FRONT(2f) }
internal const val NEAR_PLANE = "uNear"
internal const val GRID_CENTRE = "uGridCentre"
internal const val GRID_REACH = "uGridReach"

/** Texels per row of the face-state texture; even, so a face's two texels always share a row. */
internal const val STATE_ROW = 4096

/** Texels each face has there: its own colour and opacity, then its mark's colour and weight. */
internal const val TEXELS_PER_FACE = 2

/** The painter's lighting (View.lit): ambient, a key light, a light at the eye, and a highlight raised to the 24th power. */
private const val AMBIENT = 0.24f
private const val KEY_SHARE = 0.46f
private const val HEAD_SHARE = 0.34f
private const val HIGHLIGHT = 0.1f
private const val SHARPNESS = 24f
private const val LEVELS = 255f

/**
 * The polygon depth offset of faces, in depth-buffer steps and per unit of a triangle's depth slope: faces lie that much
 * farther from the eye than the lines along their edges, so a face never covers its own edge.
 */
private const val FACE_OFFSET = 1f
private const val FACE_OFFSET_SLOPE = 1f

/**
 * What a body's meshes are drawn with besides their corners, one value a mesh: the id of the body's first face, and
 * for its edges which of them the mesh draws ([EdgeLayer]). They are the mesh's own, so every body is drawn by the
 * same shaders.
 */
internal object BodyInstance : Struct("BodyInstance", MemoryLayout.TightlyPacked) {
    val first = float1("instFirstFace")
    val layer = float1("instEdgeLayer")
}

/** A corner of a face's triangles: its place, its normal, and its face's number within its body, from 0. */
internal object FaceCorner : Struct("FaceCorner", MemoryLayout.TightlyPacked) {
    val position = float3("attrPosition")
    val normal = float3("attrNormal")
    val face = float1("attrFace")
}

/**
 * An end of an edge piece, drawn as a line one pixel wide: its place, the numbers within the body of the faces the edge
 * bounds (-1 for none), the normals of those faces there, or for an outline between two triangles of a curved face, the
 * triangles' normals, and whether it is such an outline.
 */
internal object LineCorner : Struct("LineCorner", MemoryLayout.TightlyPacked) {
    val at = float3("attrPosition")
    val faceA = float1("attrFaceA")
    val faceB = float1("attrFaceB")
    val turnA = float3("attrTurnA")
    val turnB = float3("attrTurnB")
    val outline = float1("attrOutline")
}

/** A corner of a sheet: its place. */
internal object SheetCorner : Struct("SheetCorner", MemoryLayout.TightlyPacked) {
    val position = float3("attrPosition")
}

/**
 * Faces lit as the painter lights them, each in its own colour from the face-state texture, blended towards its mark,
 * back faces left out. Opaque faces write depth; [seeThrough] faces are blended over what is behind, by their opacity.
 */
internal fun faceShader(seeThrough: Boolean) = KslShader(
    "dittoCAD faces",
    PipelineConfig(
        blendMode = if (seeThrough) BlendMode.BLEND_PREMULTIPLIED_ALPHA else BlendMode.DISABLED,
        cullMethod = CullMethod.CULL_BACK_FACES,
        isWriteDepth = !seeThrough,
        depthBias = FACE_OFFSET,
        depthBiasSlope = FACE_OFFSET_SLOPE,
    ),
) {
    val key = uniformFloat3(KEY_LIGHT)
    val toEye = uniformFloat3(TO_EYE)
    val halfway = uniformFloat3(HALFWAY)
    val states = texture2d(FACE_STATES)
    val diffuse = interStageFloat1()
    val highlight = interStageFloat1()
    val id = interStageInt1()
    vertexStage {
        main {
            // A body moved rigidly is its source's mesh under the motion, as the model matrix.
            val model by modelMatrix().matrix
            val world by model * float4Value(vertexAttrib(FaceCorner.position), 1f.const)
            val normal by (model * float4Value(vertexAttrib(FaceCorner.normal), 0f.const)).xyz
            id.input set instanceAttribFloat1(BodyInstance.first.name).toInt1() + vertexAttrib(FaceCorner.face).toInt1()
            diffuse.input set AMBIENT.const + KEY_SHARE.const * max(dot(normal, key), 0f.const) +
                HEAD_SHARE.const * max(dot(normal, toEye), 0f.const)
            highlight.input set HIGHLIGHT.const * pow(max(dot(normal, halfway), 0f.const), SHARPNESS.const)
            outPosition set cameraData().viewProjMat * world
        }
    }
    fragmentStage {
        main {
            val at by id.output * TEXELS_PER_FACE.const
            val own = float4Var(states.load(int2Value(at % STATE_ROW.const, at / STATE_ROW.const), 0.const))
            val mark = float4Var(states.load(int2Value(at % STATE_ROW.const + 1.const, at / STATE_ROW.const), 0.const))
            val lit by min(
                floor(own.rgb * (LEVELS.const * diffuse.output) + LEVELS.const * highlight.output),
                float3Value(LEVELS, LEVELS, LEVELS),
            )
            val marked by floor(lit + (mark.rgb * LEVELS.const - lit) * mark.a) / LEVELS.const
            colorOutput(marked * own.a, own.a)
        }
    }
}

/** A clip-space place outside the view, where a quad's corners all go to cover nothing. */
private val OUTSIDE = Vec4f(2f, 2f, 2f, 1f)

/**
 * Edges as the GPU's own lines, one pixel wide, over faces drawn with a polygon depth offset, in the edge
 * colour blended towards the most marked of their faces' marks, opaque as the painter paints them even on a body seen
 * through. An outline of a curved face shows only where one of its triangles faces the eye and the other faces away.
 * Of a body seen through, the edges between two faces turned away are drawn under its faces ([EdgeLayer.BEHIND]) and
 * the rest over them ([EdgeLayer.IN_FRONT]), as the painter orders them.
 */
internal fun lineShader() = KslShader(
    "dittoCAD edges",
    PipelineConfig(blendMode = BlendMode.DISABLED, cullMethod = CullMethod.NO_CULLING, isWriteDepth = false),
) {
    val edges = uniformFloat3(EDGE_RGB)
    val eye = uniformFloat3(EYE)
    val toEye = uniformFloat3(TO_EYE)
    val parallel = uniformFloat1(PARALLEL)
    val states = texture2d(FACE_STATES)
    val idA = interStageInt1()
    val idB = interStageInt1()
    vertexStage {
        main {
            val model by modelMatrix().matrix
            val placedAt by model * float4Value(vertexAttrib(LineCorner.at), 1f.const)
            val at by placedAt.xyz
            val turnA by (model * float4Value(vertexAttrib(LineCorner.turnA), 0f.const)).xyz
            val turnB by (model * float4Value(vertexAttrib(LineCorner.turnB), 0f.const)).xyz
            val first by instanceAttribFloat1(BodyInstance.first.name).toInt1()
            val layer by instanceAttribFloat1(BodyInstance.layer.name)
            idA.input set faceId(first, vertexAttrib(LineCorner.faceA))
            idB.input set faceId(first, vertexAttrib(LineCorner.faceB))
            val towards by mix(eye - at, toEye, parallel)
            val placed by cameraData().viewProjMat * placedAt
            // An outline shows where it outlines its face from the eye; an edge always, in its layer.
            val facesA by 1f.const - step(dot(turnA, towards), 0f.const)
            val facesB by 1f.const - step(dot(turnB, towards), 0f.const)
            val outline by vertexAttrib(LineCorner.outline)
            val turns by abs(facesA - facesB)
            val inFront by max(max(facesA, facesB), outline)
            // Layer 0 takes every edge, 1 those behind, 2 those in front.
            val inLayer by 1f.const - step(0.5f.const, layer) * abs(inFront - (layer - 1f.const))
            val shown by mix(1f.const, turns, outline) * inLayer
            outPosition set mix(OUTSIDE.const, placed, shown)
        }
    }
    fragmentStage {
        main {
            colorOutput(edgeColour(states, idA.output, idB.output, edges), 1f.const)
        }
    }
}

/** The id of face number [face] of a body whose first face's id is [first]; -1 is none: id 0, the background's, unmarked. */
private fun KslScopeBuilder.faceId(first: KslExprInt1, face: KslExprFloat1): KslExprInt1 {
    val number = float1Var(face)
    return (first + number.toInt1()) * step(0f.const, number).toInt1()
}

/** [edges] blended towards the more marked of the marks of faces [idA] and [idB] in [states], the first on a tie. */
private fun KslScopeBuilder.edgeColour(
    states: KslExpression<KslColorSampler2d>,
    idA: KslExprInt1,
    idB: KslExprInt1,
    edges: KslExprFloat3,
): KslExprFloat3 {
    fun markOf(id: KslExprInt1): KslExprFloat4 {
        val at = int1Var(id * TEXELS_PER_FACE.const)
        return float4Var(states.load(int2Value(at % STATE_ROW.const + 1.const, at / STATE_ROW.const), 0.const))
    }
    val (markA, markB) = markOf(idA) to markOf(idB)
    val mark = float4Var(mix(markA, markB, 1f.const - step(markB.a, markA.a)))
    return floor(edges * LEVELS.const + (mark.rgb * LEVELS.const - edges * LEVELS.const) * mark.a) / LEVELS.const
}

/** An end of a grid line: its place and the line's colour. */
internal object GridCorner : Struct("GridCorner", MemoryLayout.TightlyPacked) {
    val at = float3("attrPosition")
    val colour = float4("attrColour")
}

/**
 * The grid's lines, the GPU's own, one pixel wide, drawn before the model and under all of it, fading smoothly to
 * nothing [GRID_REACH] from [GRID_CENTRE].
 */
internal fun gridShader() = KslShader(
    "dittoCAD grid",
    PipelineConfig(
        blendMode = BlendMode.BLEND_PREMULTIPLIED_ALPHA,
        cullMethod = CullMethod.NO_CULLING,
        depthTest = DepthCompareOp.ALWAYS,
        isWriteDepth = false,
    ),
) {
    val centre = uniformFloat3(GRID_CENTRE)
    val reach = uniformFloat1(GRID_REACH)
    val place = interStageFloat3()
    val colour = interStageFloat4(interpolation = KslInterStageInterpolation.Flat)
    vertexStage {
        main {
            val at by vertexAttrib(GridCorner.at)
            place.input set at
            colour.input set vertexAttrib(GridCorner.colour)
            outPosition set cameraData().viewProjMat * float4Value(at, 1f.const)
        }
    }
    fragmentStage {
        main {
            val left by 1f.const - clamp(length(place.output - centre) / reach, 0f.const, 1f.const)
            val alpha by colour.output.a * left * left * (3f.const - 2f.const * left)
            colorOutput(colour.output.rgb * alpha, alpha)
        }
    }
}

/** A sheet: flat, unlit, seen from both sides, in [SHEET_COLOUR] as see-through as its alpha says. */
internal fun sheetShader() = KslShader(
    "dittoCAD sheets",
    PipelineConfig(blendMode = BlendMode.BLEND_PREMULTIPLIED_ALPHA, cullMethod = CullMethod.NO_CULLING, isWriteDepth = false),
) {
    val colour = uniformFloat4(SHEET_COLOUR)
    vertexStage {
        main {
            outPosition set cameraData().viewProjMat * float4Value(vertexAttrib(SheetCorner.position), 1f.const)
        }
    }
    fragmentStage {
        main {
            colorOutput(colour.rgb * colour.a, colour.a)
        }
    }
}

/** A corner of the quad covering the whole image, in clip space. */
internal object ScreenCorner : Struct("ScreenCorner", MemoryLayout.TightlyPacked) {
    val position = float2("attrCorner")
}

/**
 * Sets every pixel's alpha to one and leaves its colour: kool's blending writes a blended layer's own alpha, and the
 * frame is opaque.
 */
internal fun opaqueShader() = KslShader(
    "dittoCAD opaque",
    PipelineConfig(
        blendMode = BlendMode.BLEND_ADDITIVE,
        cullMethod = CullMethod.NO_CULLING,
        depthTest = DepthCompareOp.ALWAYS,
        isWriteDepth = false,
    ),
) {
    vertexStage {
        main {
            outPosition set float4Value(vertexAttrib(ScreenCorner.position), 0f.const, 1f.const)
        }
    }
    fragmentStage {
        main {
            colorOutput(float3Value(0f, 0f, 0f), 1f.const)
        }
    }
}

internal const val HIDDEN_RGB = "uHiddenRgb"
internal const val HIDDEN_BEHIND = "uHiddenBehind"
internal const val HIDDEN_STRIPE = "uHiddenStripe"
internal const val STRIPE_GAP = "uStripeGap"
internal const val STRIPE_WIDTH = "uStripeWidth"

/** A corner of a hidden face's triangles: its place. */
internal object HiddenCorner : Struct("HiddenCorner", MemoryLayout.TightlyPacked) {
    val position = float3("attrPosition")
}

/** The texture of the face seen at each pixel, by id ([seenShader]), and of which face ids a hidden layer holds. */
internal const val SEEN = "tSeen"
internal const val MEMBERS = "tMembers"

/** The opaque faces' ids, nearest the eye at each pixel, into an integer texture: which face is seen where. */
internal fun seenShader() =
    KslShader("dittoCAD seen faces", PipelineConfig(blendMode = BlendMode.DISABLED, cullMethod = CullMethod.CULL_BACK_FACES)) {
        val id = interStageInt1()
        vertexStage {
            main {
                id.input set instanceAttribFloat1(BodyInstance.first.name).toInt1() + vertexAttrib(FaceCorner.face).toInt1()
                outPosition set cameraData().viewProjMat * modelMatrix().matrix * float4Value(vertexAttrib(FaceCorner.position), 1f.const)
            }
        }
        fragmentStage {
            main {
                intOutput(int4Value(id.output, 0.const, 0.const, 0.const))
            }
        }
    }

/**
 * Faces drawn only where they are hidden: behind what is drawn there, and where the face seen there is not one of
 * them ([MEMBERS] by id, the seen face from [SEEN]), so a body selected whole never hides itself. A faint fill with
 * slanted stripes over it, running down and to the right across the screen, each edge softened over a pixel, as the
 * painter's hidden drawing has them.
 */
internal fun hiddenShader() = KslShader(
    "dittoCAD hidden",
    PipelineConfig(
        blendMode = BlendMode.BLEND_PREMULTIPLIED_ALPHA,
        cullMethod = CullMethod.NO_CULLING,
        depthTest = DepthCompareOp.GREATER,
        isWriteDepth = false,
    ),
) {
    val rgb = uniformFloat3(HIDDEN_RGB)
    val behind = uniformFloat1(HIDDEN_BEHIND)
    val stripe = uniformFloat1(HIDDEN_STRIPE)
    val gap = uniformFloat1(STRIPE_GAP)
    val width = uniformFloat1(STRIPE_WIDTH)
    val seen = texture2dInt(SEEN)
    val members = texture2d(MEMBERS)
    val clip = interStageFloat4()
    val pixels = interStageFloat2(interpolation = KslInterStageInterpolation.Flat)
    vertexStage {
        main {
            val camera = cameraData()
            val placed by camera.viewProjMat * float4Value(vertexAttrib(HiddenCorner.position), 1f.const)
            clip.input set placed
            pixels.input set camera.viewport.zw
            outPosition set placed
        }
    }
    fragmentStage {
        main {
            // Where on the screen, in pixels down from its top left: as the painter's stripes are laid out.
            val ndc by clip.output.xy / clip.output.w
            val pixel by float2Value((ndc.x + 1f.const) * 0.5f.const * pixels.output.x, (1f.const - ndc.y) * 0.5f.const * pixels.output.y)
            val seenId = int1Var(seen.load(int2Value(pixel.x.toInt1(), pixel.y.toInt1()), 0.const).x)
            val member = float4Var(members.load(int2Value(seenId % STATE_ROW.const, seenId / STATE_ROW.const), 0.const))
            `if`(member.r gt 0.5f.const) {
                discard()
            }
            // Square across the stripes, one gap along the screen is this far; the stripe takes this share of it.
            val period by gap / SQRT_2.const
            val share by clamp(width / period, 0f.const, 1f.const)
            val soft by min(1f.const / period, (1f.const - share) * 0.5f.const)
            val along by fract((pixel.x - pixel.y) / gap)
            // Full stripe up to its share, falling to the fill over the soft part, and rising back before the period ends.
            val into by clamp((along - share) / soft, 0f.const, 1f.const) * clamp((1f.const - along) / soft, 0f.const, 1f.const)
            val stripeAlpha by stripe + behind * (1f.const - stripe)
            val alpha by mix(stripeAlpha, behind, into)
            colorOutput(rgb * alpha, alpha)
        }
    }
}

private const val SQRT_2 = 1.4142135f
