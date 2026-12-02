// It draws meshes, where they are drawn from where they stand.
@file:OptIn(MeshPlacing::class)

package dittocad.render

import de.fabmax.kool.math.Vec3f
import de.fabmax.kool.math.rad
import de.fabmax.kool.modules.ksl.KslShader
import de.fabmax.kool.modules.ksl.KslUnlitShader
import de.fabmax.kool.modules.ksl.blocks.cameraData
import de.fabmax.kool.modules.ksl.blocks.modelMatrix
import de.fabmax.kool.modules.ksl.lang.KslInterStageInterpolation
import de.fabmax.kool.modules.ksl.lang.abs
import de.fabmax.kool.modules.ksl.lang.const
import de.fabmax.kool.modules.ksl.lang.div
import de.fabmax.kool.modules.ksl.lang.dot
import de.fabmax.kool.modules.ksl.lang.float4Value
import de.fabmax.kool.modules.ksl.lang.floor
import de.fabmax.kool.modules.ksl.lang.interStageFloat3
import de.fabmax.kool.modules.ksl.lang.interStageFloat4
import de.fabmax.kool.modules.ksl.lang.plus
import de.fabmax.kool.modules.ksl.lang.rgb
import de.fabmax.kool.modules.ksl.lang.set
import de.fabmax.kool.modules.ksl.lang.times
import de.fabmax.kool.modules.ksl.lang.uniformFloat3
import de.fabmax.kool.pipeline.ClearColorFill
import de.fabmax.kool.pipeline.CullMethod
import de.fabmax.kool.pipeline.PipelineConfig
import de.fabmax.kool.scene.PerspectiveCamera
import de.fabmax.kool.scene.VertexLayouts
import de.fabmax.kool.scene.addColorMesh
import de.fabmax.kool.scene.addMesh
import de.fabmax.kool.scene.geometry.PrimitiveType
import de.fabmax.kool.scene.vertexAttrib
import de.fabmax.kool.util.Color
import de.fabmax.kool.util.MemoryLayout
import de.fabmax.kool.util.Struct
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.drawnAlong
import dittocad.viewport.drawnAt
import de.fabmax.kool.scene.Scene as KoolScene

/** Bits of a face id that one 8-bit channel carries. */
private const val CHANNEL_BITS = 8
private const val CHANNEL_MASK = 0xff
private const val CHANNEL_MAX = 255f

/** The far end of the view's depth range, as a multiple of the camera's distance to its target. */
private const val FAR_REACH = 64.0

/** A face's id as a colour the GPU writes exactly: red, green and blue hold its 24 low bits, high byte first. */
internal fun idColor(id: Int): Color = Color(
    (id shr 2 * CHANNEL_BITS and CHANNEL_MASK) / CHANNEL_MAX,
    (id shr CHANNEL_BITS and CHANNEL_MASK) / CHANNEL_MAX,
    (id and CHANNEL_MASK) / CHANNEL_MAX,
    1f,
)

/** The face id a pixel written with [idColor] holds, from its 8-bit red, green and blue. */
fun idOf(red: Int, green: Int, blue: Int): Int = red shl 2 * CHANNEL_BITS or (green shl CHANNEL_BITS) or blue

internal fun Vec3.toVec3f() = Vec3f(x.toFloat(), y.toFloat(), z.toFloat())

internal fun Rgb.toColor() = Color(red / CHANNEL_MAX, green / CHANNEL_MAX, blue / CHANNEL_MAX, 1f)

/** The edges' colour. */
private val EDGES = Rgb(12, 12, 14)

/** The polygon depth offset of faces, in depth-buffer steps and per unit of depth slope, so a face never covers its own edge. */
private const val FACE_OFFSET = 1f

/** An end of an edge piece's line: its place. */
internal object EdgeEnd : Struct("EdgeEnd", MemoryLayout.TightlyPacked) {
    val at = float3("attrPosition")
}

/** Edges as the GPU's own lines, one pixel wide, in one colour. */
internal fun edgeShader() = KslShader("dittoCAD edges", PipelineConfig(cullMethod = CullMethod.NO_CULLING, isWriteDepth = false)) {
    vertexStage {
        main {
            outPosition set cameraData().viewProjMat * modelMatrix().matrix * float4Value(vertexAttrib(EdgeEnd.at), 1f.const)
        }
    }
    fragmentStage {
        main {
            colorOutput(EDGES.toColor().toVec4f().const.rgb, 1f.const)
        }
    }
}

/** The colour behind the model, as the reference rasterizer clears to. */
private val BACKGROUND = Rgb(30, 32, 36)

/** The reference rasterizer's lighting: a share of a face's colour everywhere, the rest by how squarely it faces the eye. */
private const val AMBIENT = 0.35f
private const val DIFFUSE = 0.65f
private const val TO_LIGHT = "uToLight"

