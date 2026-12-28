package dittocad.kernel.topology

// Each closed rim replaces one loop in place on both faces. All other loops keep their uses.
internal class RimChanges(val before: Map<Face, Face>, val changed: Map<Face, List<Int>>)
