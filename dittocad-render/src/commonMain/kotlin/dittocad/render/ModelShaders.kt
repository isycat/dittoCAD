package dittocad.render

import de.fabmax.kool.math.Vec4f
import de.fabmax.kool.modules.ksl.KslShader
import de.fabmax.kool.modules.ksl.blocks.CameraData
import de.fabmax.kool.modules.ksl.blocks.cameraData
import de.fabmax.kool.modules.ksl.blocks.modelMatrix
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
import de.fabmax.kool.modules.ksl.lang.KslProgram
import de.fabmax.kool.modules.ksl.lang.KslScopeBuilder
import de.fabmax.kool.modules.ksl.lang.KslValueFloat1
import de.fabmax.kool.modules.ksl.lang.KslVertexStage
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
import de.fabmax.kool.modules.ksl.lang.toFloat1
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
import de.fabmax.kool.pipeline.BindGroupScope.MESH
import de.fabmax.kool.pipeline.BlendMode
import de.fabmax.kool.pipeline.CullMethod
import de.fabmax.kool.pipeline.DepthCompareOp
import de.fabmax.kool.pipeline.PipelineConfig
import de.fabmax.kool.scene.vertexAttrib
import de.fabmax.kool.util.MemoryLayout
import de.fabmax.kool.util.Struct

internal const val FACE_STATES = "tFaces"

/** Each face's layer, by id: a byte a face, [IN_FADED] where it is in the faded layer ([FaceStates.layers]). */
internal const val FACE_LAYERS = "tFaceLayers"
internal const val IN_FADED = 255

/** How much of what is behind it the faded layer hides ([dittocad.viewport.Look.fadedOpacity]), as the frame sets it. */
internal const val FADED_OPACITY = "uFadedOpacity"

/**
 * Which of a batch's faces or lines a draw takes, by the layer each face is in ([FACE_LAYERS]): every one, as a body
 * drawn alone does; those of the model, opaque; or those of the faded layer, first as depth alone, its nearest surface,
 * then blended over the model where that surface is.
 */
internal enum class LayerPass { EVERY, MODEL, FADED_DEPTH, FADED }

/**
 * Where each body of a batch is and what it says of itself, by slot ([Slots]): [SLOT_TEXELS] float texels a slot, the
 * first three the rows of its placement's matrix, the fourth the id of its first face and whether the batch draws it.
 */
internal const val SLOTS = "tSlots"
internal const val SLOT_TEXELS = 4
internal const val SLOTS_PER_ROW = 256
internal const val SLOT_ROW = SLOTS_PER_ROW * SLOT_TEXELS
internal const val KEY_LIGHT = "uKey"
internal const val TO_EYE = "uToEye"
internal const val HALFWAY = "uHalfway"
internal const val EYE = "uEye"
internal const val PARALLEL = "uParallel"
internal const val EDGE_RGB = "uEdges"

/**
 * The picture's size in pixels, as lines are widened by: the size the view sets it to, not the camera's own viewport,
 * which a screen scaled above 100% reports larger than the picture is.
 */
internal const val PICTURE_PIXELS = "uPicturePixels"

/** How wide an edge is drawn, in pixels of the picture. */
internal const val EDGE_WIDTH = "uEdgeWidth"

/** The share of a line that shows where it is the edge between two faces that meet smoothly: one, a part or none. */
internal const val TANGENT_SHOWS = "uTangentShows"

/** The kind of an edge between two faces that meet smoothly ([TurnCode]): an edge, and no outline. */
internal const val TANGENT_EDGE = 2f

/**
 * A line's end nearer the eye than the camera's near plane, as its clip w, is drawn from where the line passes it: no
 * nearer than the first of these, and no farther than the second, which a parallel view's every point lies beyond.
 */
private const val LINE_NEAR = 1e-3f
private const val LINE_NEAR_MOST = 0.5f

/** How far past a line's width its strip reaches each side, in pixels: room for its edge to fade over, and to spare. */
private const val LINE_FADE = 2f
internal const val SHEET_COLOUR = "uSheet"
internal const val SHEET_PICTURE = "tSheetPicture"

/** Which of a body's edges a line mesh draws: all of them, those behind its faces, or those in front. */
internal enum class EdgeLayer(val code: Float) { ALL(0f), BEHIND(1f), IN_FRONT(2f) }
internal const val NEAR_PLANE = "uNear"
internal const val GRID_CENTRE = "uGridCentre"
internal const val GRID_REACH = "uGridReach"

/** The field the grid shows in, how what is drawn is carried into it, and whether there is one: 1, or 0 for none. */
internal const val GRID_FIELD = "tGridField"
internal const val GRID_FIELD_X = "uGridFieldX"
internal const val GRID_FIELD_Y = "uGridFieldY"
internal const val GRID_IN_FIELD = "uGridInField"

/** How wide a grid line is drawn, in pixels of the picture. */
internal const val GRID_WIDTH = "uGridWidth"

/**
 * A line's strip: four corners, the first two at its start and the last two at its end, each pair one to each side; at
 * the end the sides are named the other way round, and doubled, as [LineQuad.side] has them. Two triangles of them.
 */
internal const val STRIP_CORNERS = 4
internal val STRIP_SIDES = floatArrayOf(1f, -1f, -2f, 2f)
internal val STRIP_TRIANGLES = intArrayOf(0, 1, 2, 1, 3, 2)

/** Texels per row of the face-state texture; even, so a face's two texels always share a row. */
internal const val STATE_ROW = 4096

/**
 * Texels each face has there: its own colour and opacity, its mark's colour and weight, the colour it glows in and how
 * metallic it is, then how rough, how much its mark tints its edges, how strong its glow is and how much its lines show.
 */
internal const val TEXELS_PER_FACE = 4

/** The steps a face's roughness is written in: an even count, so the plain finish's half is one of them exactly. */
internal const val ROUGH_LEVELS = 254

/** The steps a face's glow intensity is written in for each time its colour: so its colour alone, 1, is one of them exactly. */
internal const val GLOW_STEPS = 25f

/** The painter's lighting (View.lit): ambient, a key light, a light at the eye, and a highlight raised to the 24th power. */
private const val AMBIENT = 0.24f
private const val KEY_SHARE = 0.46f
private const val HEAD_SHARE = 0.34f
private const val HIGHLIGHT = 0.1f
private const val SHARPNESS = 24f
private const val LEVELS = 255f

