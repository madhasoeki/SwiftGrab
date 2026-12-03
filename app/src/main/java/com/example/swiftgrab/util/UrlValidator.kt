package com.example.swiftgrab.util

import java.net.URI
import java.util.Locale
import java.util.regex.Pattern

/**
 * Utility for extracting and validating media URLs from mixed sharing text and clipboard.
 * Enforces strict security rules:
 * - Only http and https protocols are allowed.
 * - Explicitly rejects local/internal URI schemes (file://, content://, javascript:, data:, intent://, etc.).
 * - Rejects userinfo, whitespace/control chars, localhost, private/loopback/reserved IPv4 & IPv6.
 * - Trims trailing punctuation like '.', ',', ')', ']' attached by messaging apps.
 */
object UrlValidator {

    private val WEB_URL_PATTERN: Pattern = Pattern.compile(
        """(https?://(?:(?!,https?://)[a-zA-Z0-9\-._~:/?#\[\]@!$&'()*+,;=%])+)""",
        Pattern.CASE_INSENSITIVE
    )

    private val FORBIDDEN_SCHEMES = listOf(
        "file://",
        "content://",
        "javascript:",
        "data:",
        "about:",
        "ftp://",
        "android.resource://",
        "intent://",
        "blob:",
        "vbscript:"
    )

    private val EMBEDDED_FORBIDDEN_SCHEMES = listOf(
        "file://",
        "content://",
        "javascript:",
        "android.resource://",
        "intent://",
        "vbscript:"
    )

    private val MAX_FORBIDDEN_SCHEME_LENGTH = FORBIDDEN_SCHEMES.maxOf { it.length }

    private val NUMERIC_IPV4_LABEL_REGEX = Regex("""^(?:0x[0-9a-f]+|0[0-9]+|[1-9][0-9]*|0)$""", RegexOption.IGNORE_CASE)

    /**
     * Extracts the first safe HTTP or HTTPS URL found in [text].
     * Returns null if no valid web URL is found or if forbidden schemes are detected.
     */
    fun extractUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null

        val trimmed = text.trim()
        val lower = trimmed.lowercase(Locale.US)
        if (FORBIDDEN_SCHEMES.any { lower.startsWith(it) }) {
            return null
        }

