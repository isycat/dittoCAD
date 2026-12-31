package dittocad.model.document

/** What a lock keeps from changing, named as its row is: an element, a volume or a part, to unlock it by. */
sealed interface LockedThing {
    val name: String

    data class OfElement(val part: PartId, val id: ElementId, override val name: String) : LockedThing

    /** What element [id] holds, locked from outside its own edit context. */
    data class OfContents(val part: PartId, val id: ElementId, override val name: String) : LockedThing

    data class OfVolume(val part: PartId, val id: FeatureId, override val name: String) : LockedThing

    data class OfPart(val part: PartId, override val name: String) : LockedThing
}
