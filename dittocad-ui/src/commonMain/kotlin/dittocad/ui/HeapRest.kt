package dittocad.ui

/**
 * Hands the platform back the memory a finished piece of work left unused, once the work behind a document has
 * ended: a file opened, its collisions searched. While anything works the collector runs as it needs to and keeps its room;
 * at rest the room past what the app holds is given back, rather than kept until a collection happens to come.
 */
internal expect fun handBackAtRest()
