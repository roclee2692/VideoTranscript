package dev.videotranscript.engine.youtube

import dev.videotranscript.core.model.RawSubtitleFormat
import dev.videotranscript.core.model.SubtitleOrigin
import dev.videotranscript.core.model.SubtitleTrack
import dev.videotranscript.core.model.normalizeLanguageFamily
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToLong

data class YtDlpVideoMetadata(
    val id: String,
    val title: String,
    val durationMs: Long?,
    val originalLanguage: String?,
    val manualTracks: List<SubtitleTrack>,
    val autoOriginalTracks: List<SubtitleTrack>,
    val autoTranslatedTracks: List<SubtitleTrack>,
    val description: String = "",
    val author: String = "",
    val tags: List<String> = emptyList(),
) {
    /**
     * All clean user-selectable tracks (manual + native original auto captions,
     * plus at most zh/en translated fallbacks if needed).
     */
    val allSelectableTracks: List<SubtitleTrack>
        get() = (manualTracks + autoOriginalTracks).distinctBy { it.languageCode.lowercase() }
}

/**
 * Selects exact YouTube subtitle tracks without wildcard queries (no `zh.*` / `en.*` bursts):
 * - Defaults to Chinese (`zh`) and English (`en`) ONLY, picking AT MOST ONE best track per language.
 * - Per-language priority:
 *   1. Manual subtitle (`SubtitleOrigin.MANUAL`)
 *   2. Original speech auto-generated subtitle (`SubtitleOrigin.AUTO_ORIGINAL`)
 *   3. Auto-translated subtitle (`SubtitleOrigin.AUTO_TRANSLATED`) ONLY as last resort, clearly labeled.
 */
object YouTubeTrackSelector {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val FORMAT_PRIORITY = listOf("json3", "vtt", "srt", "srv3")

    private val ZH_CODE_ORDER = listOf("zh-hans", "zh-cn", "zh", "zh-orig", "zh-hant", "zh-tw", "zh-hk")
    private val EN_CODE_ORDER = listOf("en", "en-orig", "en-us", "en-gb", "en-ca", "en-au")