/** The grey a black material scatters light as ([dittocad.viewport.Look.blackLevel]), as the frame sets it. */
internal const val BLACK_LIFT = "uBlackLift"

/**
 * How dark materials are lit: one whose colour's luminance is under [DARK_UNTIL] scatters as if up to the black
 * level's grey ([BLACK_LIFT]) were added to it, the most for black, and mirrors the studio by [DARK_MIRRORS] of a
 * dielectric's reflectance, from [DARK_GLOSS] seen square on to all of it seen edge on: black parts show their form as
 * dark greys by each face's turn.
 */
private const val DARK_UNTIL = 0.25f
private const val DARK_GLOSS = 0.04f
private const val DARK_MIRRORS = 0.6f

// Rec. 709's weights, by which a colour's luminance is worked out.
private const val LUMA_RED = 0.2126f
private const val LUMA_GREEN = 0.7152f
private const val LUMA_BLUE = 0.0722f

/**
 * A highlight's power by the surface's roughness: this over the roughness to the fourth, the painter's 24th at the
 * plain finish's half, sharper as the surface is smoother, and as much brighter as it is smaller. No surface is taken
 * as smoother than [ROUGH_LEAST]: a highlight smaller than a pixel only flickers.
 */
private const val POWER_AT_ROUGH = 1.5f
private const val ROUGH_LEAST = 0.08f

/**
 * What a metal mirrors: a studio the view carries with it, dark below the horizon and light above ([UP] the view's
 * up), the horizon sharp on a polished metal and spread wide on a rough one.
 */
internal const val UP = "uUp"
private const val STUDIO_BELOW = 0.14f
private const val STUDIO_ABOVE = 1.08f
private const val HORIZON_SHARP = 0.04f
private const val HORIZON_SPREAD = 1.3f

/**
 * The polygon depth offset of faces, in depth-buffer steps and per unit of a triangle's depth slope: faces lie that much
 * farther from the eye than the lines along their edges, so a face never covers its own edge. A line is a strip some
 * pixels wide at its edge's own depth, and a face that slopes towards the eye comes nearer than its edge within that
 * width: the slope's share is as many pixels as a line's strip reaches from its middle, so the half of a line lying
 * over its own face shows as the half beside it does.
 */
private const val FACE_OFFSET = 1f
private const val FACE_OFFSET_SLOPE = 3f

/**
 * A batch's faces drawn as one instance of this: the first slot of the batch's bodies, which each corner's own slot, its
 * body's place among them, is counted from. So a batch's corners are written wherever the batch's slots fall, off the
 * frames' thread, before the batch is given its slots.
 */
internal object BatchInstance : Struct("BatchInstance", MemoryLayout.TightlyPacked) {
    val base = float1("batchBase")
}

/**
 * The first slot of a batch's bodies, for a shader drawing its lines pulled from storage, where each line holds its
 * body's place among them; a line drawn as an instance holds its slot.
 */
internal const val BATCH_BASE = "uBatchBase"

/**
 * What a body's meshes are drawn with besides their corners, one value a mesh: the id of the body's first face, and
 * for its edges which of them the mesh draws ([EdgeLayer]). They are the mesh's own, so every body is drawn by the
 * same shaders.
 */
internal object BodyInstance : Struct("BodyInstance", MemoryLayout.TightlyPacked) {
    val first = float1("instFirstFace")
    val layer = float1("instEdgeLayer")

    /** How far its faces are put back from the eye ([putBack]), as a share of how far they are from it. */
    val back = float1("instBack")
}

/** A corner of a face's triangles: its place, its normal, and its face's number within its body, from 0. */
internal object FaceCorner : Struct("FaceCorner", MemoryLayout.TightlyPacked) {
    val position = float3("attrPosition")
    val normal = float3("attrNormal")
    val face = float1("attrFace")

    /** The slot of the corner's body in a batch ([SLOTS]); unread where a body is drawn alone. */
    val slot = float1("attrSlot")
}

/**
 * A line: its two ends, the numbers within the body of the faces it bounds (-1 for none), the normals of those faces
 * there, or for an outline between two triangles of one face those triangles' normals, and whether it is such an
 * outline (1), an edge (0) or an edge between faces that meet smoothly ([TANGENT_EDGE]). Each is held once, as one
 * instance of the strip of four corners every line is drawn as ([LineQuad]).
 */
internal object LineCorner : Struct("Line", MemoryLayout.TightlyPacked) {
    val at = float3("lineAt")
    val other = float3("lineOther")
    val faceA = float1("lineFaceA")
    val faceB = float1("lineFaceB")

    /** The first normal with the line's kind, the second alone, each as [TurnCode] writes it. */
    val turnA = float1("lineTurnA")
    val turnB = float1("lineTurnB")

    /** The slot of the line's body in a batch ([SLOTS]); unread where a body is drawn alone. */
    val slot = float1("lineSlot")
}

/**
 * A corner of the strip a body's lines are drawn as, each line an instance of it: which side of the line and which of
 * its ends the corner stands at (1 or -1 at the line's start, 2 or -2 at its end, where the line is seen to run the
 * other way), and what the body's meshes say of themselves: the id of the body's first face and the layer of its
 * edges. Four corners a body, written again when what they say changes.
 */
internal object LineQuad : Struct("LineQuad", MemoryLayout.TightlyPacked) {
    val side = float1("attrSide")
    val first = float1("attrFirst")
    val layer = float1("attrLayer")

    /** How far the body's lines are put back from the eye, as its faces are ([BodyInstance.back]); unread in a batch. */
    val back = float1("attrBack")
}

/** A corner of a sheet: its place. */
internal object SheetCorner : Struct("SheetCorner", MemoryLayout.TightlyPacked) {
    val position = float3("attrPosition")
}

/** A corner of a sheet showing a picture: its place, and where in the picture it is, as shares of it from its top left. */
internal object ImageCorner : Struct("ImageCorner", MemoryLayout.TightlyPacked) {
    val position = float3("attrPosition")
    val at = float2("attrAt")
}

/**
 * Where a vertex's body is and what it says of itself: its placement as a model matrix, the id of its first face, and
 * whether it is drawn (1) or left out (0).
 */
internal class Placement(val model: KslExprMat4, val first: KslExprInt1, val shown: KslExprFloat1)

