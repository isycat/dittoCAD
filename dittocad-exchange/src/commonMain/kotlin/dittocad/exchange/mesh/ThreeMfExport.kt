package dittocad.exchange.mesh

/**
 * 3MF (3MF Consortium core specification): a package of the model's XML in millimetres, each volume an object of its own
 * with its points and triangles, built once at its place. Its metadata say what wrote it, when, and how close the
 * triangles come to the exact surfaces.
 */
object ThreeMfExport {
    /** The package for [meshes] of the part [name], meshed within [chord] millimetres, stamped [timestamp] (ISO 8601). */
    fun write(name: String, meshes: List<SolidMesh>, chord: Double, timestamp: String): ByteArray = Zip.stored(
        listOf(
            "[Content_Types].xml" to CONTENT_TYPES,
            "_rels/.rels" to RELATIONSHIPS,
            "3D/3dmodel.model" to model(name, meshes, chord, timestamp),
        ).map { (path, text) -> path to text.encodeToByteArray() },
    )

    private fun model(name: String, meshes: List<SolidMesh>, chord: Double, timestamp: String) = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<model unit="millimeter" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">""")
        appendLine("""  <metadata name="Title">${escaped(name)}</metadata>""")
        appendLine("""  <metadata name="Application">dittoCAD</metadata>""")
        appendLine("""  <metadata name="CreationDate">${escaped(timestamp)}</metadata>""")
        appendLine("""  <metadata name="Description">Meshed within $chord mm of the exact surfaces</metadata>""")
        appendLine("""  <resources>""")
        meshes.forEachIndexed { index, mesh ->
            appendLine("""    <object id="${index + 1}" type="model" name="${escaped(mesh.name)}">""")
            appendLine("""      <mesh>""")
            appendLine("""        <vertices>""")
            mesh.points.forEach { appendLine("""          <vertex x="${it.x}" y="${it.y}" z="${it.z}"/>""") }
            appendLine("""        </vertices>""")
            appendLine("""        <triangles>""")
            for (t in mesh.triangles.indices step CORNERS) {
                val (a, b, c) = Triple(mesh.triangles[t], mesh.triangles[t + 1], mesh.triangles[t + 2])
                appendLine("""          <triangle v1="$a" v2="$b" v3="$c"/>""")
            }
            appendLine("""        </triangles>""")
            appendLine("""      </mesh>""")
            appendLine("""    </object>""")
        }
        appendLine("""  </resources>""")
        appendLine("""  <build>""")
        meshes.indices.forEach { appendLine("""    <item objectid="${it + 1}"/>""") }
        appendLine("""  </build>""")
        appendLine("""</model>""")
    }

    private fun escaped(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private const val CORNERS = 3

    private const val CONTENT_TYPES = """<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/>
</Types>
"""

    private const val RELATIONSHIPS = """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Target="/3D/3dmodel.model" Id="rel0" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/>
</Relationships>
"""
}
