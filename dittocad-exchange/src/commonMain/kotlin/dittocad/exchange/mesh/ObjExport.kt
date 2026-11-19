package dittocad.exchange.mesh

/**
 * Wavefront OBJ: text, each volume an object of its own (`o`) with its points (`v`) and triangles (`f`, counted from 1
 * across the file). OBJ has no units; its first lines say the unit the numbers count in and how finely the triangles
 * were made.
 */
object ObjExport {
    /** The file for [meshes] of the part [name], meshed as fine as [fineness], its numbers in [unit]. */
    fun write(name: String, meshes: List<SolidMesh>, fineness: MeshFineness, unit: MeshUnit = MeshUnit.MILLIMETRE): ByteArray =
        buildString {
            val scale = 1.0 / unit.millimetres
            appendLine("# dittoCAD $name")
            appendLine("# ${unit.plural}, ${fineness.said}")
            var first = 1
            meshes.forEach { mesh ->
                appendLine("o ${mesh.name.replace('\n', ' ')}")
                mesh.points.forEach { appendLine("v ${it.x * scale} ${it.y * scale} ${it.z * scale}") }
                for (t in mesh.triangles.indices step CORNERS) {
                    appendLine("f ${first + mesh.triangles[t]} ${first + mesh.triangles[t + 1]} ${first + mesh.triangles[t + 2]}")
                }
                first += mesh.points.size
            }
        }.encodeToByteArray()

    private const val CORNERS = 3
}