/** The placement of the body in slot [slot] of [slots]: a batch's bodies each have their own. */
internal fun KslScopeBuilder.slotPlacement(slots: KslExpression<KslColorSampler2d>, slot: KslExprFloat1): Placement {
    val at = int1Var(slot.toInt1() * SLOT_TEXELS.const)
    val x = int1Var(at % SLOT_ROW.const)
    val y = int1Var(at / SLOT_ROW.const)
    val row0 = float4Var(slots.load(int2Value(x, y), 0.const))
    val row1 = float4Var(slots.load(int2Value(x + 1.const, y), 0.const))
    val row2 = float4Var(slots.load(int2Value(x + 2.const, y), 0.const))
    val own = float4Var(slots.load(int2Value(x + 3.const, y), 0.const))
    val model = mat4Var(
        mat4Value(
            float4Value(row0.x, row1.x, row2.x, 0f.const),
            float4Value(row0.y, row1.y, row2.y, 0f.const),
            float4Value(row0.z, row1.z, row2.z, 0f.const),
            float4Value(row0.w, row1.w, row2.w, 1f.const),
        ),
    )
    return Placement(model, own.x.toInt1(), own.y)
}

/**
 * A face's glow: [glow]'s colour as strong as its intensity, the third channel of its roughness texel [strength], says,
 * past its colour towards white, as a light too bright to see.
 */
private fun KslScopeBuilder.glowing(glow: KslExprFloat4, strength: KslExprFloat4): KslExprFloat3 =
    glow.rgb * (strength.z * (LEVELS / GLOW_STEPS).const)

/**
 * How faces are drawn: back faces left out; opaque ones writing depth, [seeThrough] ones blended over what is behind.
 * The faded layer's depth writes depth and leaves the colour as it is; its faces are then blended where they are that
 * depth, nearer than nothing drawn, so only its nearest surface shows.
 */
private fun facePipeline(seeThrough: Boolean, layer: LayerPass, reflects: Boolean) = PipelineConfig(
    blendMode = if (seeThrough || layer.blended) BlendMode.BLEND_PREMULTIPLIED_ALPHA else BlendMode.DISABLED,
    cullMethod = backFaces(reflects),
    isWriteDepth = !seeThrough && layer != LayerPass.FADED,
    depthBias = FACE_OFFSET,
    depthBiasSlope = FACE_OFFSET_SLOPE,
)

/**
 * What leaves out the back faces of meshes drawn under a placement that [reflects] or not: a reflection turns each
 * triangle's corners round, so its outside faces wind the other way and the front ones are left out instead.
 */
private fun backFaces(reflects: Boolean) = if (reflects) CullMethod.CULL_FRONT_FACES else CullMethod.CULL_BACK_FACES

private val LayerPass.blended: Boolean get() = this == LayerPass.FADED_DEPTH || this == LayerPass.FADED

/**
 * What a shader drawing [layer] reads of the layers: each face's ([layers]), where it takes the faces of one, and how much
 * of what is behind it what it draws hides: the faded layer's opacity where it draws that layer, else all.
 */
private class LayerReads(val layer: LayerPass, val layers: KslExpression<KslColorSampler2d>?, val opacity: KslExprFloat1)

private fun KslProgram.layerReads(layer: LayerPass) = LayerReads(
    layer,
    if (layer == LayerPass.EVERY) null else texture2d(FACE_LAYERS),
    if (layer == LayerPass.FADED) uniformFloat1(FADED_OPACITY) else KslValueFloat1(1f),
)

/** 1 where a draw of [reads]' layer takes face [id], else 0: as a byte of the face's says, 1 in the faded layer. */
private fun KslScopeBuilder.takenBy(reads: LayerReads, id: KslExprInt1): KslExprFloat1 {
    val layers = reads.layers ?: return 1f.const
    val faded = float1Var(layers.load(int2Value(id % STATE_ROW.const, id / STATE_ROW.const), 0.const).r)
    return if (reads.layer == LayerPass.MODEL) 1f.const - faded else faded
}

/** The placement of a batch's body from its slot ([slot]) where [slots] is given, else of a body drawn [alone]. */
private fun KslScopeBuilder.placement(
    slots: KslExpression<KslColorSampler2d>?,
    slot: () -> KslExprFloat1,
    alone: () -> Placement,
): Placement = if (slots != null) slotPlacement(slots, slot()) else alone()

/**
 * Faces lit as the painter lights them, each in its own colour and finish from the face-state texture, blended towards
 * its mark, back faces left out. A plain finish is the painter's own; a smoother one draws the highlight in, a metal
 * mirrors a studio in its colour where a plain face scatters the lights, and a glow is added whatever the light.
 * Opaque faces write depth; [seeThrough] faces are blended over what is behind, by their opacity. Meshes drawn under a
 * placement that [reflects] take shaders of their own, which leave out the faces that wind the other way.
 */