    fun parseMetadata(jsonOutput: String): YtDlpVideoMetadata {
        val root = json.parseToJsonElement(jsonOutput).jsonObject
        val id = root["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val title = root["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val durationSec = root["duration"]?.jsonPrimitive?.doubleOrNull
        val durationMs = durationSec?.takeIf { it > 0.0 }?.let { (it * 1000.0).roundToLong() }
        val origLang = root["language"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

        val manualMap = root["subtitles"] as? JsonObject
        val autoMap = root["automatic_captions"] as? JsonObject

        val manualTracks = parseTrackMap(manualMap, isAuto = false, originalLanguage = origLang)
        val allAutoTracks = parseTrackMap(autoMap, isAuto = true, originalLanguage = origLang)

        val autoOriginal = allAutoTracks.filter { it.origin == SubtitleOrigin.AUTO_ORIGINAL }
        val autoTranslated = allAutoTracks.filter { it.origin == SubtitleOrigin.AUTO_TRANSLATED }

        val description = root["description"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val author = root["uploader"]?.jsonPrimitive?.contentOrNull
            ?: root["channel"]?.jsonPrimitive?.contentOrNull
            ?: ""
        val tags = (root["tags"] as? JsonArray)?.mapNotNull {
            runCatching { it.jsonPrimitive.contentOrNull?.trim() }.getOrNull()?.takeIf { s -> s.isNotEmpty() }
        }?.take(12).orEmpty()

        return YtDlpVideoMetadata(
            id = id,
            title = title,
            durationMs = durationMs,
            originalLanguage = origLang,
            manualTracks = manualTracks,
            autoOriginalTracks = autoOriginal,
            autoTranslatedTracks = autoTranslated,
            description = description,
            author = author.trim(),
            tags = tags,
        )
    }

    /**
     * Returns AT MOST ONE best track per requested language family (defaults to `["zh", "en"]`),
     * strictly avoiding requesting 12+ tracks or triggering YouTube HTTP 429 bursts.
     */
    fun selectTargetTracks(
        metadata: YtDlpVideoMetadata,
        targetFamilies: List<String> = listOf("zh", "en"),
        preferredLanguage: String = "",
        specificLanguageCode: String? = null,
    ): List<SubtitleTrack> {
        // Explicit single track requested by user (e.g. clicking a language chip or retrying one track)
        if (!specificLanguageCode.isNullOrBlank()) {
            val all = metadata.manualTracks + metadata.autoOriginalTracks + metadata.autoTranslatedTracks
            val exact = all.firstOrNull { it.languageCode.equals(specificLanguageCode, ignoreCase = true) }
            if (exact != null) return listOf(exact)
            val fam = normalizeLanguageFamily(specificLanguageCode)
            pickBestForFamily(metadata, fam)?.let { return listOf(it) }
            return emptyList()
        }

        val orderedFamilies = LinkedHashSet<String>()
        if (preferredLanguage.isNotBlank()) {
            orderedFamilies.add(normalizeLanguageFamily(preferredLanguage))
        }
        targetFamilies.forEach { fam ->
            val clean = normalizeLanguageFamily(fam)
            if (clean.isNotBlank()) orderedFamilies.add(clean)
        }

        val selected = mutableListOf<SubtitleTrack>()
        for (family in orderedFamilies) {
            pickBestForFamily(metadata, family)?.let { track ->
                if (selected.none { it.languageCode.equals(track.languageCode, ignoreCase = true) }) {
                    selected.add(track)
                }
            }
        }

        // If neither zh nor en exists at all, fall back to a single original-language track
        if (selected.isEmpty()) {
            selectBestTrack(metadata, preferredLanguage)?.let { selected.add(it) }
        }

        return selected
    }

    fun pickBestForFamily(metadata: YtDlpVideoMetadata, family: String): SubtitleTrack? {
        val norm = normalizeLanguageFamily(family)

        // 1. Manual subtitle for this family
        val manualMatches = metadata.manualTracks.filter { it.languageFamily == norm }
        if (manualMatches.isNotEmpty()) return rankWithinFamily(manualMatches, norm).first()

        // 2. Original-language auto-generated subtitle for this family
        val autoOrigMatches = metadata.autoOriginalTracks.filter { it.languageFamily == norm }
        if (autoOrigMatches.isNotEmpty()) return rankWithinFamily(autoOrigMatches, norm).first()

        // 3. Auto-translated subtitle ONLY as last resort (explicitly marked AUTO_TRANSLATED)
        val autoTransMatches = metadata.autoTranslatedTracks.filter { it.languageFamily == norm }
        if (autoTransMatches.isNotEmpty()) return rankWithinFamily(autoTransMatches, norm).first()

        return null
    }

    fun selectBestTrack(
        metadata: YtDlpVideoMetadata,
        preferredLanguage: String = "",
        specificLanguageCode: String? = null,
    ): SubtitleTrack? {
        if (!specificLanguageCode.isNullOrBlank()) {
            val all = metadata.manualTracks + metadata.autoOriginalTracks + metadata.autoTranslatedTracks
            all.firstOrNull { it.languageCode.equals(specificLanguageCode, ignoreCase = true) }
                ?.let { return it }
        }
        val orig = metadata.originalLanguage?.let(::normalizeLanguageFamily).orEmpty()
        val pref = preferredLanguage.trim().let { if (it.isNotEmpty()) normalizeLanguageFamily(it) else "" }

        if (metadata.manualTracks.isNotEmpty()) {
            if (orig.isNotEmpty()) {
                metadata.manualTracks.firstOrNull { it.languageFamily == orig }?.let { return it }
            }
            if (pref.isNotEmpty()) {
                metadata.manualTracks.firstOrNull { it.languageFamily == pref }?.let { return it }
            }
            return metadata.manualTracks.first()
        }

        if (metadata.autoOriginalTracks.isNotEmpty()) {
            metadata.autoOriginalTracks.firstOrNull { it.languageCode.endsWith("-orig", ignoreCase = true) }
                ?.let { return it }
            if (orig.isNotEmpty()) {
                metadata.autoOriginalTracks.firstOrNull { it.languageFamily == orig }?.let { return it }
            }
            return metadata.autoOriginalTracks.first()
        }

        return null
    }

    private fun rankWithinFamily(tracks: List<SubtitleTrack>, family: String): List<SubtitleTrack> {
        val order = when (family) {
            "zh" -> ZH_CODE_ORDER
            "en" -> EN_CODE_ORDER
            else -> emptyList()
        }
        return tracks.sortedWith(
            compareBy<SubtitleTrack> { track ->
                val lower = track.languageCode.lowercase()
                val exactIdx = order.indexOf(lower)
                if (exactIdx >= 0) exactIdx else order.size + 1
            }.thenBy { !it.isOriginalLanguage }
                .thenBy { it.languageCode.length },
        )
    }

    private fun parseTrackMap(
        map: JsonObject?,
        isAuto: Boolean,
        originalLanguage: String?,
    ): List<SubtitleTrack> {
        if (map == null) return emptyList()
        val origFamily = originalLanguage?.let(::normalizeLanguageFamily)
        val tracks = mutableListOf<SubtitleTrack>()
        for ((langCode, value) in map.entries) {
            if (langCode.equals("live_chat", ignoreCase = true)) continue
            val variants = value as? JsonArray ?: continue
            val best = pickBestVariant(variants) ?: continue
            val url = best["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
            val ext = best["ext"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            val name = best["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: langCode
            val format = when (ext) {
                "json3" -> RawSubtitleFormat.YOUTUBE_JSON3
                "vtt" -> RawSubtitleFormat.VTT
                "srt" -> RawSubtitleFormat.SRT
                "srv3", "srv2", "srv1", "xml" -> RawSubtitleFormat.YOUTUBE_XML
                else -> RawSubtitleFormat.VTT
            }

            val lowerCode = langCode.lowercase()
            val family = normalizeLanguageFamily(langCode)
            val isNativeAuto = isAuto && isNativeAutoCaption(lowerCode, family, origFamily, url)
            val origin = when {
                !isAuto -> SubtitleOrigin.MANUAL
                isNativeAuto -> SubtitleOrigin.AUTO_ORIGINAL
                else -> SubtitleOrigin.AUTO_TRANSLATED
            }

            tracks.add(
                SubtitleTrack(
                    languageCode = langCode,
                    languageName = name,
                    isAutoGenerated = isAuto,
                    url = url,
                    rawFormat = format,
                    isOriginalLanguage = origin != SubtitleOrigin.AUTO_TRANSLATED &&
                        (lowerCode.endsWith("-orig") || (origFamily != null && family == origFamily)),
                    origin = origin,
                    languageFamily = family,
                ),
            )
        }
        return tracks
    }

    private fun isNativeAutoCaption(
        lowerCode: String,
        family: String,
        origFamily: String?,
        url: String,
    ): Boolean {
        if (lowerCode.endsWith("-orig")) return true
        // YouTube marks auto-translated caption URLs with `tlang=...`
        if (url.contains("tlang=", ignoreCase = true)) return false
        if (origFamily == null) return true
        if (family == origFamily) return true
        return false
    }

    private fun pickBestVariant(variants: JsonArray): JsonObject? {
        val objects = variants.mapNotNull { it as? JsonObject }
        if (objects.isEmpty()) return null
        for (preferredExt in FORMAT_PRIORITY) {
            objects.firstOrNull {
                it["ext"]?.jsonPrimitive?.contentOrNull.equals(preferredExt, ignoreCase = true) &&
                    !it["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
            }?.let { return it }
        }
        return objects.firstOrNull { !it["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank() }
    }
}
