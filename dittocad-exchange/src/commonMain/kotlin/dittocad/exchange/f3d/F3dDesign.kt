package dittocad.exchange.f3d

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3

/**
 * One place Fusion's design puts a component: the occurrences from the root's child down to it, [path], each by a key
 * telling it from every other and its component's name; and the motion [placing] from the component's own coordinates
 * to the design's, in centimetres as Fusion models.
 */
class F3dPlacement(val path: List<Pair<String, String>>, val placing: Transform)

/**
 * The structure of a Fusion design as far as it is read: its components by name, where each is placed, and which of
 * the archive's B-rep files hold each one's bodies.
 *
 * Fusion writes its design as a stream of objects ("BulkStream.dat"), each headed by its type's number and its id, and
 * an index of them by class ("MetaStream.dat"): each class by GUID, the ids of its objects. The classes read here are
 * known by their GUIDs, the same in every archive read so far, written from 2020 to 2026: [COMPONENT], whose objects
 * carry the component's name; [OCCURRENCE], one use of a component, carrying a reference to the component used and, where
 * it moves it, a rigid 4 by 4 matrix; [CHILDREN], a component's list of the occurrences in it; and [BREP], naming the B-rep file of a
 * component's bodies; and [PLACED], where the design shows an occurrence now, as joints and moves leave it: its chain of
 * occurrences from the root and the rigid matrix taking the component to the design, which wins over the chain's own
 * matrices where there is one. An object refers to another as a byte 1 then the other's id; which component a B-rep file belongs
 * to is the one object both refer to and no other component does. Nothing else of the design is read.
 */
class F3dDesign(
    /** Each B-rep file's name, and where Fusion places the bodies in it: several places for a component used several times. */
    val placements: Map<String, List<F3dPlacement>>,
    /** The B-rep files a component holds that no occurrence places: kept where they stand. */
    val unplaced: Set<String>,
) {
    companion object {
        const val COMPONENT = "42054630-20A0-40E1-B969-CFE9E742F5C9"
        const val OCCURRENCE = "D4CBC599-0FFB-4d32-BF14-A7F0AFA25013"
        const val CHILDREN = "21F379C8-CAFD-4985-B461-767673A4C502"
        const val BREP = "E8DCB040-6A0E-4AD1-BCF3-1E1AEDD35EE4"
        const val PLACED = "CA12EC7A-FB0A-4045-A429-072D0874B557"

        /** The design the index [meta] and the objects [bulk] describe, or null where they are not what was read before. */
        fun read(meta: ByteArray, bulk: ByteArray): F3dDesign? {
            val classes = DesignIndex.classes(meta)
            val objects = DesignObjects.of(bulk, classes)
            if (objects.isEmpty()) return null
            return DesignTree(objects).design()
        }
    }
}

/** The index of a design's objects: each object's id, the GUID of its class. */
private object DesignIndex {
    private val ENTRY = Regex("[\$%]\u0000\u0000\u0000([0-9A-Fa-f-]{36})")
    private const val MAX_NAMESPACE = 40
    private const val MAX_IDS = 10_000_000

    fun classes(meta: ByteArray): Map<Long, String> {
        val classes = LinkedHashMap<Long, String>()
        for (match in ENTRY.findAll(meta.decodeLatin1())) {
            val guid = match.groupValues[1].uppercase()
            ids(meta, match.range.last + 1)?.forEach { id -> classes.getOrPut(id) { guid } }
        }
        return classes
    }

    /**
     * The ids an entry lists after its GUID, which ends before [at]: its version, its namespace (a length, then the
     * name), then a count and that many 8-byte ids; null where what follows is no entry.
     */
    private fun ids(meta: ByteArray, at: Int): List<Long>? {
        val n = int(meta, at + Int.SIZE_BYTES)?.takeIf { it in 1 until MAX_NAMESPACE } ?: return null
        val listed = at + 2 * Int.SIZE_BYTES + n
        val count =
            int(meta, listed)?.takeIf { it in 0..MAX_IDS && listed + Int.SIZE_BYTES + it * Long.SIZE_BYTES <= meta.size } ?: return null
        return List(count) { k -> long(meta, listed + Int.SIZE_BYTES + k * Long.SIZE_BYTES) }
    }
}

/** The design's objects of the classes read, by id, each object's bytes; an object written in several parts, joined. */
private object DesignObjects {
    private val HEADER = Regex("[\u0002-\u0005]\u0000\u0000\u0000([0-9]{2,5})")
    private val READ = setOf(F3dDesign.COMPONENT, F3dDesign.OCCURRENCE, F3dDesign.CHILDREN, F3dDesign.BREP, F3dDesign.PLACED).map {
        it.uppercase()
    }.toSet()