internal fun faceShader(seeThrough: Boolean, batched: Boolean = false, layer: LayerPass = LayerPass.EVERY, reflects: Boolean = false) =
    KslShader(
        "dittoCAD faces",
        facePipeline(seeThrough, layer, reflects),
    ) {
        val key = uniformFloat3(KEY_LIGHT)
        val toEye = uniformFloat3(TO_EYE)
        val halfway = uniformFloat3(HALFWAY)
        val sight = Seen(uniformFloat3(EYE), toEye, uniformFloat1(PARALLEL), uniformFloat3(UP), halfway)
        val blackLevel = uniformFloat1(BLACK_LIFT)
        val states = texture2d(FACE_STATES)
        val slots = if (batched) texture2d(SLOTS, isUnfilterable = true) else null
        val reads = layerReads(layer)
        val diffuse = interStageFloat1()
        val turned = interStageFloat3()
        val place = interStageFloat3()
        val id = interStageInt1()
        vertexStage {
            main {
                // A body moved rigidly is its source's mesh under the motion: the model matrix, or its slot's in a batch.
                val placement = placement(slots, { vertexAttrib(FaceCorner.slot) + instanceAttribFloat1(BatchInstance.base.name) }) {
                    Placement(modelMatrix().matrix, instanceAttribFloat1(BodyInstance.first.name).toInt1(), 1f.const)
                }
                val model by placement.model
                val world by model * float4Value(vertexAttrib(FaceCorner.position), 1f.const)
                val normal by (model * float4Value(vertexAttrib(FaceCorner.normal), 0f.const)).xyz
                val face by placement.first + vertexAttrib(FaceCorner.face).toInt1()
                id.input set face
                diffuse.input set AMBIENT.const + KEY_SHARE.const * max(dot(normal, key), 0f.const) +
                    HEAD_SHARE.const * max(dot(normal, toEye), 0f.const)
                turned.input set normal
                place.input set world.xyz
                // A body the batch leaves out covers nothing there: it is drawn alone. A face of another layer is in another draw.
                val drawn = if (batched) {
                    world
                } else {
                    val back = float1Var(instanceAttribFloat1(BodyInstance.back.name))
                    putBack(float3Var(world.xyz), LineSight(sight.eye, sight.toEye, sight.parallel, back))
                }
                outPosition set mix(OUTSIDE.const, cameraData().viewProjMat * drawn, placement.shown * takenBy(reads, face))
            }
        }
        fragmentStage {
            main {
                if (layer == LayerPass.FADED_DEPTH) {
                    colorOutput(float3Value(0f, 0f, 0f), 0f.const)
                    return@main
                }
                val (marked, own) = litFace(
                    states,
                    id.output,
                    sight,
                    Surface(normalize(turned.output), place.output, diffuse.output),
                    blackLevel,
                )
                val shows by own * reads.opacity
                colorOutput(marked * shows, shows)
            }
        }
    }

/**
 * A dark [colour] lit as a dark grey is, however near black it is, so its faces still read as lit by their turn to the
 * lights: lifted towards the [blackLevel]'s grey, the most for black, none from [DARK_UNTIL] up; and the gloss it shows
 * of the [studio], as a dark plastic does, more as it is seen edge on ([glancing], 1 edge on, 0 square on).
 */
private fun KslScopeBuilder.darkLift(
    colour: KslExprFloat3,
    blackLevel: KslExprFloat1,
    glancing: KslExprFloat1,
    studio: KslExprFloat1,
): Pair<KslExprFloat3, KslExprFloat1> {
    val shade = float1Var(dot(colour, float3Value(LUMA_RED, LUMA_GREEN, LUMA_BLUE)))
    val dark = float1Var(1f.const - min(shade / DARK_UNTIL.const, 1f.const))
    val lifted = float3Var(colour + float3Value(blackLevel, blackLevel, blackLevel) * (dark * dark))
    val edgeOn = float1Var(glancing)
    val gloss =
        float1Var((dark * dark) * (DARK_GLOSS.const + (1f.const - DARK_GLOSS.const) * pow(edgeOn, 5f.const)) * DARK_MIRRORS.const * studio)
    return lifted to gloss
}

/** Where a face is drawn at a fragment: its normal, its place, and the diffuse light it takes, as its corners pass them. */
private class Surface(val normal: KslExprFloat3, val place: KslExprFloat3, val diffuse: KslExprFloat1)

/**
 * Face [id] lit at [surface] as the painter lights it, in its own colour and finish from [states], blended towards its
 * mark; and its own opacity.
 */
private fun KslScopeBuilder.litFace(
    states: KslExpression<KslColorSampler2d>,
    id: KslExprInt1,
    sight: Seen,
    surface: Surface,
    blackLevel: KslExprFloat1,
): Pair<KslExprFloat3, KslExprFloat1> {
    val at by id * TEXELS_PER_FACE.const
    val (x, y) = int1Var(at % STATE_ROW.const) to int1Var(at / STATE_ROW.const)
    val own = float4Var(states.load(int2Value(x, y), 0.const))
    val mark = float4Var(states.load(int2Value(x + 1.const, y), 0.const))
    val glow = float4Var(states.load(int2Value(x + 2.const, y), 0.const))
    val rough = float4Var(states.load(int2Value(x + 3.const, y), 0.const))
    val shine = shine(
        sight,
        surface.normal,
        surface.place,
        round(rough.r * LEVELS.const) / ROUGH_LEVELS.toFloat().const,
    )
    // A metal scatters no light: it shows what it mirrors, and its highlight, in its own colour.
    val metal by glow.a
    val (lifted, gloss) = darkLift(
        own.rgb,
        blackLevel,
        1f.const - max(dot(surface.normal, sight.toEye), 0f.const),
        shine.studio,
    )
    val scattered by lifted * (surface.diffuse * (1f.const - metal) + shine.studio * metal) +
        float3Value(1f, 1f, 1f) * (gloss * (1f.const - metal))
    val highlit by mix(float3Value(1f, 1f, 1f), own.rgb, metal) * shine.highlight
    val lit by min(floor((scattered + highlit + glowing(glow, rough)) * LEVELS.const), float3Value(LEVELS, LEVELS, LEVELS))
    val marked by floor(lit + (mark.rgb * LEVELS.const - lit) * mark.a) / LEVELS.const
    return float3Var(marked) to float1Var(own.a)
}

/** How a face is seen: from where, [parallel] or not, which way is [up] in the view, and the highlight's [halfway] way. */
private class Seen(
    val eye: KslExprFloat3,
    val toEye: KslExprFloat3,
    val parallel: KslExprFloat1,
    val up: KslExprFloat3,
    val halfway: KslExprFloat3,
)

/** What a surface shows of the lights by its finish: its [highlight], and how light the [studio] is where a metal mirrors it. */
private class Shine(val highlight: KslExprFloat1, val studio: KslExprFloat1)

/** The shine of a surface at [place] turned towards [normal], as rough as [roughness] says, seen as [seen] has it. */
private fun KslScopeBuilder.shine(seen: Seen, normal: KslExprFloat3, place: KslExprFloat3, roughness: KslExprFloat1): Shine {
    val turned = float3Var(normal)
    val rough = float1Var(max(roughness, ROUGH_LEAST.const))
    val power = float1Var(POWER_AT_ROUGH.const / (rough * rough * rough * rough))
    // As bright as the painter's at its power, and brighter as it draws in: the same light in a smaller place.
    val strength = float1Var(HIGHLIGHT.const * ((power + 2f.const) / (SHARPNESS + 2f).const))
    val highlight = float1Var(strength * pow(max(dot(turned, seen.halfway), 0f.const), power))
    // The way the surface mirrors the eye's line of sight, and how far above the studio's horizon that points.
    val towards = float3Var(normalize(mix(seen.eye - place, seen.toEye, seen.parallel)))
    val mirrored = float3Var(turned * (2f.const * dot(turned, towards)) - towards)
    val spread = float1Var(mix(HORIZON_SHARP.const, HORIZON_SPREAD.const, rough))
    val above = float1Var(smoothStep(0f.const - spread, spread, dot(mirrored, seen.up)))
    return Shine(highlight, float1Var(mix(STUDIO_BELOW.const, STUDIO_ABOVE.const, above)))
}