        val matcher = WEB_URL_PATTERN.matcher(trimmed)
        while (matcher.find()) {
            if (hasForbiddenPrefix(trimmed, matcher.start())) {
                continue
            }
            val rawUrl = matcher.group(1) ?: continue
            val cleaned = cleanTrailingPunctuation(rawUrl)
            if (isValidWebUrl(cleaned)) {
                return cleaned
            }
        }
        return null
    }

    /**
     * Extracts all safe, unique HTTP or HTTPS URLs found in [text] (e.g., multi-line batch input).
     * Lines starting with forbidden schemes or URLs containing forbidden schemes are ignored.
     */
    fun extractUrls(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()

        val results = LinkedHashSet<String>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            val lower = trimmed.lowercase(Locale.US)
            if (FORBIDDEN_SCHEMES.any { lower.startsWith(it) }) {
                continue
            }

            val matcher = WEB_URL_PATTERN.matcher(trimmed)
            while (matcher.find()) {
                if (hasForbiddenPrefix(trimmed, matcher.start())) {
                    continue
                }
                val rawUrl = matcher.group(1) ?: continue
                val cleaned = cleanTrailingPunctuation(rawUrl)
                if (isValidWebUrl(cleaned)) {
                    results.add(cleaned)
                }
            }
        }
        return results.toList()
    }

    private fun hasForbiddenPrefix(text: String, matchStart: Int): Boolean {
        val prefixStart = (matchStart - MAX_FORBIDDEN_SCHEME_LENGTH).coerceAtLeast(0)
        val prefix = text.substring(prefixStart, matchStart)
        return FORBIDDEN_SCHEMES.any { scheme ->
            prefix.endsWith(scheme, ignoreCase = true) &&
                isSchemeTokenBoundary(text, matchStart - scheme.length)
        }
    }

    private fun containsEmbeddedForbiddenScheme(url: String): Boolean {
        return EMBEDDED_FORBIDDEN_SCHEMES.any { scheme ->
            var start = 0
            while (true) {
                val idx = url.indexOf(scheme, startIndex = start, ignoreCase = true)
                if (idx < 0) return@any false
                if (isSchemeTokenBoundary(url, idx)) return@any true
                start = idx + scheme.length
            }
            false
        }
    }

    private fun isSchemeTokenBoundary(text: String, schemeStart: Int): Boolean {
        if (schemeStart <= 0) return true
        val prev = text[schemeStart - 1]
        return !prev.isLetterOrDigit() && prev != '-' && prev != '_' && prev != '.' && prev != '+'
    }

    /**
     * Verifies that the given [url] is a valid HTTP or HTTPS URL, does not contain forbidden schemes,
     * does not contain whitespace/control characters or userinfo, and does not target
     * local/private/loopback IPs or localhost.
     */
    fun isValidWebUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim()
        if (trimmed.contains('\\')) return false
        if (trimmed.any { it <= ' ' || it.code == 0x7F }) return false
        if (containsEmbeddedForbiddenScheme(trimmed)) return false

        val isHttp = trimmed.startsWith("http://", ignoreCase = true)
        val isHttps = trimmed.startsWith("https://", ignoreCase = true)
        if (!isHttp && !isHttps) return false

        val withoutProtocol = if (isHttps) trimmed.substring(8) else trimmed.substring(7)
        val authority = withoutProtocol.takeWhile { it != '/' && it != '?' && it != '#' && it != '\\' }
        if (authority.isBlank()) return false
        if (authority.contains('@') || authority.contains('\\')) return false

        val host: String
        val portStr: String?
        if (authority.startsWith('[')) {
            val closeBracket = authority.indexOf(']')
            if (closeBracket == -1) return false
            host = authority.substring(0, closeBracket + 1)
            val afterBracket = authority.substring(closeBracket + 1)
            if (afterBracket.isNotEmpty() && !afterBracket.startsWith(':')) return false
            portStr = if (afterBracket.startsWith(':')) afterBracket.substring(1) else null
        } else {
            val colonCount = authority.count { it == ':' }
            if (colonCount > 1) return false
            val colonIdx = authority.indexOf(':')
            if (colonIdx >= 0) {
                host = authority.substring(0, colonIdx)
                portStr = authority.substring(colonIdx + 1)
            } else {
                host = authority
                portStr = null
            }
        }

        if (portStr != null) {
            val port = portStr.toIntOrNull() ?: return false
            if (port !in 1..65535) return false
        }

        if (host.isBlank() || host.contains('\\')) return false

        // Reject local/private/loopback IPs and localhost
        if (isLocalOrPrivateHost(host)) return false

        val cleanHost = host.removePrefix("[").removeSuffix("]").trimEnd('.')
        if (cleanHost.isEmpty()) return false
        if (!cleanHost.contains('.') && !cleanHost.contains(':')) return false

        if (cleanHost.contains(':')) {
            if (parseIpv6Bytes(cleanHost) == null) return false
        } else {
            if (!isSafePublicHostOrIpv4(cleanHost)) return false
            val parsedUri = runCatching { URI(trimmed) }.getOrNull() ?: return false
            if (parsedUri.userInfo != null || parsedUri.host.isNullOrBlank()) return false
        }

        return true
    }

    private fun isSafePublicHostOrIpv4(cleanHost: String): Boolean {
        if (cleanHost.startsWith('.') || cleanHost.contains("..")) return false
        val labels = cleanHost.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 }) return false
        // Reject shorthand/octal/hex numeric IPv4 tricks (e.g. 127.1, 0177.0.0.1, 0x7f.0.0.1, 2130706433)
        if (labels.all { NUMERIC_IPV4_LABEL_REGEX.matches(it) }) {
            if (labels.size != 4) return false
            val hasNonCanonicalOctet = labels.any { label ->
                label.startsWith("0x", ignoreCase = true) || (label.length > 1 && label.startsWith('0'))
            }
            if (hasNonCanonicalOctet) return false
            val octets = labels.map { it.toIntOrNull() ?: return false }
            if (octets.any { it !in 0..255 }) return false
        }
        return true
    }

    internal fun isLocalOrPrivateHost(host: String): Boolean {
        if (host.contains('\\') || host.contains('@')) return true
        val stripped = host.lowercase(Locale.US)
            .removePrefix("[")
            .removeSuffix("]")
            .trimEnd('.')
        if (stripped.isEmpty()) return true
        if (stripped == "localhost" ||
            stripped.endsWith(".localhost") ||
            stripped.endsWith(".local") ||
            stripped.endsWith(".localdomain")
        ) {
            return true
        }

        if (stripped.contains(':')) {
            val bytes = parseIpv6Bytes(stripped) ?: return true
            return isLocalOrPrivateIpv6Bytes(bytes)
        }

        return isLocalOrPrivateIpv4(stripped)
    }

    private fun isLocalOrPrivateIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.all { NUMERIC_IPV4_LABEL_REGEX.matches(it) } && parts.size != 4) {
            // Shorthand IPv4 (e.g. 127.1) or single integer IP
            return true
        }
        if (parts.size != 4) return false
        val octets = parts.map { parseIpv4Octet(it) ?: return false }
        return isPrivateIpv4Octets(octets[0], octets[1], octets[2], octets[3])
    }

    private fun parseIpv4Octet(part: String): Int? {
        if (!NUMERIC_IPV4_LABEL_REGEX.matches(part)) return null
        val value = when {
            part.startsWith("0x", ignoreCase = true) -> part.substring(2).toIntOrNull(16)
            part.length > 1 && part.startsWith('0') -> part.substring(1).toIntOrNull(8)
            else -> part.toIntOrNull(10)
        } ?: return null
        return value.takeIf { it in 0..255 }
    }

    private fun isPrivateIpv4Octets(o1: Int, o2: Int, o3: Int, o4: Int): Boolean {
        return when {
            o1 == 0 -> true // 0.0.0.0/8 ("this" network / routes to loopback)
            o1 == 10 -> true // 10.0.0.0/8 (RFC 1918)
            o1 == 100 && o2 in 64..127 -> true // 100.64.0.0/10 (RFC 6598 CGNAT)
            o1 == 127 -> true // 127.0.0.0/8 (loopback)
            o1 == 169 && o2 == 254 -> true // 169.254.0.0/16 (link-local / cloud metadata)
            o1 == 172 && o2 in 16..31 -> true // 172.16.0.0/12 (RFC 1918)
            o1 == 192 && o2 == 0 && o3 == 0 -> true // 192.0.0.0/24 (IETF protocol assignments)
            o1 == 192 && o2 == 168 -> true // 192.168.0.0/16 (RFC 1918)
            o1 == 198 && o2 in 18..19 -> true // 198.18.0.0/15 (benchmarking)
            o1 >= 224 -> true // 224.0.0.0/4 multicast + 240.0.0.0/4 reserved + 255.255.255.255
            else -> o4 < 0 // unreachable guard for parameter usage
        }
    }

    private fun isLocalOrPrivateIpv6Bytes(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return true
        val b = IntArray(16) { bytes[it].toInt() and 0xFF }

        // Unspecified :: (all zeros)
        if (b.all { it == 0 }) return true

        // Loopback ::1
        if ((0..14).all { b[it] == 0 } && b[15] == 1) return true

        // Unique Local fc00::/7
        if ((b[0] and 0xFE) == 0xFC) return true

        // Link-Local fe80::/10
        if (b[0] == 0xFE && (b[1] and 0xC0) == 0x80) return true

        // Multicast ff00::/8
        if (b[0] == 0xFF) return true

        // IPv4-mapped ::ffff:0:0/96
        val isIpv4Mapped = (0..9).all { b[it] == 0 } && b[10] == 0xFF && b[11] == 0xFF
        if (isIpv4Mapped) {
            return isPrivateIpv4Octets(b[12], b[13], b[14], b[15])
        }

        // IPv4-compatible ::/96
        val isIpv4Compatible = (0..11).all { b[it] == 0 }
        if (isIpv4Compatible) {
            return isPrivateIpv4Octets(b[12], b[13], b[14], b[15])
        }

        // NAT64 64:ff9b::/96
        val isNat64 = b[0] == 0x00 && b[1] == 0x64 && b[2] == 0xFF && b[3] == 0x9B &&
            (4..11).all { b[it] == 0 }
        if (isNat64) {
            return isPrivateIpv4Octets(b[12], b[13], b[14], b[15])
        }

        return false
    }

    internal fun parseIpv6Bytes(ipv6: String): ByteArray? {
        if (ipv6.isEmpty() || ipv6.contains('%')) return null
        val doubleColonIndex = ipv6.indexOf("::")
        if (doubleColonIndex != -1 && ipv6.indexOf("::", doubleColonIndex + 2) != -1) {
            return null // at most one ::
        }

        val leftStr: String
        val rightStr: String
        if (doubleColonIndex >= 0) {
            leftStr = ipv6.substring(0, doubleColonIndex)
            rightStr = ipv6.substring(doubleColonIndex + 2)
        } else {
            leftStr = ipv6
            rightStr = ""
        }

        val leftGroups = if (leftStr.isEmpty()) emptyList() else leftStr.split(':')
        val rightGroupsRaw = if (rightStr.isEmpty()) emptyList() else rightStr.split(':')

        val embeddedV4Bytes: IntArray?
        val rightGroups: List<String>
        val lastGroup = rightGroupsRaw.lastOrNull() ?: leftGroups.lastOrNull()
        if (lastGroup != null && lastGroup.contains('.')) {
            val v4Parts = lastGroup.split('.')
            if (v4Parts.size != 4) return null
            val v4Octets = v4Parts.map { part ->
                if (part.isEmpty() || (part.length > 1 && part.startsWith('0'))) return null
                val v = part.toIntOrNull() ?: return null
                if (v !in 0..255) return null
                v
            }
            embeddedV4Bytes = v4Octets.toIntArray()
            if (rightGroupsRaw.isNotEmpty()) {
                rightGroups = rightGroupsRaw.dropLast(1)
            } else {
                // Embedded IPv4 before :: (e.g. 2001:4860:0:0:0:0:8.8.8.8::) is invalid;
                // it is only valid at the very end when :: is absent.
                if (doubleColonIndex >= 0) return null
                val trimmedLeft = leftGroups.dropLast(1)
                if (trimmedLeft.size != 6) return null
                val out = ByteArray(16)
                for (i in 0 until 6) {
                    val v = parseHextet(trimmedLeft[i]) ?: return null
                    out[i * 2] = (v ushr 8).toByte()
                    out[i * 2 + 1] = (v and 0xFF).toByte()
                }
                for (i in 0 until 4) {
                    out[12 + i] = embeddedV4Bytes[i].toByte()
                }
                return out
            }
        } else {
            embeddedV4Bytes = null
            rightGroups = rightGroupsRaw
        }

        val targetHextets = if (embeddedV4Bytes != null) 6 else 8
        val presentHextets = leftGroups.size + rightGroups.size
        if (doubleColonIndex >= 0) {
            if (presentHextets >= targetHextets) return null
        } else {
            if (presentHextets != targetHextets) return null
        }

        val zeroHextets = targetHextets - presentHextets
        val hextets = IntArray(targetHextets)
        var idx = 0
        for (g in leftGroups) {
            hextets[idx++] = parseHextet(g) ?: return null
        }
        repeat(zeroHextets) {
            hextets[idx++] = 0
        }
        for (g in rightGroups) {
            hextets[idx++] = parseHextet(g) ?: return null
        }

        val out = ByteArray(16)
        for (i in 0 until targetHextets) {
            out[i * 2] = (hextets[i] ushr 8).toByte()
            out[i * 2 + 1] = (hextets[i] and 0xFF).toByte()
        }
        if (embeddedV4Bytes != null) {
            for (i in 0 until 4) {
                out[12 + i] = embeddedV4Bytes[i].toByte()
            }
        }
        return out
    }

    private fun parseHextet(group: String): Int? {
        if (group.isEmpty() || group.length > 4) return null
        if (!group.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return group.toIntOrNull(16)?.takeIf { it in 0..0xFFFF }
    }

    /**
     * Extracts the clean host/domain name from a valid URL for compact UI display.
     */
    fun extractDomain(url: String): String {
        val trimmed = url.trim()
        val afterProtocol = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed.substring(8)
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed.substring(7)
            else -> return trimmed
        }
        val authority = afterProtocol.takeWhile { it != '/' && it != '?' && it != '#' && it != '\\' }
        val withoutUser = authority.substringAfterLast('@')
        val host = if (withoutUser.startsWith('[')) {
            val close = withoutUser.indexOf(']')
            if (close != -1) withoutUser.substring(0, close + 1) else withoutUser.takeWhile { it != ':' }
        } else {
            withoutUser.takeWhile { it != ':' }
        }
        return if (host.startsWith("www.", ignoreCase = true)) {
            host.substring(4)
        } else {
            host
        }
    }

    /**
     * Strips punctuation characters that are often mistakenly attached to URLs by social sharing apps.
     */
    private fun cleanTrailingPunctuation(url: String): String {
        var result = url
        while (result.isNotEmpty()) {
            val last = result.last()
            val shouldDrop = when (last) {
                '.', ',', ';', '>', '"', '\'' -> true
                ')' -> result.count { it == ')' } > result.count { it == '(' }
                ']' -> result.count { it == ']' } > result.count { it == '[' }
                else -> false
            }
            if (shouldDrop) {
                result = result.dropLast(1)
            } else {
                break
            }
        }
        return result
    }
}
