package com.example.swiftgrab.update

/**
 * Utilitas normalisasi dan perbandingan versi SemVer menggunakan segmen `Long`.
 */
internal object SemVerComparator {

    data class ParsedSemVer(val core: List<Long>, val preRelease: String?)

    fun normalizeVersion(version: String): String {
        return version.trim().replaceFirst(Regex("^[vV]+"), "").trim()
    }

    fun isNewerVersion(latestTag: String, currentVersion: String): Boolean {
        val parsedLatest = parseSemVerOrNull(latestTag) ?: return false
        val parsedCurrent = parseSemVerOrNull(currentVersion) ?: return false
        return compareParsedSemVer(parsedLatest, parsedCurrent) > 0
    }

    fun compareSemVer(v1: String, v2: String): Int {
        val parsed1 = parseSemVerOrNull(v1) ?: ParsedSemVer(listOf(0L), null)
        val parsed2 = parseSemVerOrNull(v2) ?: ParsedSemVer(listOf(0L), null)
        return compareParsedSemVer(parsed1, parsed2)
    }

    fun compareParsedSemVer(parsed1: ParsedSemVer, parsed2: ParsedSemVer): Int {
        val maxCoreLen = maxOf(parsed1.core.size, parsed2.core.size)
        for (i in 0 until maxCoreLen) {
            val n1 = parsed1.core.getOrElse(i) { 0L }
            val n2 = parsed2.core.getOrElse(i) { 0L }
            if (n1 != n2) return n1.compareTo(n2)
        }

        val pre1 = parsed1.preRelease
        val pre2 = parsed2.preRelease
        if (pre1 == null && pre2 == null) return 0
        if (pre1 == null) return 1
        if (pre2 == null) return -1

        val ids1 = pre1.split('.')
        val ids2 = pre2.split('.')
        val minLen = minOf(ids1.size, ids2.size)
        for (i in 0 until minLen) {
            val id1 = ids1[i]
            val id2 = ids2[i]
            val num1 = id1.toLongOrNull()
            val num2 = id2.toLongOrNull()
            val cmp = when {
                num1 != null && num2 != null -> num1.compareTo(num2)
                num1 != null -> -1
                num2 != null -> 1
                else -> id1.compareTo(id2)
            }
            if (cmp != 0) return cmp
        }
        return ids1.size.compareTo(ids2.size)
    }

    fun parseSemVerOrNull(raw: String): ParsedSemVer? {
        val cleaned = normalizeVersion(raw).substringBefore('+')
        if (cleaned.isEmpty()) return null
        val dashIdx = cleaned.indexOf('-')
        val coreStr = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
        var inlinePre: String? = null
        val segments = coreStr.split('.')
        if (segments.isEmpty()) return null
        val core = mutableListOf<Long>()
        for ((index, segment) in segments.withIndex()) {
            val digits = segment.takeWhile { it.isDigit() }
            val remainder = segment.substring(digits.length)
            if (digits.isEmpty()) {
                if (index >= 3 && index == segments.lastIndex && dashIdx < 0 && segment.isNotBlank()) {
                    inlinePre = segment
                    break
                }
                return null
            }
            if (remainder.isNotEmpty()) {
                if (index == segments.lastIndex && dashIdx < 0) {
                    inlinePre = remainder
                } else {
                    return null
                }
            }
            core.add(digits.toLongOrNull() ?: return null)
        }
        val dashPre = if (dashIdx >= 0) {
            cleaned.substring(dashIdx + 1).takeIf { it.isNotBlank() }
        } else {
            null
        }
        return ParsedSemVer(core = core, preRelease = dashPre ?: inlinePre)
    }
}
