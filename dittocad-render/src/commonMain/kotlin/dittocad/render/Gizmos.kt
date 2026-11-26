package dittocad.render

import de.fabmax.kool.math.Vec2i
import de.fabmax.kool.math.Vec3f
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
import de.fabmax.kool.scene.Camera
import de.fabmax.kool.scene.Mesh
import de.fabmax.kool.scene.Node
import de.fabmax.kool.scene.vertexAttrib
import de.fabmax.kool.util.Color
import de.fabmax.kool.util.MemoryLayout
import de.fabmax.kool.util.Struct
import dittocad.kernel.math.Vec3
import dittocad.viewport.Gizmo
import dittocad.viewport.GizmoPart
import dittocad.viewport.Rgb
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A corner of the move handle's triangles: its place in the handle's units, its normal and its colour with alpha. */
internal object GizmoCorner : Struct("GizmoCorner", MemoryLayout.TightlyPacked) {
    val position = float3("attrPosition")
    val normal = float3("attrNormal")
    val colour = float4("attrColour")
}

/** Where the move handle stands, its origin, and its scale, millimetres a unit, as the shader places it. */
internal const val GIZMO_PLACE = "uGizmoPlace"

/**
 * The move handle drawn as a thing in the model, lit by its turn to the eye: its parts cover each other pixel by pixel by
 * how near the eye each is, in a picture of its own ([GizmoPass]) whose depth holds the handle alone. A part's alpha
 * fades it.
 */
internal fun gizmoShader() = KslShader(
    "dittoCAD move handle",
    PipelineConfig(blendMode = BlendMode.BLEND_PREMULTIPLIED_ALPHA, cullMethod = CullMethod.NO_CULLING, isWriteDepth = true),
) {
    val place = uniformFloat4(GIZMO_PLACE)
    val normal = interStageFloat3()
    val world = interStageFloat3()
    val colour = interStageFloat4()
    vertexStage {
        main {
            val at = float3Var(place.xyz + vertexAttrib(GizmoCorner.position) * place.w)
            world.input set at
            normal.input set vertexAttrib(GizmoCorner.normal)
            colour.input set vertexAttrib(GizmoCorner.colour)
            outPosition set cameraData().viewProjMat * float4Value(at, 1f.const)
        }
    }
    fragmentStage {
        main {
            val toEye = float3Var(normalize(cameraData().position - world.output))
            val lit = GIZMO_AMBIENT.const + (1f.const - GIZMO_AMBIENT.const) * abs(dot(normalize(normal.output), toEye))
            colorOutput(colour.output.rgb * lit * colour.output.a, colour.output.a)
        }
    }
}

/** The move handle's node: its mesh made again only when its parts change, placed anew each frame. */
internal class GizmoNode : Node("move handle") {
    private val shader = gizmoShader()
    private var mesh: Mesh<GizmoCorner>? = null
    private var parts: List<GizmoPart>? = null

    /** How many times its mesh has been made: once for each change of its parts, never for a frame that only moves it. */
    var builds = 0
        private set

    /** Shows [gizmo], or nothing where it is null. */
    fun show(gizmo: Gizmo?) {
        isVisible = gizmo != null
        gizmo ?: return
        if (gizmo.parts != parts) {
            mesh?.let {
                removeNode(it)
                it.release()
            }
            mesh = meshOf(gizmo.parts).also(::addNode)
            parts = gizmo.parts
            builds++
        }
        val (x, y, z) = gizmo.origin.toVec3f().let { Triple(it.x, it.y, it.z) }
        shader.bindUniformFloat4(GIZMO_PLACE).set(Vec4f(x, y, z, gizmo.scale.toFloat()))
    }

    private fun meshOf(parts: List<GizmoPart>) = Mesh(GizmoCorner, name = "move handle").apply {
        val solid = Solid()
        // The squares last: drawn after the arrows, each blends over what of the handle is behind it.
        parts.sortedBy { it is GizmoPart.Square }.forEach { solid.add(it) }
        solid.corners.forEach { (at, normal, colour) ->
            geometry.addVertex {
                set(GizmoCorner.position, at.toVec3f())
                set(GizmoCorner.normal, normal.toVec3f())
                set(GizmoCorner.colour, colour)
            }
        }
        solid.corners.indices.forEach { geometry.addIndex(it) }
        shader = this@GizmoNode.shader
    }
}

/** The move handle's own picture, as [GizmoPass] draws it, laid over the model's as it is shown ([pictureShader]). */
internal const val GIZMO_PICTURE = "tGizmoPicture"

/**
 * The move handle's own picture: drawn apart from the model with [GIZMO_SAMPLES] samples a pixel whatever smoothing the
 * view has, so its edges are smooth at every setting, into a depth of its own, so its parts cover each other exactly
 * however far the eye is, on a clear background, its colours multiplied by their alpha. Drawn only while the handle shows.
 */
