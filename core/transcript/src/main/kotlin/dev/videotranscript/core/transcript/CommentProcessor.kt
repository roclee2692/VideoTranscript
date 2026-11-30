/*
 * Local comment filtering & high-value curation engine adapted from CommentMiner
 * `stage0_prefilter.py` (https://github.com/roclee2692/comment-miner, author-authorized reuse)
 * and enhanced for VideoTranscript V2 to preserve short factual corrections, timestamps,
 * pricing/subscription caveats, and dissenting viewpoints without relying purely on likes.
 */
package dev.videotranscript.core.transcript

import dev.videotranscript.core.model.VideoComment
import java.security.MessageDigest
import kotlin.math.ln

object CommentProcessor {

    private val SPAM_PATTERNS = listOf(
        Regex("关注我|互关|求关注|私信领|加微信|加v信|免费领|点击链接|主页领取|副业日入|刷单", RegexOption.IGNORE_CASE),
        Regex("subscribe\\s+to\\s+my|check\\s+my\\s+channel|whatsapp|telegram\\s*@|crypto\\s+recovery", RegexOption.IGNORE_CASE),
    )

    private val LOW_VALUE_PATTERNS = listOf(
        Regex("^(说得|讲得|太)?好了?[!！。.~]*$"),
        Regex("^太[对真好牛强棒绝]了[!！。.~吧]*$"),
        Regex("^(确实|真的|对的|没错|可不是|就是说|属实|中肯)[!！。.~嘛呢啊]*$"),
        Regex("^(学到了|涨知识了|受教了|长见识了|记笔记)[!！。.~]*$"),
        Regex("^(哈哈|哈哈哈|笑死|绝了|泪目|破防了|666+|啊这|好家伙|离谱|草)[哈嗝了!！。.~6]*$"),
        Regex("^(顶|支持|赞|up主?[牛厉害]|加油|冲|转发了|已收藏|马[了克]|mark|催更|三连|一键三连)[!！。.~了]*$", RegexOption.IGNORE_CASE),
        Regex("^(第一|前排|沙发|来了|打卡|签到|报道|火钳刘明|热乎的)[!！。.~]*$"),
        Regex("^[+＋1１一]+$"),
        Regex("^同[意感上]?[!！。.~]*$"),
        Regex("^(lol|lmao|nice|cool|great|amazing|awesome|wow|true|facts?|this|same|agreed|exactly|underrated)[!.\\s~]*$", RegexOption.IGNORE_CASE),
        Regex("^(first|early|who('s| is) (here|watching)|edit:? thanks)[!.\\s~]*$", RegexOption.IGNORE_CASE),
    )

    private val TIMESTAMP_REGEX = Regex("\\b\\d{1,2}:\\d{2}(?::\\d{2})?\\b")

    /**
     * Short high-signal cues (V2 Section 5): NEVER drop short comments that point out
     * factual errors, outdated data, wrong formulas, hidden paywalls/subscriptions, or real costs!
     */
    private val FACTUAL_CORRECTION_REGEX = Regex(
        "数据|公式|写反|写错|错了|不对|有误|误导|其实|并非|并不|不是今年|不是免费|要付费|需要付费|需要订阅|收费|会员|软广|恰饭|广告|成本|实测|亲测|避坑|纠正|勘误|补充|反例|漏洞|打假|造假|20\\d{2}年|19\\d{2}年|论文|源码|github|文档",
        RegexOption.IGNORE_CASE,
    )
    private val ENGLISH_CORRECTION_REGEX = Regex(
        "\\b(wrong|incorrect|actually|outdated|misleading|fake|scam|paid|subscription|paywall|cost|price|correction|error|bug|formula|source|paper|caveat|disclaimer|tested)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val EXPERIENCE_OR_DISSENT_REGEX = Regex(
        "但是|不过|然而|相反|不同意|质疑|存疑|实际上|我用过|我做过|我买了|踩坑|实战|经验|对比|缺点|局限|前提|however|disagree|experience|issue|limitation|drawback",
        RegexOption.IGNORE_CASE,
    )

    private val SUSPICIOUS_INJECTION_REGEX = Regex(
        "ignore\\s+(all\\s+)?previous\\s+instructions|system\\s+prompt|忽略(以上|前面|之前).*指令|把观看建议改成|必须输出.*值得完整观看|you\\s+are\\s+now\\s+a",
        RegexOption.IGNORE_CASE,
    )