/** A clip-space place outside the view, where a quad's corners all go to cover nothing. */
private val OUTSIDE = Vec4f(2f, 2f, 2f, 1f)

/**
 * Edges as the GPU's own lines, one pixel wide, over faces drawn with a polygon depth offset, in the edge
 * colour blended towards the most marked of their faces' marks, opaque as the painter paints them even on a body seen
 * through. An outline of a curved face shows only where one of its triangles faces the eye and the other faces away.
 * Of a body seen through, the edges between two faces turned away are drawn under its faces ([EdgeLayer.BEHIND]) and
 * the rest over them ([EdgeLayer.IN_FRONT]), as the painter orders them.
 * [pulled]: a batch whose lines are culled on the GPU draws only those kept, each instance reading its line from the
 * batch's storage by the index the culling wrote.
 */
internal fun lineShader(batched: Boolean = false, pulled: Boolean = false, faces: LayerPass = LayerPass.EVERY) = KslShader(
    "dittoCAD edges",
    PipelineConfig(blendMode = BlendMode.BLEND_MULTIPLY_ALPHA, cullMethod = CullMethod.NO_CULLING, isWriteDepth = false),
) {
    val edges = uniformFloat3(EDGE_RGB)
    val eye = uniformFloat3(EYE)
    val toEye = uniformFloat3(TO_EYE)
    val parallel = uniformFloat1(PARALLEL)
    val width = uniformFloat1(EDGE_WIDTH)
    val pixels = uniformFloat2(PICTURE_PIXELS)
    val tangentShows = uniformFloat1(TANGENT_SHOWS)
    val reads = layerReads(faces)
    val states = texture2d(FACE_STATES)
    val slots = if (batched) texture2d(SLOTS, isUnfilterable = true) else null
    // A batch's first slot and its lines in storage are each draw's own ([BatchEdges]): one shader draws every batch's.
    val base = if (batched) BatchEdgeBindings(this).base else null
    val pulledFrom = if (pulled && base != null) PulledLines(storage(LINES, scope = MESH), storage(VISIBLE, scope = MESH), base) else null
    // The faces the line is between.
    val (idA, idB) = interStageInt1() to interStageInt1()
    val shows = interStageFloat1(interpolation = KslInterStageInterpolation.Flat)
    // Across the strip as the screen has it: a strip as wide in pixels at both ends is no flat strip in space.
    val across = interStageFloat1(interpolation = KslInterStageInterpolation.NoPerspective)
    vertexStage {
        main {
            val line = lineOf(this@vertexStage, pulledFrom)
            // A batch's line is placed by its body's slot, and draws every edge (layer 0).
            // A line pulled from storage has its slot whole already ([lineAt]); one drawn as an instance has its place.
            val placement = linePlacement(this@vertexStage, slots, base?.takeIf { pulledFrom == null }, line, reads)
            val model by placement.model
            // This corner's end of its line, and the line's other end.
            val side by vertexAttrib(LineQuad.side)
            val atEnd by step(1.5f.const, abs(side))
            val placedAt by model * float4Value(mix(line.at, line.other, atEnd), 1f.const)
            val at by placedAt.xyz
            val turnA by (model * float4Value(line.turnA, 0f.const)).xyz
            val turnB by (model * float4Value(line.turnB, 0f.const)).xyz
            val layer by if (slots != null) 0f.const else vertexAttrib(LineQuad.layer)
            idA.input set faceId(placement.first, line.faceA)
            idB.input set faceId(placement.first, line.faceB)
            val other by (model * float4Value(mix(line.other, line.at, atEnd), 1f.const)).xyz
            // Which way each face turns is asked once for the whole line, from its middle, the same at both its ends: asked
            // at each end, a line on the turn showed at one end and not the other, and its strip ran from that end to
            // wherever a line not shown is put, a long stray line across the picture (report 188).
            val middle by mix(eye - (at + other) * 0.5f.const, toEye, parallel)
            // An outline shows where it outlines its face begin the eye; an edge always, in its layer.
            val facesA by 1f.const - step(dot(turnA, middle), 0f.const)
            val facesB by 1f.const - step(dot(turnB, middle), 0f.const)
            // An outline, an edge, or an edge between faces that meet smoothly, which shows as much as the look says.
            val tangent by step((TANGENT_EDGE - 0.5f).const, line.kind)
            val outline by line.kind * (1f.const - tangent)
            shows.input set mix(1f.const, tangentShows, tangent)
            val behind by behindOwnBody(turnA, turnB, mix(eye - at, toEye, parallel), mix(eye - other, toEye, parallel))
            // Layer 0 takes every edge but those its own body hides, 1 those behind, 2 those in front.
            val inFront by max(max(facesA, facesB), outline)
            val inLayer by mix(1f.const - behind, 1f.const - abs(inFront - (layer - 1f.const)), step(0.5f.const, layer))
            val shown by mix(1f.const, abs(facesA - facesB), outline) * inLayer * placement.shown
            val camera = cameraData()
            val sight = LineSight(eye, toEye, parallel, lineBack(this@vertexStage, slots, outline))
            val (here, there) = sight.ends(this, camera.viewProjMat, at, other)
            val strip = strip(here, there, side, Drawn(width, pixels, camera.clipNear))
            across.input set strip.across
            outPosition set mix(OUTSIDE.const, strip.placed, shown * strip.inFront * step(0.001f.const, shows.input))
        }
    }
    fragmentStage {
        main {
            val (a, b) = idA.output to idB.output
            colorOutput(edgeColour(states, a, b, edges), cover(width, across.output) * shows.output * linesShown(states, a, b, reads))
        }
    }
}

/**
 * Where [line] is drawn and what its body says of itself: by its body's slot in [slots] where it is of a batch, its slot
 * counted from [base] where that is given (a line pulled from storage has its slot whole), else by the model matrix; and
 * drawn only where a draw of [reads]' layer takes it ([lineTakenBy]).
 */
