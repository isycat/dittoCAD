package dittocad.ui

import dittocad.exchange.picture.Picture
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.document.ProjectFiles
import dittocad.numbers.withoutFloatNoise
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64

/**
 * Pure CAD-semantic translation for Git paths, YAML attribute diffs, and topological commit-graph lanes.
 * Runs in common code with deterministic insertion-ordered collections and O(1) document map lookups.
 */
object CadGitMapper {
    /**
     * Translates a repository-relative [repoRelativePath] into a CAD-semantic [CadGitItem] using [document] where
     * available and humanized slug fallbacks for deleted or unloaded files.
     */
    fun mapPath(
        repoRelativePath: String,
        projectSubdir: String,
        rootFileName: String = ProjectFiles.ROOT,
        document: Document? = null,
    ): CadGitItem {
        val normalized = repoRelativePath.replace('\\', '/').trimStart('/')
        val prefix = projectSubdir.replace('\\', '/').trim('/').let { if (it.isEmpty()) "" else "$it/" }
        val rel = normalized.removePrefix(prefix)
        val segments = rel.split('/')
        return when {
            prefix.isNotEmpty() && !normalized.startsWith(prefix) -> otherItem(normalized, normalized)
            rel == rootFileName || ('/' !in rel && rel == ProjectFiles.ROOT) -> projectItem(normalized, prefix, rel)
            !rel.endsWith(".${ProjectFiles.EXTENSION}") || segments.size < 2 -> otherItem(normalized, rel)
            else -> mapNestedFile(normalized, segments, document)
        }
    }

    private fun projectItem(normalized: String, prefix: String, rel: String): CadGitItem {
        val title = if (rel == ProjectFiles.ROOT) {
            prefix.trimEnd('/').substringAfterLast('/').ifEmpty { Language.spoken.gitItemProject() }
        } else {
            rel.removeSuffix(".${ProjectFiles.EXTENSION}")
        }
        return CadGitItem(normalized, CadItemKind.PROJECT, title)
    }

    private fun mapNestedFile(normalized: String, segments: List<String>, document: Document?): CadGitItem {
        val fileName = segments.last()
        val parentDir = segments[segments.lastIndex - 1]
        val ancestorDirs = segments.dropLast(2)
        return when (fileName) {
            ProjectFiles.ASSEMBLY -> mapAssembly(normalized, parentDir, ancestorDirs, document)
            ProjectFiles.PART -> mapPart(normalized, parentDir, ancestorDirs, document)
            else -> mapRow(normalized, fileName, parentDir, ancestorDirs, document)
        }
    }

    /**
     * Parses [beforeText] and [afterText] as dittoCAD YAML trees via [DocumentFormat.parse] and returns concise
     * attribute-level [CadPropertyChange] entries. Returns an empty list if neither side parses as YAML.
     */
    fun diffCadYaml(beforeText: String?, afterText: String?): List<CadPropertyChange> {
        val beforeObj = beforeText?.let(::parseTree)
        val afterObj = afterText?.let(::parseTree)
        if (beforeObj == null && afterObj == null) return emptyList()
        val beforeFlat = LinkedHashMap<String, String>()
        val afterFlat = LinkedHashMap<String, String>()
        if (beforeObj != null) flatten(beforeObj, "", beforeFlat)
        if (afterObj != null) flatten(afterObj, "", afterFlat)
        val keys = LinkedHashSet<String>().apply {
            addAll(beforeFlat.keys)
            addAll(afterFlat.keys)
        }
        return keys.mapNotNull { key ->
            val before = beforeFlat[key]
            val after = afterFlat[key]
            val (was, now) = before?.let { said(key, it) } to after?.let { said(key, it) }
            when {
                before == after -> null
                before == null -> CadPropertyChange(key, null, now, PropertyChangeKind.ADDED)
                after == null -> CadPropertyChange(key, was, null, PropertyChangeKind.REMOVED)
                else -> CadPropertyChange(key, was, now, PropertyChangeKind.MODIFIED)
            }
        }
    }

    /**
     * Computes a deterministic topological lane layout for [commits] (newest first) for rendering a compact commit graph.
     */
    fun computeGraphLanes(commits: List<GitCommit>): List<GraphRow> {
        val state = LaneState()
        return commits.map { state.place(it) }
    }

    private class LaneState {
        private val lanes = mutableListOf<String?>()
        private val laneColors = mutableListOf<Int>()
        private var nextColor = 0

