package dev.videotranscript.core.transcript

import dev.videotranscript.core.model.RawSubtitleFormat
import dev.videotranscript.core.model.SubtitleCue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.roundToLong

object SubtitleParsers {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String, formatHint: RawSubtitleFormat? = null): List<SubtitleCue> {
        val trimmed = raw.trim().removePrefix("\uFEFF")
        if (trimmed.isEmpty()) return emptyList()

        val format = formatHint ?: detectFormat(trimmed)
        return when (format) {
            RawSubtitleFormat.BILIBILI_JSON -> parseBilibiliJson(trimmed)
            RawSubtitleFormat.YOUTUBE_JSON3 -> parseYouTubeJson3(trimmed)
            RawSubtitleFormat.VTT -> parseVtt(trimmed)
            RawSubtitleFormat.SRT -> parseSrt(trimmed)
            RawSubtitleFormat.YOUTUBE_XML -> parseYouTubeXml(trimmed)
            RawSubtitleFormat.PLAIN -> parsePlain(trimmed)
        }
    }

    fun detectFormat(raw: String): RawSubtitleFormat {
        val sample = raw.trimStart().removePrefix("\uFEFF")
        return when {
            sample.startsWith("WEBVTT", ignoreCase = true) -> RawSubtitleFormat.VTT
            sample.startsWith("{") && sample.contains("\"events\"") -> RawSubtitleFormat.YOUTUBE_JSON3
            sample.startsWith("{") && sample.contains("\"body\"") -> RawSubtitleFormat.BILIBILI_JSON
            sample.startsWith("<") && (sample.contains("<transcript") || sample.contains("<timedtext")) ->
                RawSubtitleFormat.YOUTUBE_XML
            SRT_TIME_LINE_REGEX.containsMatchIn(sample) -> RawSubtitleFormat.SRT
            VTT_TIME_LINE_REGEX.containsMatchIn(sample) -> RawSubtitleFormat.VTT
            else -> RawSubtitleFormat.PLAIN
        }
    }

    fun parseBilibiliJson(raw: String): List<SubtitleCue> {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val body = root["body"] as? JsonArray ?: return emptyList()
        val result = ArrayList<SubtitleCue>(body.size)
        for (item in body) {
            val obj = item as? JsonObject ?: continue
            val fromSec = obj["from"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val toSec = obj["to"]?.jsonPrimitive?.doubleOrNull ?: fromSec
            val content = obj["content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (content.isNotEmpty()) {
                result.add(
                    SubtitleCue(
                        startMs = (fromSec * 1000.0).roundToLong().coerceAtLeast(0L),
                        endMs = (toSec * 1000.0).roundToLong().coerceAtLeast((fromSec * 1000.0).roundToLong()),
                        text = decodeHtmlEntities(content),
                    ),
                )
            }
        }
        return result
    }

    fun parseYouTubeJson3(raw: String): List<SubtitleCue> {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val events = root["events"] as? JsonArray ?: return emptyList()
        val result = ArrayList<SubtitleCue>(events.size)
        for (ev in events) {
            val obj = ev as? JsonObject ?: continue
            val segs = obj["segs"] as? JsonArray ?: continue
            val startMs = obj["tStartMs"]?.jsonPrimitive?.longOrNull ?: 0L
            val durMs = obj["dDurationMs"]?.jsonPrimitive?.longOrNull ?: 0L
            val text = buildString {
                for (seg in segs) {
                    val utf8 = (seg as? JsonObject)?.get("utf8")?.jsonPrimitive?.contentOrNull ?: continue
                    append(utf8)
                }
            }.replace('\n', ' ').trim()
            if (text.isNotEmpty()) {
                result.add(
                    SubtitleCue(
                        startMs = startMs.coerceAtLeast(0L),
                        endMs = (startMs + durMs).coerceAtLeast(startMs),
                        text = decodeHtmlEntities(text),
                    ),
                )
            }
        }
        return result
    }

    fun parseVtt(raw: String): List<SubtitleCue> {
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').lines()
        val cues = mutableListOf<SubtitleCue>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.isEmpty() ||
                line.startsWith("WEBVTT", ignoreCase = true) ||
                line.startsWith("Kind:", ignoreCase = true) ||
                line.startsWith("Language:", ignoreCase = true)
            ) {
                i++
                continue
            }
            if (line.startsWith("NOTE") || line.startsWith("STYLE") || line.startsWith("REGION")) {
                i++
                while (i < lines.size && lines[i].isNotBlank()) i++
                continue
            }

            val timeMatch = VTT_TIME_LINE_REGEX.find(line)
            if (timeMatch != null) {
                val startMs = parseTimestampMs(timeMatch.groupValues[1])
                val endMs = parseTimestampMs(timeMatch.groupValues[2])
                i++
                val textLines = mutableListOf<String>()
                while (i < lines.size && lines[i].isNotBlank()) {
                    val cleaned = stripInlineTags(lines[i]).trim()
                    if (cleaned.isNotEmpty()) textLines.add(cleaned)
                    i++
                }
                if (textLines.isNotEmpty()) {
                    // In YouTube rolling VTT, a cue often carries 2 lines: previous line + new line.
                    // Emit each line preserving cue timing so TranscriptProcessor can deduplicate cleanly.
                    for (tl in textLines) {
                        cues.add(SubtitleCue(startMs = startMs, endMs = endMs, text = tl))
                    }
                }
            } else {
                i++
            }
        }
        return cues
    }

    fun parseSrt(raw: String): List<SubtitleCue> {
        val blocks = raw.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n[ \t]*\n+"))
        val cues = mutableListOf<SubtitleCue>()
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val timeIdx = lines.indexOfFirst { SRT_TIME_LINE_REGEX.containsMatchIn(it) }
            if (timeIdx == -1) continue
            val match = SRT_TIME_LINE_REGEX.find(lines[timeIdx]) ?: continue
            val startMs = parseTimestampMs(match.groupValues[1])
            val endMs = parseTimestampMs(match.groupValues[2])
            val text = lines.drop(timeIdx + 1)
                .map { stripInlineTags(it).trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" ")
            if (text.isNotEmpty()) {
                cues.add(SubtitleCue(startMs = startMs, endMs = endMs, text = text))
            }
        }
        return cues
    }

    fun parseYouTubeXml(raw: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        val textMatches = XML_TEXT_REGEX.findAll(raw).toList()
        if (textMatches.isNotEmpty()) {
            for (m in textMatches) {
                val attrs = m.groupValues[1]
                val startSec = ATTR_START_REGEX.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
                val durSec = ATTR_DUR_REGEX.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                val startMs = (startSec * 1000.0).roundToLong().coerceAtLeast(0L)
                val durMs = (durSec * 1000.0).roundToLong().coerceAtLeast(0L)
                val text = stripInlineTags(m.groupValues[2]).replace('\n', ' ').trim()
                if (text.isNotEmpty()) {
                    cues.add(SubtitleCue(startMs, startMs + durMs, text))
                }
            }
            if (cues.isNotEmpty()) return cues
        }

        // SRV3 <p t="..." d="...">...</p> format (ignoring <pen> header tags and self-closing <p .../>)
        for (m in XML_SRV3_P_REGEX.findAll(raw)) {
            val attrs = m.groupValues[1]
            val startMs = ATTR_T_REGEX.find(attrs)?.groupValues?.get(1)?.toLongOrNull() ?: continue
            val durMs = ATTR_D_REGEX.find(attrs)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val inner = stripInlineTags(m.groupValues[2]).replace('\n', ' ').trim()
            if (inner.isNotEmpty()) {
                cues.add(SubtitleCue(startMs, startMs + durMs, inner))
            }
        }
        return cues
    }

    private fun parsePlain(raw: String): List<SubtitleCue> =
        raw.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapIndexed { idx, line ->
                SubtitleCue(startMs = idx * 1000L, endMs = (idx + 1) * 1000L, text = line)
            }

    private fun stripInlineTags(input: String): String {
        val noTags = INLINE_TAG_REGEX.replace(input, "")
        return decodeHtmlEntities(noTags)
    }

    internal fun decodeHtmlEntities(input: String): String =
        HTML_ENTITY_REGEX.replace(input) { m ->
            when (val ent = m.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                "nbsp" -> " "
                else -> {
                    val code = if (ent.startsWith("#x", ignoreCase = true)) {
                        ent.substring(2).toIntOrNull(16)
                    } else if (ent.startsWith("#")) {
                        ent.substring(1).toIntOrNull(10)
                    } else {
                        null
                    }
                    if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
                }
            }
        }

    private fun parseTimestampMs(ts: String): Long {
        val normalized = ts.trim().replace(',', '.')
        val parts = normalized.split(':')
        return when (parts.size) {
            3 -> {
                val h = parts[0].toLongOrNull() ?: 0L
                val m = parts[1].toLongOrNull() ?: 0L
                val s = ((parts[2].toDoubleOrNull() ?: 0.0) * 1000.0).roundToLong()
                h * 3_600_000L + m * 60_000L + s
            }
            2 -> {
                val m = parts[0].toLongOrNull() ?: 0L
                val s = ((parts[1].toDoubleOrNull() ?: 0.0) * 1000.0).roundToLong()
                m * 60_000L + s
            }
            else -> 0L
        }
    }

    private val VTT_TIME_LINE_REGEX = Regex(
        "((?:\\d+:)?\\d{2}:\\d{2}[.,]\\d{1,3})\\s*-->\\s*((?:\\d+:)?\\d{2}:\\d{2}[.,]\\d{1,3})",
    )
    private val SRT_TIME_LINE_REGEX = Regex(
        "(\\d+:\\d{2}:\\d{2}[.,]\\d{1,3})\\s*-->\\s*(\\d+:\\d{2}:\\d{2}[.,]\\d{1,3})",
    )
    private val INLINE_TAG_REGEX = Regex("<[^>]+>")
    private val HTML_ENTITY_REGEX = Regex("&(#x[0-9a-fA-F]+|#\\d+|amp|lt|gt|quot|apos|nbsp);")
    private val XML_TEXT_REGEX = Regex(
        "<text(?=\\s)(?![^>]*/>)([^>]*)>(.*?)</text>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val XML_SRV3_P_REGEX = Regex(
        "<p(?=\\s)(?![^>]*/>)([^>]*)>(.*?)</p>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val ATTR_START_REGEX = Regex("\\bstart=\"([0-9.]+)\"", RegexOption.IGNORE_CASE)
    private val ATTR_DUR_REGEX = Regex("\\bdur=\"([0-9.]+)\"", RegexOption.IGNORE_CASE)
    private val ATTR_T_REGEX = Regex("\\bt=\"(\\d+)\"", RegexOption.IGNORE_CASE)
    private val ATTR_D_REGEX = Regex("\\bd=\"(\\d+)\"", RegexOption.IGNORE_CASE)
}