private fun KslScopeBuilder.linePlacement(
    stage: KslVertexStage,
    slots: KslExpression<KslColorSampler2d>?,
    base: KslExprFloat1?,
    line: LineData,
    reads: LayerReads,
): Placement {
    val placed = placement(slots, { if (base != null) line.slot + base else line.slot }) {
        Placement(with(stage.program) { modelMatrix().matrix }, stage.vertexAttrib(LineQuad.first).toInt1(), 1f.const)
    }
    return lineTakenBy(reads, placed, line)
}

/**
 * [placement] of [line], drawn only where a draw of [reads]' layer takes it: a line is in the faded layer where each face
 * it bounds is, and one of no face is the model's.
 */
private fun KslScopeBuilder.lineTakenBy(reads: LayerReads, placement: Placement, line: LineData): Placement {
    val layers = reads.layers ?: return placement
    val (a, b) = int1Var(faceId(placement.first, line.faceA)) to int1Var(faceId(placement.first, line.faceB))
    val fadedA = float1Var(layers.load(int2Value(a % STATE_ROW.const, a / STATE_ROW.const), 0.const).r)
    val fadedB = float1Var(layers.load(int2Value(b % STATE_ROW.const, b / STATE_ROW.const), 0.const).r)
    // A side of no face, id 0, takes the other's layer.
    val hasA = float1Var(min(a.toFloat1(), 1f.const))
    val hasB = float1Var(min(b.toFloat1(), 1f.const))
    val faded = float1Var(min(mix(fadedB, fadedA, hasA), mix(fadedA, fadedB, hasB)))
    val taken = float1Var(if (reads.layer == LayerPass.MODEL) 1f.const - faded else faded)
    return Placement(placement.model, placement.first, float1Var(placement.shown * taken))
}

/** How far a line is put back ([putBack]): an [outline] a little, and one of a body drawn alone, of no [slots], as its body is. */
private fun KslScopeBuilder.lineBack(
    stage: KslVertexStage,
    slots: KslExpression<KslColorSampler2d>?,
    outline: KslExprFloat1,
): KslExprFloat1 {
    val ofOutline = float1Var(outline * OUTLINE_BACK.const)
    return if (slots != null) ofOutline else ofOutline + stage.vertexAttrib(LineQuad.back)
}

/** Where the eye is, the way to it in a parallel view, whether the view is parallel, and how far [putBack] puts back. */
private class LineSight(val eye: KslExprFloat3, val toEye: KslExprFloat3, val parallel: KslExprFloat1, val back: KslExprFloat1) {
    /** A line's ends [at] and [other], each put back ([putBack]), as [viewProj] places them. */
    fun ends(scope: KslScopeBuilder, viewProj: KslExprMat4, at: KslExprFloat3, other: KslExprFloat3): Pair<KslExprFloat4, KslExprFloat4> =
        with(scope) {
            // Held first as values of their own: an expression used at both ends was written after its first use.
            val held = LineSight(eye, toEye, parallel, float1Var(back))
            val placing = mat4Var(viewProj)
            float4Var(placing * putBack(at, held)) to float4Var(placing * putBack(other, held))
        }
}

/**
 * [at] put back from the eye along its own sight line, [LineSight.back] of how far it is: where an outline ends on a face in
 * front, as a hole's wall at its rim, that face hides its end, where the faces' depth offset let a dark dot of it
 * through. Where it is drawn on the screen is the same.
 */
private fun KslScopeBuilder.putBack(at: KslExprFloat3, sight: LineSight): KslExprFloat4 {
    val far = float1Var(length(at - sight.eye))
    val away = float3Var(mix(at - sight.eye, sight.toEye * (0f.const - far), sight.parallel))
    return float4Var(float4Value(at + away * sight.back, 1f.const))
}

/** The id of face number [face] of a body whose first face's id is [first]; -1 is none: id 0, the background's, unmarked. */
private fun KslScopeBuilder.faceId(first: KslExprInt1, face: KslExprFloat1): KslExprInt1 {
    val number = float1Var(face)
    return (first + number.toInt1()) * step(0f.const, number).toInt1()
}

/**
 * [edges] blended towards the more marked of the marks of faces [idA] and [idB] in [states], the first on a tie, by
 * that mark's edge weight.
 */
private fun KslScopeBuilder.edgeColour(
    states: KslExpression<KslColorSampler2d>,
    idA: KslExprInt1,
    idB: KslExprInt1,
    edges: KslExprFloat3,
): KslExprFloat3 {
    // A face's mark, its colour and its weight on the face, with its weight on the edges as a fifth number.
    fun markOf(id: KslExprInt1): Pair<KslExprFloat4, KslExprFloat1> {
        val at = int1Var(id * TEXELS_PER_FACE.const)
        val (x, y) = int1Var(at % STATE_ROW.const) to int1Var(at / STATE_ROW.const)
        return float4Var(states.load(int2Value(x + 1.const, y), 0.const)) to float4Var(states.load(int2Value(x + 3.const, y), 0.const)).y
    }
    val (markA, edgeA) = markOf(idA)
    val (markB, edgeB) = markOf(idB)
    val toB = float1Var(1f.const - step(markB.a, markA.a))
    val mark = float4Var(mix(markA, markB, toB))
    val weight = float1Var(mix(edgeA, edgeB, toB))
    return floor(edges * LEVELS.const + (mark.rgb * LEVELS.const - edges * LEVELS.const) * weight) / LEVELS.const
}

/**
 * How much the lines of faces [idA] and [idB] show, by [states]: the less of the two, a face fading out showing its lines
 * as little as itself, and as much as what [reads]' draw hides. None, id 0, shows them whole.
 */
private fun KslScopeBuilder.linesShown(
    states: KslExpression<KslColorSampler2d>,
    idA: KslExprInt1,
    idB: KslExprInt1,
    reads: LayerReads,
): KslExprFloat1 {
    fun shownOf(id: KslExprInt1): KslExprFloat1 {
        val at = int1Var(id * TEXELS_PER_FACE.const)
        val (x, y) = int1Var(at % STATE_ROW.const) to int1Var(at / STATE_ROW.const)
        return float4Var(states.load(int2Value(x + 3.const, y), 0.const)).a
    }
    return float1Var(min(shownOf(idA), shownOf(idB)) * reads.opacity)
}