/**
 * Flat shading from the eye, both sides lit: each 8-bit channel is the face's times the light, rounded down, as the
 * reference rasterizer writes it.
 */
internal fun shadingShader() = KslShader(
    "dittoCAD shading",
    PipelineConfig(cullMethod = CullMethod.NO_CULLING, depthBias = FACE_OFFSET, depthBiasSlope = FACE_OFFSET),
) {
    val toLight = uniformFloat3(TO_LIGHT)
    val normal = interStageFloat3(interpolation = KslInterStageInterpolation.Flat)
    val color = interStageFloat4(interpolation = KslInterStageInterpolation.Flat)
    vertexStage {
        main {
            val position by vertexAttrib(VertexLayouts.Position.position)
            normal.input set vertexAttrib(VertexLayouts.Normal.normal)
            color.input set vertexAttrib(VertexLayouts.Color.color)
            outPosition set cameraData().viewProjMat * modelMatrix().matrix * float4Value(position, 1f.const)
        }
    }
    fragmentStage {
        main {
            val light by AMBIENT.const + DIFFUSE.const * abs(dot(normal.output, toLight))
            colorOutput(floor(color.output.rgb * (CHANNEL_MAX.const * light)) / CHANNEL_MAX.const, 1f.const)
        }
    }
}

/**
 * The [scene] on the GPU: its meshes uploaded once, when this is made, and drawn again for every view. Each vertex
 * carries its face's id, so the identity view shows, per pixel, the face nearest the eye.
 */
class GpuScene(val scene: Scene) {
    /** The identity view: every face in the colour of its id, unlit, on id 0. */
    val identities: KoolScene = KoolScene("identities").apply {
        clearColor = ClearColorFill(idColor(0))
        addColorMesh("faces") {
            generate {
                scene.bodies.forEachIndexed { at, body ->
                    body.mesh.faces.forEach { face ->
                        color = idColor(scene.idOf(FaceKey(body.id, face.face)))
                        val first = face.positions.indices.map {
                            vertex(scene.drawnAt(at, face.positions[it]).toVec3f(), scene.drawnAlong(at, face.normals[it]).toVec3f())
                        }
                        face.triangles.toList().chunked(3).forEach { (a, b, c) -> addTriIndices(first[a], first[b], first[c]) }
                    }
                }
            }
            // The reference rasterizer fills both sides of a triangle; so does this view.
            shader = KslUnlitShader {
                color { vertexColor() }
                pipeline { cullMethod = CullMethod.NO_CULLING }
            }
        }
    }

    private val shading = shadingShader()
    private val edging = edgeShader()
    private var toLight by shading.bindUniformFloat3(TO_LIGHT)

    /**
     * The shaded view, as the reference rasterizer shades: each triangle flat, in its face's colour, lit from the eye by
     * its corners' mean normal, on the background.
     */
    val shaded: KoolScene = KoolScene("shaded").apply {
        clearColor = ClearColorFill(BACKGROUND.toColor())
        addColorMesh("faces") {
            generate {
                scene.bodies.forEachIndexed { at, body ->
                    body.mesh.faces.forEach { face ->
                        color = body.colorOf(face.face).toColor()
                        face.triangles.toList().chunked(3).forEach { corners ->
                            val normal = scene.drawnAlong(at, corners.map { face.normals[it] }.reduce(Vec3::plus).normalized()).toVec3f()
                            val (a, b, c) = corners.map { vertex(scene.drawnAt(at, face.positions[it]).toVec3f(), normal) }
                            addTriIndices(a, b, c)
                        }
                    }
                }
            }
            shader = shading
        }
        addMesh(EdgeEnd, name = "edges", primitiveType = PrimitiveType.LINES) {
            scene.bodies.forEachIndexed { body, drawn ->
                drawn.mesh.edges.forEach { edge ->
                    edge.points.zipWithNext().forEach { (from, to) ->
                        fun end(at: Vec3) = geometry.addVertex { set(EdgeEnd.at, scene.drawnAt(body, at).toVec3f()) }
                        geometry.addIndices(end(from), end(to))
                    }
                }
            }
            shader = edging
        }
    }

    /** Points the views at [camera]'s eye, target and field of view, the light at the eye. */
    fun look(camera: Camera) {
        listOf(identities, shaded).forEach { view ->
            (view.camera as PerspectiveCamera).apply {
                setupCamera(position = camera.eye.toVec3f(), up = camera.up.toVec3f(), lookAt = camera.target.toVec3f())
                fovY = camera.fieldOfView.toFloat().rad
                setClipRange((camera.distance / FAR_REACH).toFloat(), (camera.distance * FAR_REACH).toFloat())
            }
        }
        toLight = (camera.eye - camera.target).normalized().toVec3f()
    }
}
