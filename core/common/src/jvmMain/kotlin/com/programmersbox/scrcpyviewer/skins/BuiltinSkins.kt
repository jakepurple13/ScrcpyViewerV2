package com.programmersbox.scrcpyviewer.skins

/** A skin's id: `builtin:<slug>` for a sample, the file name (`my-skin.json`) for a user skin. */
@JvmInline
value class SkinId(val value: String) {
    val isBuiltin: Boolean get() = value.startsWith(BUILTIN_PREFIX)

    companion object {
        const val BUILTIN_PREFIX = "builtin:"
    }
}

/** The read-only sample skins shipped as resources under `skins/builtin/`. */
object BuiltinSkins {
    private val slugs = listOf("equalizer", "brutal", "candy", "mainframe")

    val ids: List<SkinId> = slugs.map { SkinId(SkinId.BUILTIN_PREFIX + it) }

    /** The skin picked the first time the user picks Custom. */
    val first: SkinId = ids.first()

    /** The samples' text and parsed files, in list order. A sample that fails to parse is a build error (tests). */
    val files: List<Pair<SkinId, Pair<String, SkinFile>>> by lazy {
        slugs.zip(ids).map { (slug, id) ->
            val text = requireNotNull(BuiltinSkins::class.java.getResource("/skins/builtin/$slug.json")) { slug }.readText()
            val parsed = SkinParser.parse(text) as? SkinParse.Ok ?: error("Built-in skin $slug doesn't parse")
            id to (text to parsed.file)
        }
    }
}