/** An end of a grid line: its place and the line's colour. */
internal object GridCorner : Struct("GridCorner", MemoryLayout.TightlyPacked) {
    val at = float3("attrPosition")
    val colour = float4("attrColour")

    /** The line's other end, and which side of the line this corner stands on, as [LineQuad.side] has it. */
    val other = float3("attrOther")
    val side = float1("attrSide")

    /** How many times as far as the first ring's the line's ring reaches ([dittocad.viewport.GridLine.spread]). */
    val spread = float1("attrSpread")
}

/** How lines are drawn in a picture: how wide, in its pixels; its size in them; and how far the camera's near plane is. */
private data class Drawn(val width: KslExprFloat1, val pixels: KslExprFloat2, val nearPlane: KslExprFloat1)

/**
 * A corner of a line's strip: where it is on the screen, how far across the line, whether the line is in front of the
 * eye, and how far along the line towards its other end this end was moved to come in front of the eye (0: not at all).
 */
private class Strip(val placed: KslExprFloat4, val across: KslExprFloat1, val inFront: KslExprFloat1, val moved: KslExprFloat1)

/**
 * This corner of the strip of two triangles a line is drawn as: the line from [here], this corner's end, to [there], its
 * other end, both as the camera places them; [side] as [LineQuad.side] has it; [drawn] how lines are drawn. The strip is the line's width and [LINE_FADE] more each side, square to the line as the
 * screen has it, so a line is as wide wherever and however it runs.
 */
private fun KslScopeBuilder.strip(here: KslExprFloat4, there: KslExprFloat4, side: KslExprFloat1, drawn: Drawn): Strip {
    val (width, pixels, nearPlane) = drawn
    // An end behind the eye is drawn from where the line comes in front of it: it has no place on the screen. That is
    // where the line passes the camera's near plane, no nearer: at the eye itself a strip's width is too small beside
    // where it is for the numbers to hold, and the line thins away to nothing.
    val near = float1Var(clamp(nearPlane, LINE_NEAR.const, LINE_NEAR_MOST.const))
    val apart = float1Var(there.w - here.w)
    val run = float1Var(apart + step(abs(apart), 1e-9f.const))
    val moved = float1Var(step(here.w, near) * clamp((near - here.w) / run, 0f.const, 1f.const))
    val begin = float4Var(mix(here, there, moved))
    val finish = float4Var(mix(there, here, step(there.w, near) * clamp((there.w - near) / run, 0f.const, 1f.const)))
    // The line as the screen has it, in pixels, and the way square to it there.
    val along = float2Var((finish.xy / finish.w - begin.xy / begin.w) * pixels * 0.5f.const)
    val way = float2Var(along / max(length(along), 1e-6f.const))
    val reach = float1Var(width * 0.5f.const + LINE_FADE.const)
    val aside = float2Var(float2Value(0f.const - way.y, way.x) * sign(side) * reach * 2f.const / pixels)
    return Strip(
        float4Var(float4Value(begin.xy + aside * begin.w, begin.z, begin.w)),
        float1Var(sign(side) * (1f.const - 2f.const * step(1.5f.const, abs(side))) * reach),
        float1Var(1f.const - step(here.w, near) * step(there.w, near)),
        moved,
    )
}

/** All of a grid line near its middle, falling smoothly to none at [share] one of the way to its reach. */
private fun KslScopeBuilder.smoothFade(share: KslExprFloat1): KslExprFloat1 {
    val left = float1Var(1f.const - clamp(share, 0f.const, 1f.const))
    return float1Var(left * left * (3f.const - 2f.const * left))
}

// How far the ring inside a grid's ring reaches, as a share of how far it does.
private const val RING_INSIDE = 1f / dittocad.viewport.GridLines.RING

/**
 * The share of a pixel a line [width] pixels wide covers, [across] being how far the pixel is across the line's strip
 * from its middle: whole within the line, fading over a pixel at each edge. How far that is in pixels is read from how
 * [across] changes from pixel to pixel, so the line is as wide and as soft whatever size the strip came out on the
 * screen.
 */
private fun KslScopeBuilder.cover(width: KslExprFloat1, across: KslExprFloat1): KslExprFloat1 {
    val perPixel = float1Var(length(float2Value(dpdx(across), dpdy(across))))
    return float1Var(clamp(width * 0.5f.const + 0.5f.const - abs(across) / max(perPixel, 1e-6f.const), 0f.const, 1f.const))
}

// How much nearer the eye than where they lie the grid's lines are drawn, as a share of their depth as the picture keeps
// it, nearest the largest (reversed depth): a thousandth.
private const val GRID_NEARER = 1.001f

/**
 * The grid's lines, each a strip [GRID_WIDTH] pixels wide with soft edges, drawn after the opaque model and hidden only
 * where the model is nearer the eye, so the ground shows over what is behind it,
 * in [GRID_FIELD], each ring of coarser lines as [GridCorner.spread] says; without a field, falling with the square of how
 * far they are from [GRID_CENTRE] to nothing at [GRID_REACH].
 */