        fun place(commit: GitCommit): GraphRow {
            val matching = lanes.indices.filter { lanes[it] == commit.hash }
            val commitLane = matching.firstOrNull() ?: allocate(commit.hash)
            val commitColor = laneColors[commitLane]
            val incoming = collectIncoming(commit.hash, commitLane).filter { matching.isNotEmpty() || it.toLane != commitLane }
            matching.drop(1).forEach { lanes[it] = null }
            val outgoing = routeParents(commit, commitLane, commitColor)
            trimTrailingNulls()
            val active = lanes.indices.filter { lanes[it] != null }
            val maxLane = listOfNotNull(
                commitLane,
                incoming.maxOfOrNull { maxOf(it.fromLane, it.toLane) },
                outgoing.maxOfOrNull { maxOf(it.fromLane, it.toLane) },
            ).maxOrNull() ?: 0
            return GraphRow(commit, commitLane, commitColor, active, incoming, outgoing, maxLane + 1)
        }

        private fun collectIncoming(hash: String, commitLane: Int): List<GraphEdge> = buildList {
            for (i in lanes.indices) {
                val expected = lanes[i] ?: continue
                add(GraphEdge(i, if (expected == hash) commitLane else i, laneColors[i]))
            }
        }

        private fun routeParents(commit: GitCommit, commitLane: Int, commitColor: Int): List<GraphEdge> = buildList {
            if (commit.parents.isEmpty()) {
                addPassThrough(commitLane, skipped = null)
                lanes[commitLane] = null
                return@buildList
            }
            val mergedFrom = routeFirstParent(commit.parents.first(), commitLane, commitColor)
            addPassThrough(commitLane, skipped = mergedFrom)
            for (parent in commit.parents.drop(1)) {
                val target = lanes.indices.firstOrNull { lanes[it] == parent } ?: allocate(parent)
                add(GraphEdge(commitLane, target, laneColors[target]))
            }
        }

        private fun MutableList<GraphEdge>.routeFirstParent(firstParent: String, commitLane: Int, commitColor: Int): Int? {
            val existing = lanes.indices.firstOrNull { it != commitLane && lanes[it] == firstParent }
            return when {
                existing == null -> {
                    lanes[commitLane] = firstParent
                    add(GraphEdge(commitLane, commitLane, commitColor))
                    null
                }
                existing < commitLane -> {
                    lanes[commitLane] = null
                    add(GraphEdge(commitLane, existing, commitColor))
                    null
                }
                else -> {
                    val mergedColor = laneColors[existing]
                    lanes[commitLane] = firstParent
                    lanes[existing] = null
                    add(GraphEdge(commitLane, commitLane, commitColor))
                    add(GraphEdge(existing, commitLane, mergedColor))
                    existing
                }
            }
        }

        private fun MutableList<GraphEdge>.addPassThrough(commitLane: Int, skipped: Int?) {
            for (i in lanes.indices) {
                if (i != commitLane && i != skipped && lanes[i] != null) add(GraphEdge(i, i, laneColors[i]))
            }
        }

        private fun allocate(hash: String): Int {
            val color = nextColor++
            val free = lanes.indexOfFirst { it == null }
            return if (free >= 0) {
                lanes[free] = hash
                laneColors[free] = color
                free
            } else {
                lanes += hash
                laneColors += color
                lanes.lastIndex
            }
        }

        private fun trimTrailingNulls() {
            while (lanes.isNotEmpty() && lanes.last() == null) {
                lanes.removeAt(lanes.lastIndex)
                laneColors.removeAt(laneColors.lastIndex)
            }
        }
    }

    private fun mapAssembly(path: String, dirName: String, ancestors: List<String>, document: Document?): CadGitItem {
        val id = extractId(dirName)?.let(::AssemblyId)
        val live = id?.let { document?.assembliesById?.get(it) }
        val name = live?.name ?: humanizeSlug(dirName)
        val trail = live?.parent?.let { assemblyTrail(document, it) } ?: fallbackTrail(ancestors, document)
        return CadGitItem(path, CadItemKind.ASSEMBLY, name, trail, assemblyId = id)
    }

    private fun mapPart(path: String, dirName: String, ancestors: List<String>, document: Document?): CadGitItem {
        val id = extractId(dirName)?.let(::PartId)
        val live = id?.let { document?.partsById?.get(it) }
        val name = live?.name ?: humanizeSlug(dirName)
        val trail = live?.assembly?.let { assemblyTrail(document, it) } ?: fallbackTrail(ancestors, document)
        return CadGitItem(path, CadItemKind.PART, name, trail, partId = id)
    }

