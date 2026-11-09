# Document format versions: who has which

Several threads change the document format at once. Each change takes the version reserved for it here, so no two
branches take the same number and nobody renumbers at merge time. `Document.VERSION` and its comment list what each
version added once it has landed; this table lists what is reserved before it lands.

To take a number, add a row here on dev first, then build against it. When yours lands, mark it landed. A version
that lands out of order is fine: a reader accepts every version up to the newest, and each version only adds.

| Version | Reserved for | Thread | State |
|---|---|---|---|
| 23 | Mirrors | Kernel | landed (1e71ad3) |
| 24 | Patterns along a path | Kotlin scripts | landed (taken before this table was read; placements moved to 29) |
| 25 | Construction curves in a sketch, kept out of regions (report 224) | Sketch | landed |
| 26 | Add in place of join, the old name still read; an add that meets nothing makes its volume (reports 217, 227) | Kotlin scripts | landed |
| 27 | Sketches within sketches, placed in their parent; links that follow what they were made from, and what a cut link froze (reports 220, 221, 223) | Kernel | landed (80719f5) |
| 28 | Where each size on a volume was dragged to (report 196) | Dimensions | reserved |
| 29 | Placements: an origin on code volumes; a placement on elements and parts that the move handle sets (reports 180, 185, 208) | View cube | reserved |
| 30 | Cuts by a plane or a face (report 230), moved from 26 so 217 and 227 land first | Kotlin scripts | landed |
| 31 | Construction points (report 232) | View cube | reserved |
| 32 | An element's priority, ordering it among the features and elements beside it as a feature's does (reports 208, 209) | UI/UX | reserved |
