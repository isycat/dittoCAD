package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Material
import dittocad.model.document.Part

internal class Colouring(val shown: Map<BodyId, BodyMaterials>, val given: Map<BodyId, BodyColours>)

// Each part keeps the last evaluation's colours and the volumes that read each choice.
internal class ColoursKept {
    private var bodies = emptyMap<BodyId, Volume>()
    private var files = emptyMap<BodyId, BodyColours>()
    private var last = Colouring(emptyMap(), emptyMap())
    private val creators = LinkedHashMap<FeatureId, MutableSet<BodyId>>()
    private var answering: MutableMap<FaceName, MutableSet<BodyId>>? = null
    private val choices = LinkedHashMap<FaceName, MutableMap<FeatureId, Material>>()
    var coloured = 0L
        private set

    fun of(part: Part, now: Map<BodyId, Volume>, colours: Map<BodyId, BodyColours>, previous: Part?, edited: FeatureId?): Colouring {
        val changed = now.changedKeysSince(bodies)
        val painted = colours.changedKeysSince(files)
        val result = if (previous == null || changed == null || painted == null) {
            whole(part, now, colours)
        } else {
            val replaced = changed.filter { now[it] !== bodies[it] }
            val affected = painted.filterTo(LinkedHashSet()) { colours[it] !== files[it] }
            affected += replaced
            if (edited != null) revise(previous.featureOrNull(edited), part.featureOrNull(edited), affected)
            replaced.forEach { id ->
                bodies[id]?.let { index(id, it, adding = false) }
                now[id]?.let { index(id, it, adding = true) }
            }
            val given = last.given.updating(affected) { id -> colours[id]?.takeIf { id in now } }
            val shown = last.shown.updating(affected) { id -> now[id]?.let { material(part, id, it, given[id]) } }
            Colouring(shown, given)
        }
        bodies = now
        files = colours
        last = result
        return result
    }

    /** Apply the same material choices without retaining provisional solids in the face index. */
    fun preview(part: Part, now: Map<BodyId, Volume>, colours: Map<BodyId, BodyColours>, previous: Part?, edited: FeatureId?): Colouring {
        val changed = now.changedKeysSince(bodies)
        val painted = colours.changedKeysSince(files)
        val before = edited?.let { previous?.featureOrNull(it) }
        val after = edited?.let(part::featureOrNull)
        val same = before?.material == after?.material && before?.faceMaterials == after?.faceMaterials
        val reusable = previous != null && same
        if (!reusable || changed == null || painted == null) return ColoursKept().of(part, now, colours, null, null)
        val affected = (changed + painted).toSet()
        val given = last.given.updating(affected) { id -> colours[id]?.takeIf { id in now } }
        val shown = last.shown.updating(affected) { id -> now[id]?.let { material(part, id, it, given[id]) } }
        return Colouring(shown, given)
    }

    private fun whole(part: Part, now: Map<BodyId, Volume>, colours: Map<BodyId, BodyColours>): Colouring {
        creators.clear()
        choices.clear()
        part.features.forEach(::choose)
        answering = if (choices.isEmpty()) null else LinkedHashMap()
        val given = colours.filterKeys { it in now }
        val shown = buildMap {
            now.forEach { (id, volume) ->
                index(id, volume, adding = true)
                material(part, id, volume, given[id])?.let { put(id, it) }
            }
        }
        return Colouring(shown, given)
    }

    private fun choose(feature: Feature) = feature.faceMaterials.forEach { (name, material) ->
        choices.getOrPut(FaceName(name), ::LinkedHashMap)[feature.id] = material
    }

    private fun revise(before: Feature?, after: Feature?, affected: MutableSet<BodyId>) {
        val id = after?.id ?: checkNotNull(before).id
        if (before?.material != after?.material) affected += creators[id].orEmpty()
        val old = before?.faceMaterials.orEmpty()
        val new = after?.faceMaterials.orEmpty()
        if (old == new) return
        old.keys.forEach { name ->
            val face = FaceName(name)
            if (choices.getValue(face).apply { remove(id) }.isEmpty()) choices.remove(face)
        }
        after?.let(::choose)
        val names = answering ?: LinkedHashMap<FaceName, MutableSet<BodyId>>().also { index ->
            bodies.forEach { (body, volume) -> index.indexFaces(body, volume, adding = true) }
            answering = index
        }
        (old.keys + new.keys).forEach { affected += names[FaceName(it)].orEmpty() }
    }

    private fun index(id: BodyId, volume: Volume, adding: Boolean) {
        creators.record(id.creator, id, adding)
        answering?.indexFaces(id, volume, adding)
    }

    private fun MutableMap<FaceName, MutableSet<BodyId>>.indexFaces(id: BodyId, volume: Volume, adding: Boolean) {
        volume.solid.faces.forEach { face -> face.origins.forEach { record(it, id, adding) } }
    }

    private fun <K> MutableMap<K, MutableSet<BodyId>>.record(key: K, id: BodyId, adding: Boolean) {
        if (adding) {
            getOrPut(key, ::LinkedHashSet) += id
        } else {
            val ids = get(key) ?: return
            ids -= id
            if (ids.isEmpty()) remove(key)
        }
    }

    private fun material(part: Part, id: BodyId, volume: Volume, file: BodyColours?): BodyMaterials? {
        coloured++
        val body = part.featureOrNull(id.creator)?.material ?: file?.body?.let(::Material)
        if (body == null && file == null && choices.isEmpty()) return null
        fun chosen(name: FaceName) = choices[name]?.maxByOrNull { part.featurePlaces.getValue(it.key) }?.value
        val faces = buildMap {
            file?.faces?.forEach { (name, colour) -> put(name, Material(colour)) }
            if (choices.isNotEmpty()) {
                volume.solid.faces.forEach { face ->
                    (chosen(face.name) ?: face.origins.firstNotNullOfOrNull(::chosen))?.let { put(face.name, it) }
                }
            }
        }
        return BodyMaterials(body, faces).takeIf { it.isNotEmpty() }
    }

    private fun <V : Any> Map<BodyId, V>.updating(ids: Set<BodyId>, value: (BodyId) -> V?): Map<BodyId, V> {
        val changes = ids.associateWith(value).filter { (id, now) -> this[id] != now }
        return if (changes.isEmpty()) this else edited(changes)
    }
}