    private fun mapRow(path: String, fileName: String, partDir: String, ancestors: List<String>, document: Document?): CadGitItem {
        val stem = fileName.removeSuffix(".${ProjectFiles.EXTENSION}")
        val partId = extractId(partDir)?.let(::PartId)
        val part = partId?.let { document?.partsById?.get(it) }
        val rowId = extractId(stem)
        val elementId = rowId?.takeIf { it.startsWith("E") }?.let(::ElementId)
        val featureId = rowId?.takeIf { it.startsWith("F") }?.let(::FeatureId)
        val liveName = when {
            elementId != null -> part?.elementsById?.get(elementId)?.name
            featureId != null -> part?.featureOrNull(featureId)?.name
            else -> null
        }
        val partName = part?.name ?: humanizeSlug(partDir)
        val assemblyPath = part?.assembly?.let { assemblyTrail(document, it) } ?: fallbackTrail(ancestors, document)
        val trail = listOfNotNull(assemblyPath, partName).joinToString(" / ").ifEmpty { null }
        return CadGitItem(
            path = path,
            kind = CadItemKind.ELEMENT,
            displayName = liveName ?: humanizeSlug(stem),
            parentPath = trail,
            partId = partId,
            elementId = elementId,
            featureId = featureId,
        )
    }

    private fun otherItem(repoPath: String, displayRelative: String): CadGitItem {
        val name = displayRelative.substringAfterLast('/')
        val parent = displayRelative.substringBeforeLast('/', "").ifEmpty { null }
        return CadGitItem(repoPath, CadItemKind.OTHER, name, parent)
    }

    private fun assemblyTrail(document: Document?, assemblyId: AssemblyId?): String? {
        if (document == null || assemblyId == null) return null
        val names = mutableListOf<String>()
        val seen = LinkedHashSet<AssemblyId>()
        var current: AssemblyId? = assemblyId
        while (current != null && seen.add(current)) {
            val assembly = document.assembliesById[current] ?: break
            names += assembly.name
            current = assembly.parent
        }
        return names.asReversed().joinToString(" / ").ifEmpty { null }
    }

    private fun fallbackTrail(ancestors: List<String>, document: Document?): String? {
        if (ancestors.isEmpty()) return null
        return ancestors.joinToString(" / ") { segment ->
            val id = extractId(segment)
            when {
                id != null && id.startsWith("A") -> document?.assembliesById?.get(AssemblyId(id))?.name ?: humanizeSlug(segment)
                id != null && id.startsWith("P") -> document?.partsById?.get(PartId(id))?.name ?: humanizeSlug(segment)
                else -> humanizeSlug(segment)
            }
        }
    }

    private fun extractId(segment: String): String? = ID_SUFFIX.find(segment)?.groupValues?.get(1)?.uppercase()

    private fun humanizeSlug(segment: String): String {
        val raw = segment.substringBeforeLast('_', segment).ifEmpty { segment }
        return raw.split('-').filter { it.isNotEmpty() }.joinToString(" ")
            .replaceFirstChar(Char::uppercase)
    }

    private fun parseTree(text: String): JsonObject? = runCatching { DocumentFormat.parse(text) }.getOrNull()

    /** [value] as a person reads it: an image's picture by its size, never its file's bytes. */
    private fun said(key: String, value: String): String {
        if (!key.endsWith(PICTURE)) return value
        val picture = runCatching { Base64.Mime.decode(value) }.getOrNull()?.let(Picture::of) ?: return value
        return "${picture.wide} × ${picture.high}, ${(picture.bytes.size + KILOBYTE - 1) / KILOBYTE} kB"
    }

    private const val PICTURE = "definition.picture"
    private const val KILOBYTE = 1000

    private fun flatten(element: JsonElement, prefix: String, out: LinkedHashMap<String, String>) {
        when (element) {
            is JsonObject -> {
                for ((key, value) in element) {
                    val next = if (prefix.isEmpty()) key else "$prefix.$key"
                    flatten(value, next, out)
                }
            }
            is JsonArray -> {
                if (element.all { it is JsonPrimitive || it is JsonNull }) {
                    out[prefix] = element.joinToString(", ", prefix = "[", postfix = "]") { formatPrimitive(it) }
                } else {
                    element.forEachIndexed { index, item ->
                        val label = (item as? JsonObject)?.let { obj ->
                            obj["name"]?.jsonPrimitive?.contentOrNull ?: obj["id"]?.jsonPrimitive?.contentOrNull
                        } ?: index.toString()
                        val next = if (prefix.isEmpty()) "[$label]" else "$prefix[$label]"
                        flatten(item, next, out)
                    }
                }
            }
            is JsonPrimitive -> out[prefix] = formatPrimitive(element)
        }
    }

    private fun formatPrimitive(element: JsonElement): String = when (element) {
        is JsonNull -> "null"
        is JsonPrimitive -> if (element.isString) {
            withoutFloatNoise(element.content)
        } else {
            element.content.takeIf { '.' in it }?.toDoubleOrNull()?.let(Units.shown::number) ?: element.content
        }
        else -> element.toString()
    }

    private val ID_SUFFIX = Regex("_([a-z]+[0-9]+)(?:-[0-9]+)?$", RegexOption.IGNORE_CASE)
}