    fun of(bulk: ByteArray, classes: Map<Long, String>): Map<Long, Pair<String, ByteArray>> {
        val text = bulk.decodeLatin1()
        // A header: a count of digits, then that many digits, the type's number, then the id; an id may start with a digit.
        val headers = HEADER.findAll(text).mapNotNull { m ->
            val digits = bulk[m.range.first].toInt()
            val type = m.groupValues[1].take(digits).takeIf { it.length == digits } ?: return@mapNotNull null
            val idAt = m.range.first + Int.SIZE_BYTES + digits
            int(bulk, idAt)?.let { id -> Triple(m.range.first, type, id.toLong() and UINT) }
        }.toList()
        // Each type's number stands for one class: the one most of its objects' ids are of.
        val typeClass = headers.groupBy { it.second }.mapValues { (_, all) ->
            all.mapNotNull { classes[it.third] }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        }
        val parts = LinkedHashMap<Long, MutableList<ByteArray>>()
        headers.forEachIndexed { k, (start, type, id) ->
            val kind = typeClass[type] ?: return@forEachIndexed
            if (kind !in READ || classes[id] != kind) return@forEachIndexed
            val end = headers.getOrNull(k + 1)?.first ?: bulk.size
            parts.getOrPut(id) { ArrayList() } += bulk.copyOfRange(start, end)
        }
        return parts.mapValues { (id, all) -> classes.getValue(id) to all.reduce { a, b -> a + b } }
    }
}

/** The design's tree, from its objects: components, their occurrences and children, and their B-rep files. */
private class DesignTree(private val objects: Map<Long, Pair<String, ByteArray>>) {
    private fun of(kind: String) = objects.filterValues { it.first == kind.uppercase() }.mapValues { it.value.second }

    private val components = of(F3dDesign.COMPONENT)
    private val occurrences = of(F3dDesign.OCCURRENCE)

    private val names: Map<Long, String> = components.mapValues { (id, bytes) -> nameOf(bytes) ?: "Component $id" }

    /** Each occurrence's component and its matrix. */
    private val uses: Map<Long, Pair<Long, Transform>> = occurrences.mapNotNull { (id, bytes) ->
        val used = references(bytes).filter { it in components }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        // An occurrence where its component stands writes no matrix.
        used?.let { id to (it to (matrixIn(bytes) ?: Transform.IDENTITY)) }
    }.toMap()

    /** Each component's occurrences. */
    private val children: Map<Long, List<Long>> = of(F3dDesign.CHILDREN).values.mapNotNull { bytes ->
        val refs = references(bytes)
        val owner = refs.firstOrNull { it in components } ?: return@mapNotNull null
        owner to refs.filter { it in uses }.distinct()
    }.groupBy({ it.first }, { it.second }).mapValues { (_, lists) -> lists.flatten().distinct() }

    /** Each B-rep file's component: the one sharing a reference with it that no other component makes. */
    private val files: Map<String, Long> = run {
        val refs = components.mapValues { references(it.value).toSet() }
        val counts = refs.values.flatten().groupingBy { it }.eachCount()
        val own = refs.mapValues { (_, r) -> r.filter { counts[it] == 1 }.toSet() }
        of(F3dDesign.BREP).values.mapNotNull { bytes ->
            val file = utf16Strings(bytes).firstOrNull { it.startsWith(BREP_FILE) } ?: return@mapNotNull null
            val r = references(bytes).toSet()
            val owner = own.entries.filter { (_, o) -> o.any { it in r } }.map { it.key }.singleOrNull() ?: return@mapNotNull null
            file to owner
        }.toMap()
    }

    fun design(): F3dDesign? {
        val placed = children.values.flatten().toSet()
        // Where the design shows each chain of occurrences now, by the chain's occurrences below the root.
        val shown = of(F3dDesign.PLACED).values.mapNotNull { bytes ->
            val chain = references(bytes).filter { it in placed }.toSet()
            val matrix = matrixIn(bytes)
            if (chain.isEmpty() || matrix == null) null else chain to matrix
        }.toMap()
        // The root is the component no placed occurrence uses; of several (a component left unused is one too), the one
        // most of the design hangs from.
        val roots = components.keys.filter { c -> uses.none { (o, use) -> use.first == c && o in placed } }
        val root = roots.maxByOrNull { reach(it) } ?: return null
        val at = LinkedHashMap<Long, MutableList<F3dPlacement>>()
        fun walk(component: Long, path: List<Pair<String, String>>, chain: Set<Long>, placing: Transform, depth: Int) {
            at.getOrPut(component) { ArrayList() } += F3dPlacement(path, placing)
            if (depth > MAX_DEPTH) return
            for (occurrence in children[component].orEmpty()) {
                val (child, local) = uses[occurrence] ?: continue
                val key = (path.lastOrNull()?.first?.let { "$it/" } ?: "") + occurrence
                val below = chain + occurrence
                walk(child, path + (key to names.getValue(child)), below, shown[below] ?: (placing after local), depth + 1)
            }
        }
        walk(root, emptyList(), emptySet(), Transform.IDENTITY, 0)
        val placements = files.mapValues { (_, component) -> at[component].orEmpty() }
        return F3dDesign(placements.filterValues { it.isNotEmpty() }, placements.filterValues { it.isEmpty() }.keys)
    }

