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
            val isNum1 = isAsciiDigits(id1)
            val isNum2 = isAsciiDigits(id2)
            val cmp = when {
                isNum1 && isNum2 -> compareUnsignedNumeric(id1, id2)
                isNum1 -> -1
                isNum2 -> 1
                else -> id1.compareTo(id2)
            }
            if (cmp != 0) return cmp
        }
        return ids1.size.compareTo(ids2.size)
    }

    private fun isAsciiDigits(value: String): Boolean =
        value.isNotEmpty() && value.all { it in '0'..'9' }

    private fun compareUnsignedNumeric(left: String, right: String): Int {
        val a = left.trimStart('0').ifEmpty { "0" }
        val b = right.trimStart('0').ifEmpty { "0" }
        return if (a.length != b.length) a.length.compareTo(b.length) else a.compareTo(b)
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
            val rawPre = cleaned.substring(dashIdx + 1)
            if (rawPre.isEmpty() || rawPre.split('.').any { it.isEmpty() }) {
                return null
            }
            rawPre
        } else {
            null
        }
        return ParsedSemVer(core = core, preRelease = dashPre ?: inlinePre)
    }
}
