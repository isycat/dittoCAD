package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part

/**
 * How one feature builds on another, as a loop in the order says it: what the reader does with the one it reads,
 * [read] given that one's name, and what change to the reader would stop it, [fix] given the reader's name and that one's.
 */
internal enum class Builds(val read: (String) -> String, val fix: (String, String) -> String) {
    ACTS_ON({ "acts on $it" }, { r, o -> "take $o out of the volumes $r acts on" }),
    MOVES({ "moves a face of $it" }, { r, _ -> "move a face of another volume with $r" }),
    DELETES({ "deletes a face of $it" }, { r, _ -> "delete a face of another volume with $r" }),
    FILLETS({ "fillets edges of $it" }, { r, _ -> "fillet edges of another volume with $r" }),
    CHAMFERS({ "chamfers edges of $it" }, { r, _ -> "chamfer edges of another volume with $r" }),
    LIES_ON({ "lies on a face of $it" }, { r, _ -> "place $r on another face or plane" }),
    EXTRUDES({ "extrudes a face of $it" }, { r, _ -> "unlink $r from the face it extrudes" }),
    READS_FACE({ "reads a face of $it" }, { r, _ -> "link $r to a face of another volume" }),
    COPIES({ "copies $it" }, { r, _ -> "copy another volume with $r" }),
    RUNS_UP_TO({ "runs up to $it" }, { r, _ -> "run $r a set distance" }),
    HOLLOWS({ "hollows $it" }, { r, _ -> "hollow another volume with $r" }),
    TILTS({ "tilts faces of $it" }, { r, _ -> "tilt faces of another volume with $r" }),
    TURNS_ABOUT({ "turns about $it" }, { r, _ -> "turn $r about another edge or line" }),
    MIRRORS_IN({ "mirrors in $it" }, { r, _ -> "mirror $r in another plane" }),
    CUTS_ALONG({ "cuts along $it" }, { r, _ -> "cut along another plane with $r" }),
    DRAFTS_ABOUT({ "drafts about $it" }, { r, _ -> "draft about another plane with $r" }),
    DRAWN_ON({ "is drawn on a face of $it" }, { r, _ -> "draw the sketch $r sweeps on another face or plane" }),
    READS_MOVED({ "reads a face $it moves" }, { _, o -> "move another face with $o" }),
    COMES_AFTER({ "comes after $it, which may change the volume it reads" }, { r, o -> "drag $r above $o" }),
}

/**
 * How the features of [part] build on each other: the first way one reads another by name ([builds]), else through the
 * faces and planes its sketches lie on ([alsoNeeds]), else through a face the other moves, else as what may change a
 * volume it reads before it. What a feature reads and what it moves is worked out once, however many others it is asked
 * of: every fillet of a part comes after every one made before it, and each is asked of each.
 */
internal class HowBuilt(private val part: Part, private val alsoNeeds: (Feature) -> List<FeatureId>) {
    private val readers = LinkedHashMap<FeatureId, Reader>()
    private val moved = LinkedHashMap<FeatureId, Set<FaceReference>>()

    /** How [reader] builds on [read]. */
    fun on(reader: Feature, read: FeatureId): Builds = readers.getOrPut(reader.id) { Reader(reader) }.on(read)

    private fun movedBy(feature: FeatureId): Set<FaceReference> = moved.getOrPut(feature) {
        part.featureOrNull(feature)?.definition?.facesMoved.orEmpty().mapTo(LinkedHashSet()) { baseOf(FaceName(it.value)) }
    }

    private inner class Reader(private val feature: Feature) {
        private val named = LinkedHashMap<FeatureId, Builds>().apply {
            feature.builds().forEach { (way, ids) -> ids.forEach { if (it !in this) put(it, way) } }
            alsoNeeds(feature).forEach { id ->
                if (id !in this) put(id, if (feature.definition is ConstructionFeature) Builds.LIES_ON else Builds.DRAWN_ON)
            }
        }
        private val faces: Set<FaceReference> by lazy {
            (feature.definition.facesRead + feature.faceLinks.map { FaceReference(it.made) })
                .mapTo(LinkedHashSet()) { baseOf(FaceName(it.value)) }
        }

        fun on(read: FeatureId): Builds = named[read] ?: if (movedBy(read).any { it in faces }) Builds.READS_MOVED else Builds.COMES_AFTER
    }
}