    /** How many occurrences hang from [component], through any depth. */
    private fun reach(component: Long, depth: Int = 0): Int = if (depth > MAX_DEPTH) {
        0
    } else {
        children[component].orEmpty().sumOf { o -> 1 + (uses[o]?.let { reach(it.first, depth + 1) } ?: 0) }
    }

    private companion object {
        const val BREP_FILE = "BREP."
        const val MAX_DEPTH = 64
    }
}

/** The name an object carries: its last UTF-16 string that is neither a GUID nor a material's or appearance's id. */
private fun nameOf(bytes: ByteArray): String? = utf16Strings(bytes).lastOrNull { s ->
    !GUID.matches(s.trim()) && !s.startsWith("PrismMaterial") && s.isNotBlank()
}?.trim()

private val GUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}[$%\"]?")

/** The strings an object holds, as Fusion writes them: a 4-byte count of UTF-16 units, then the units. */
private fun utf16Strings(bytes: ByteArray): List<String> {
    val out = ArrayList<String>()
    // After the object's header: its type's number (a count of digits, then the digits) and its id.
    var at = Int.SIZE_BYTES + (int(bytes, 0) ?: 0) + Int.SIZE_BYTES
    while (at + Int.SIZE_BYTES <= bytes.size) {
        val n = int(bytes, at) ?: break
        val end = at + Int.SIZE_BYTES + 2 * n
        if (n in 1..MAX_STRING && end <= bytes.size) {
            val chars = CharArray(n) { k -> unit(bytes, at + Int.SIZE_BYTES + 2 * k) }
            if (chars.all { it in ' '..'\uFFFD' && it.code != 0 }) {
                out += chars.concatToString()
                at = end
                continue
            }
        }
        at++
    }
    return out
}

/** Every reference an object makes: a byte 1, then the id it refers to. */
private fun references(bytes: ByteArray): List<Long> =
    (0 until bytes.size - Int.SIZE_BYTES).filter { bytes[it].toInt() == 1 }.mapNotNull { int(bytes, it + 1)?.toLong()?.and(UINT) }

private const val UINT = 0xFFFFFFFFL

/**
 * The first rigid motion an object holds: sixteen doubles, a 4 by 4 matrix by rows, its last row 0 0 0 1 and its first
 * three columns unit vectors; its last column the move, in centimetres.
 */
private fun matrixIn(bytes: ByteArray): Transform? = (0..bytes.size - MATRIX * Long.SIZE_BYTES).asSequence().mapNotNull { at ->
    rigid(DoubleArray(MATRIX) { Double.fromBits(long(bytes, at + it * Long.SIZE_BYTES)) })
}.firstOrNull()

/** The motion the 4 by 4 matrix [m], by rows, is where it is rigid: its last row 0 0 0 1, its columns unit vectors. */
private fun rigid(m: DoubleArray): Transform? {
    val rows = (0 until ROWS).map { r -> Vec3(m[ROW * r], m[ROW * r + 1], m[ROW * r + 2]) }
    val last = (0 until ROW).map { m[ROW * ROWS + it] }
    val columns =
        listOf(Vec3(rows[0].x, rows[1].x, rows[2].x), Vec3(rows[0].y, rows[1].y, rows[2].y), Vec3(rows[0].z, rows[1].z, rows[2].z))
    val rigid = m.all { it.isFinite() } && last == BOTTOM && columns.all { kotlin.math.abs(it.length - 1.0) <= UNIT }
    return if (rigid) Transform(rows[0], rows[1], rows[2], Vec3(m[ROW - 1], m[2 * ROW - 1], m[ROWS * ROW - 1])) else null
}

/** The UTF-16 unit at [at], low byte first. */
private fun unit(bytes: ByteArray, at: Int): Char =
    ((bytes[at].toInt() and BYTE) or ((bytes[at + 1].toInt() and BYTE) shl Byte.SIZE_BITS)).toChar()

private const val MATRIX = 16
private const val ROW = 4
private const val ROWS = 3
private val BOTTOM = listOf(0.0, 0.0, 0.0, 1.0)
private const val UNIT = 1e-9
private const val BYTE = 0xFF
private const val MAX_STRING = 4096

private fun int(bytes: ByteArray, at: Int): Int? = if (at < 0 ||
    at + Int.SIZE_BYTES > bytes.size
) {
    null
} else {
    (0 until Int.SIZE_BYTES).fold(0) { v, k ->
        v or
            ((bytes[at + k].toInt() and BYTE) shl (Byte.SIZE_BITS * k))
    }
}

private fun long(bytes: ByteArray, at: Int): Long =
    (0 until Long.SIZE_BYTES).fold(0L) { v, k -> v or ((bytes[at + k].toLong() and BYTE.toLong()) shl (Byte.SIZE_BITS * k)) }

private fun ByteArray.decodeLatin1(): String = CharArray(size) { (this[it].toInt() and BYTE).toChar() }.concatToString()