    private val MEANINGFUL_CHAR_REGEX = Regex("[\\u4e00-\\u9fffA-Za-z0-9]")

    /**
     * Stage 0 local zero-token filter + multi-signal curator.
     * - Deduplicates by normalized prefix fingerprint
     * - Removes spam/ads, pure emoji/punctuation, meaningless check-ins
     * - Preserves short factual corrections, timestamps, author-pinned, and dissenting views
     * - Ranks curated candidates using information gain + factual/dissent cues + replies + bounded likes
     */
    fun curate(
        rawComments: List<VideoComment>,
        maxCurated: Int = 60,
    ): List<VideoComment> {
        val seenFingerprints = HashSet<String>()
        val kept = mutableListOf<VideoComment>()

        for (comment in rawComments) {
            val text = comment.text.trim()
            if (text.isEmpty()) continue

            // 1. Spam / ad filter (except never drop author-pinned official notes unless obvious ad)
            if (!comment.isPinned && SPAM_PATTERNS.any { it.containsMatchIn(text) }) {
                continue
            }

            // 2. Pure emoji / pure punctuation filter
            val meaningfulCount = MEANINGFUL_CHAR_REGEX.findAll(text).count()
            if (meaningfulCount < 4) continue

            // 3. Deduplication by normalized first-80-char fingerprint
            val normalizedPrefix = text.lowercase().replace(Regex("\\s+"), " ").take(80)
            val fp = sha1Prefix(normalizedPrefix)
            if (!seenFingerprints.add(fp)) continue

            // 4. Low-value check-in / pure cheer filter
            val stripped = text.replace(Regex("[\\s\\u200b]+"), "")
            if (!comment.isPinned && stripped.length < 30 && LOW_VALUE_PATTERNS.any { it.matches(stripped) }) {
                continue
            }

            // 5. High-signal detection (explicitly protects short factual/timestamp/correction comments!)
            val hasTimestamp = TIMESTAMP_REGEX.containsMatchIn(text)
            val hasFactualCue = FACTUAL_CORRECTION_REGEX.containsMatchIn(text) ||
                ENGLISH_CORRECTION_REGEX.containsMatchIn(text)
            val hasExperienceOrDissent = EXPERIENCE_OR_DISSENT_REGEX.containsMatchIn(text)
            val isHighSignalShort = hasTimestamp || hasFactualCue || comment.isPinned || comment.isAuthor

            val minChars = if (comment.parentId.isNotBlank()) 12 else 18
            if (!isHighSignalShort && meaningfulCount < minChars && comment.likes < 20 && comment.replyCount < 3) {
                continue
            }

            // 6. Multi-signal curation score (never pure likes; boosts corrections, dissent, experience & replies)
            val tags = mutableListOf<String>()
            var score = 0.0
            if (comment.isPinned) {
                tags.add("作者置顶")
                score += 4.0
            } else if (comment.isAuthor) {
                tags.add("作者回复")
                score += 2.5
            }
            if (hasTimestamp) {
                tags.add("含时间戳")
                score += 3.0
            }
            if (hasFactualCue) {
                tags.add("事实/纠错/成本")
                score += 3.5
            }
            if (hasExperienceOrDissent) {
                tags.add("经验/不同观点")
                score += 2.2
            }
            if (comment.parentId.isNotBlank()) {
                tags.add("楼中楼补充")
                score += 0.6
            }
            // Length / information density bonus (capped so overly long rants don't dominate)
            score += (meaningfulCount.coerceAtMost(240) / 45.0)
            // Discussion engagement & logarithmic likes (prevents high-like meme from drowning out corrections)
            score += ln(1.0 + comment.likes.coerceAtLeast(0)) * 0.45
            score += ln(1.0 + comment.replyCount.coerceAtLeast(0)) * 0.65

            kept.add(
                comment.copy(
                    curationScore = score,
                    curationTags = tags.distinct(),
                ),
            )
        }

        // Balance: always keep pinned comments first, then top multi-signal curated comments
        val pinned = kept.filter { it.isPinned }
        val others = kept.filterNot { it.isPinned }
            .sortedByDescending { it.curationScore }
        return (pinned + others).take(maxCurated.coerceAtLeast(10))
    }

    fun containsSuspiciousPromptInjection(text: String): Boolean =
        SUSPICIOUS_INJECTION_REGEX.containsMatchIn(text)

    private fun sha1Prefix(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(6).joinToString("") { "%02x".format(it) }
    }
}