internal class GizmoPass(node: GizmoNode) :
    OffscreenPass2d(
        node,
        AttachmentConfig {
            addColor(TexFormat.RGBA, ClearColorFill(Color(0f, 0f, 0f, 0f)), FilterMethod.LINEAR)
            defaultDepth()
        },
        Vec2i(1, 1),
        "move handle",
        numSamples = GIZMO_SAMPLES,
    ) {
    val picture: Texture2d get() = checkNotNull(colorTexture)

    /** Draws a [width] by [height] picture with [camera]. */
    fun drawAt(width: Int, height: Int, camera: Camera) {
        if (width != this.width || height != this.height) setSize(width, height)
        this.camera = camera
    }
}

/** The move handle's parts as triangles: three corners each, with their normals and colours. */
private class Solid {
    val corners = ArrayList<Triple<Vec3, Vec3, Vec4f>>()

    fun add(part: GizmoPart) {
        val colour = colourOf(part.colour, part.alpha)
        when (part) {
            is GizmoPart.Arrow -> arrow(part, colour)
            is GizmoPart.Square -> square(part, colour)
            is GizmoPart.Cube -> cube(part, colour)
        }
    }

    private fun triangle(a: Vec3, b: Vec3, c: Vec3, colour: Vec4f, normal: Vec3 = ((b - a) cross (c - a)).normalized()) {
        listOf(a, b, c).forEach { corners += Triple(it, normal, colour) }
    }

    private fun quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, colour: Vec4f) {
        triangle(a, b, c, colour)
        triangle(a, c, d, colour)
    }

    /** A round shaft and a cone at its end, along the arrow's axis. */
    private fun arrow(arrow: GizmoPart.Arrow, colour: Vec4f) {
        val axis = arrow.axis.normalized()
        val u = axis.anyPerpendicular().normalized()
        val v = axis cross u
        fun around(step: Int) = (2 * PI * step / ROUND_STEPS).let { u * cos(it) + v * sin(it) }
        val neck = arrow.to - arrow.head
        for (step in 0 until ROUND_STEPS) {
            val (a, b) = around(step) to around(step + 1)
            val half = arrow.shaft / 2
            quad(axis * arrow.from + a * half, axis * neck + a * half, axis * neck + b * half, axis * arrow.from + b * half, colour)
            val rim = arrow.headWidth / 2
            triangle(axis * neck + a * rim, axis * arrow.to, axis * neck + b * rim, colour)
            triangle(axis * neck + a * rim, axis * neck + b * rim, axis * neck, colour, -axis)
        }
    }

    /**
     * A square's fill, and a strip round its edge as solid as its colour, side by side on its plane: the fill only within
     * the strip, never under it, where the two at one depth showed each other by turns as the view turned.
     */
    private fun square(square: GizmoPart.Square, colour: Vec4f) {
        val (a, b, c, d) = square.corners
        val centre = (a + b + c + d) * QUARTER
        val inner = square.corners.map { it + (centre - it).normalized() * square.edge }
        val (innerA, innerB, innerC, innerD) = inner
        quad(innerA, innerB, innerC, innerD, colour)
        square.corners.indices.forEach { index ->
            val next = (index + 1) % square.corners.size
            quad(
                square.corners[index],
                square.corners[next],
                inner[next],
                inner[index],
                Vec4f(colour.x, colour.y, colour.z, colour.w.coerceAtLeast(EDGE_ALPHA)),
            )
        }
    }

    /** A cube about the origin, its faces square to the axes. */
    private fun cube(cube: GizmoPart.Cube, colour: Vec4f) {
        val axes = cube.axes.map { it.normalized() * cube.half }
        axes.indices.forEach { index ->
            val (u, v) = axes.filterIndexed { other, _ -> other != index }
            listOf(1.0, -1.0).forEach { side ->
                val out = axes[index] * side
                quad(out - u - v, out + u - v, out + u + v, out - u + v, colour)
            }
        }
    }
}

/** [rgb] at [alpha], as the shader takes it, its colour not yet multiplied by its alpha. */
private fun colourOf(rgb: Rgb, alpha: Float) = Vec4f(rgb.red / CHANNEL, rgb.green / CHANNEL, rgb.blue / CHANNEL, alpha)

private const val GIZMO_AMBIENT = 0.55f

/** Samples a pixel of the move handle's picture: four, the most every GPU and browser draws with. */
private const val GIZMO_SAMPLES = 4
private const val ROUND_STEPS = 12
private const val QUARTER = 0.25
private const val EDGE_ALPHA = 0.9f
private const val CHANNEL = 255f
