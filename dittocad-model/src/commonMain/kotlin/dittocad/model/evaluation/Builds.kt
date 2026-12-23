package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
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
 * How [reader] builds on [read]: the first way it reads it by name ([builds]), else through the faces and planes its
 * sketches lie on ([alsoNeeds]), else through a face [read] moves, else as what may change a volume it reads before it.
 */
internal fun Part.because(reader: Feature, read: FeatureId, alsoNeeds: (Feature) -> List<FeatureId>): Builds =
    reader.builds().firstOrNull { read in it.second }?.first
        ?: Builds.DRAWN_ON.takeIf { read in alsoNeeds(reader) }
        ?: Builds.READS_MOVED.takeIf {
            val moved = featureOrNull(read)?.definition?.facesMoved.orEmpty().map { baseOf(FaceName(it.value)) }.toSet()
            (reader.definition.facesRead + reader.faceLinks.map { FaceReference(it.made) })
                .any { baseOf(FaceName(it.value)) in moved }
        }
        ?: Builds.COMES_AFTER