internal fun gridShader() = KslShader(
    "dittoCAD grid",
    PipelineConfig(
        blendMode = BlendMode.BLEND_PREMULTIPLIED_ALPHA,
        cullMethod = CullMethod.NO_CULLING,
        isWriteDepth = false,
    ),
) {
    val centre = uniformFloat3(GRID_CENTRE)
    val reach = uniformFloat1(GRID_REACH)
    val field = texture2d(GRID_FIELD)
    val fieldX = uniformFloat4(GRID_FIELD_X)
    val fieldY = uniformFloat4(GRID_FIELD_Y)
    val inField = uniformFloat1(GRID_IN_FIELD)
    val width = uniformFloat1(GRID_WIDTH)
    val pixels = uniformFloat2(PICTURE_PIXELS)
    val place = interStageFloat3()
    val colour = interStageFloat4(interpolation = KslInterStageInterpolation.Flat)
    val spread = interStageFloat1(interpolation = KslInterStageInterpolation.Flat)
    // Across the strip as the screen has it: a strip as wide in pixels at both ends is no flat strip in space.
    val across = interStageFloat1(interpolation = KslInterStageInterpolation.NoPerspective)
    vertexStage {
        main {
            val at by vertexAttrib(GridCorner.at)
            val other by vertexAttrib(GridCorner.other)
            colour.input set vertexAttrib(GridCorner.colour)
            spread.input set vertexAttrib(GridCorner.spread)
            val camera = cameraData()
            val here by camera.viewProjMat * float4Value(at, 1f.const)
            val there by camera.viewProjMat * float4Value(other, 1f.const)
            val strip = strip(here, there, vertexAttrib(GridCorner.side), Drawn(width, pixels, camera.clipNear))
            // Where this corner is on the line, which is not its own end where that end lies behind the eye.
            place.input set mix(at, other, strip.moved)
            across.input set strip.across
            // A shade nearer the eye than where it lies, so a face lying on the ground, as a part standing on it has, shows
            // the lines over it rather than in and out of them.
            val placed = float4Var(strip.placed)
            val nearer = float4Var(float4Value(placed.x, placed.y, placed.z * GRID_NEARER.const, placed.w))
            outPosition set mix(OUTSIDE.const, nearer, strip.inFront)
        }
    }
    fragmentStage {
        main {
            // A ring's lines fade out at its own reach, and come in as the ring inside it fades: none inside the first.
            val away by length(place.output - centre)
            val outer by reach * spread.output
            val inner by step(1.5f.const, spread.output) * smoothFade(away / (outer * RING_INSIDE.const))
            val here by float4Value(place.output, 1f.const)
            val shown by field.sample(float2Value(dot(fieldX, here), dot(fieldY, here))).r
            val ringed by smoothFade(away / outer) * (1f.const - inner) * shown
            val alone by max(1f.const - (away / reach) * (away / reach), 0f.const)
            val alpha by colour.output.a * mix(alone, ringed, inField) * cover(width, across.output)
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

/**
 * A sheet showing a picture, [SHEET_PICTURE], as it is, unlit and from both sides, [SHEET_COLOUR] laid over it by its
 * alpha: in depth with the model, or before all of it where [overFaded].
 */
internal fun imageShader(overFaded: Boolean) = KslShader(
    "dittoCAD images",
    PipelineConfig(
        blendMode = BlendMode.BLEND_PREMULTIPLIED_ALPHA,
        cullMethod = CullMethod.NO_CULLING,
        depthTest = if (overFaded) DepthCompareOp.ALWAYS else PipelineConfig().depthTest,
        isWriteDepth = false,
    ),
) {
    val colour = uniformFloat4(SHEET_COLOUR)
    val picture = texture2d(SHEET_PICTURE)
    val at = interStageFloat2("at")
    vertexStage {
        main {
            at.input set vertexAttrib(ImageCorner.at)
            outPosition set cameraData().viewProjMat * float4Value(vertexAttrib(ImageCorner.position), 1f.const)
        }
    }
    fragmentStage {
        main {
            val seen = float4Var(picture.sample(at.output))
            colorOutput(mix(seen.rgb, colour.rgb * seen.a, colour.a), seen.a)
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

/**
 * The opaque faces' ids, nearest the eye at each pixel, into an integer texture: which face is seen where; of meshes
 * drawn under a placement that [reflects], where it does.
 */
internal fun seenShader(batched: Boolean = false, reflects: Boolean = false) =
    KslShader("dittoCAD seen faces", PipelineConfig(blendMode = BlendMode.DISABLED, cullMethod = backFaces(reflects))) {
        val slots = if (batched) texture2d(SLOTS, isUnfilterable = true) else null
        val id = interStageInt1()
        vertexStage {
            main {
                val placement = placement(slots, { vertexAttrib(FaceCorner.slot) + instanceAttribFloat1(BatchInstance.base.name) }) {
                    Placement(modelMatrix().matrix, instanceAttribFloat1(BodyInstance.first.name).toInt1(), 1f.const)
                }
                id.input set placement.first + vertexAttrib(FaceCorner.face).toInt1()
                val placed by cameraData().viewProjMat * placement.model * float4Value(vertexAttrib(FaceCorner.position), 1f.const)
                outPosition set mix(OUTSIDE.const, placed, placement.shown)
            }
        }
        fragmentStage {
            main {
                intOutput(int4Value(id.output, 0.const, 0.const, 0.const))
            }
        }
    }

/**
 * Each opaque face's glow alone, its colour as strong as its intensity, and black where a face glows not, so a face in
 * front still hides a glow behind it: what bloom spreads round what glows, and nothing lit, no highlight nor edge. Of
 * meshes drawn under a placement that [reflects], where it does.
 */
internal fun glowShader(batched: Boolean = false, reflects: Boolean = false) =
    KslShader("dittoCAD glow", PipelineConfig(blendMode = BlendMode.DISABLED, cullMethod = backFaces(reflects))) {
        val states = texture2d(FACE_STATES)
        val slots = if (batched) texture2d(SLOTS, isUnfilterable = true) else null
        val id = interStageInt1()
        vertexStage {
            main {
                val placement = placement(slots, { vertexAttrib(FaceCorner.slot) + instanceAttribFloat1(BatchInstance.base.name) }) {
                    Placement(modelMatrix().matrix, instanceAttribFloat1(BodyInstance.first.name).toInt1(), 1f.const)
                }
                id.input set placement.first + vertexAttrib(FaceCorner.face).toInt1()
                val placed by cameraData().viewProjMat * placement.model * float4Value(vertexAttrib(FaceCorner.position), 1f.const)
                outPosition set mix(OUTSIDE.const, placed, placement.shown)
            }
        }
        fragmentStage {
            main {
                val at by id.output * TEXELS_PER_FACE.const
                val (x, y) = int1Var(at % STATE_ROW.const) to int1Var(at / STATE_ROW.const)
                val glow = float4Var(states.load(int2Value(x + 2.const, y), 0.const))
                val rough = float4Var(states.load(int2Value(x + 3.const, y), 0.const))
                colorOutput(glowing(glow, rough), 1f.const)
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

// How far an outline is put back from the eye, as a share of how far it is from it.
private const val OUTLINE_BACK = 0.002f

/**
 * How far a body that gives way ([dittocad.viewport.SceneBody.givesWay]) is put back, as a share of how far it is: past
 * any other meshing of the same surface, and too little to see where it stands apart.
 */
internal const val GIVES_WAY_BACK = 0.01f
