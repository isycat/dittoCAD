package dittocad.render

import de.fabmax.kool.pipeline.backend.wgpu.RenderBackendWgpu4k

/**
 * What asking a surface for the textures its frames are drawn into has come to: how often it was [asked], how often it
 * gave none for being [outOfDate] and how often for being [late], how often it was [configuredAgain] for either, and
 * how many milliseconds the asks took in all ([waitedMillis]) and the longest of them ([longestMillis]).
 */
data class SurfaceAsked(
    val asked: Int = 0,
    val outOfDate: Int = 0,
    val late: Int = 0,
    val configuredAgain: Int = 0,
    val waitedMillis: Long = 0,
    val longestMillis: Long = 0,
) {
    /** What was added since [before]; the longest ask is the longest of all, which may be from before. */
    operator fun minus(before: SurfaceAsked) = SurfaceAsked(
        asked - before.asked,
        outOfDate - before.outOfDate,
        late - before.late,
        configuredAgain - before.configuredAgain,
        waitedMillis - before.waitedMillis,
        longestMillis,
    )

    /** As a check prints it. */
    override fun toString() = "asked for a texture $asked times, out of date $outOfDate, late $late, configured again " +
        "$configuredAgain, waited $waitedMillis ms in all and $longestMillis ms at most"
}

/** What asking this backend's surface has come to since it was made. */
internal val RenderBackendWgpu4k.surfaceAsked: SurfaceAsked
    get() = surfaceAsks.let {
        SurfaceAsked(it.asked, it.stale, it.late, it.configuredAgain, it.waited.inWholeMilliseconds, it.longest.inWholeMilliseconds)
    }
