package com.template.core.telemetry

/**
 * Masks PII-shaped substrings before a log line reaches any sink
 * (blueprint §3.4B middleware). This is defence-in-depth on top of the
 * codebase rule "never put user data/paths in log messages": callers may
 * log freely, but emails, bearer/JWT tokens, credential-shaped
 * `key=value` pairs, geo-coordinate pairs, phone-shaped numbers and
 * absolute private paths are stripped here so a slip cannot persist into
 * the rotating file or a future remote sink. Masking is shape-based:
 * ordinary diagnostics (dates, counts, epoch seconds, versions, IPs,
 * URL/prose path segments) are deliberately left intact.
 */
object PiiScrubber {

    private const val MASK = "***"

    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

    // JWTs: three base64url segments, header segment starts with eyJ.
    private val JWT = Regex("""eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")

    // Authorization headers carry a scheme plus credentials (Bearer JWT,
    // Basic base64, Digest parameters…). Mask the whole header value to the
    // end of the line BEFORE newlines are flattened, otherwise schemes like
    // Basic leave the credential payload behind. A standalone Bearer token
    // (without the header name) is masked separately below.
    private val AUTH_HEADER = Regex(
        // Optional quote before the colon covers JSON shapes
        // ({"Authorization":"Basic …"}) where a `"` intervenes.
        """(?i)\b(authorization|proxy-authorization)["']?\s*:\s*[^\r\n]+""",
    )

    // Standalone `Bearer <token>` values (e.g. a log line that printed only
    // the header value).
    private val BEARER = Regex("""(?i)\b(bearer)\s+[A-Za-z0-9._~+/\-]+""")

    // key=value / key: value credential pairs, including compound keys
    // (access_token=…, refresh-token: …), JSON shapes ("password":"…",
    // "token": "…") and session/cookie pairs. Group 1 is the whole
    // preserved prefix (optional quote, key, optional quote, separator);
    // group 2 is the value being masked. The key part allows a word-char
    // prefix ending in the credential word, so `access_token` matches
    // where a leading `\btoken` could not (no boundary after `_`).
    private val CREDENTIAL_PAIR = Regex(
        """(?i)(["']?[A-Za-z0-9_-]*?(?:password|passwd|pwd|token|api[_-]?key|secret|access[_-]?key|session|cookie)(?:_id)?["']?\s*[:=]\s*)("[^"]*"|'[^']*'|\S+)""",
    )

    // Geo-coordinate pairs ("37.7749, -122.4194"), including GeoJSON
    // lon/lat order and labeled forms ("lat=…, lon=…"). Both numbers need
    // 4+ fractional digits and at most 3 integer digits, so dates,
    // versions, counts and ordinary decimal pairs are never masked.
    private val GEO_COORDS = Regex(
        """(?<![\d.])-?\d{1,3}\.\d{4,},\s*(?:[A-Za-z]{1,10}\s*[:=]\s*)?-?\d{1,3}\.\d{4,}\b""",
    )

    // Absolute filesystem paths (private sandbox paths embed package/user
    // ids). Narrowed to real path shapes: the match must not be preceded
    // by a word char or '.' (that would be a URL host segment, e.g.
    // "https://example.com/data/export") and must carry at least two
    // segments below the root (a prose/route mention like "/data/fields"
    // or "/var/log" is not a private path).
    private val ABS_PATH = Regex(
        // Multi-segment paths (last segment may contain a space and ends
        // in a dotted extension), plain multi-segment paths, and
        // single-segment dotted files (/tmp/photo.jpg — route mentions
        // like /data/fields or /var/log carry no extension segment and
        // deliberately survive).
        """(?<![\w.])/(?:data|storage|sdcard|home|tmp|var)(?:/\S+)+?/[^\s/]+(?: [^\s/]+)?\.[A-Za-z0-9]{1,5}\b""" +
            """|(?<![\w.])/(?:data|storage|sdcard|home|tmp|var)/\S+(?:/\S+)+""" +
            """|(?<![\w.])/(?:data|storage|sdcard|home|tmp|var)/[^\s/]+(?: [^\s/]+)?\.[A-Za-z0-9]{1,5}\b""",
    )

    // Candidate digit runs (card/account/phone-shaped); the digit-count
    // check in scrub() decides which ones are actually masked.
    private val LONG_DIGITS = Regex("""\d[\d\s-]{7,}\d""")
    private const val MIN_ID_DIGITS = 12

    // Phone-shaped numbers in the common formats: 10 digits as 3-3-4 with
    // separators/parens ("555-123-4567", "(555) 123-4567", "555.123.4567"),
    // or 11 digits with a leading country code ("+1 555 123 4567",
    // "1-555-123-4567"). The separator shape is required so plain
    // diagnostic numbers (epoch seconds, counts, ISO dates, IPs) are never
    // masked. Applied after LONG_DIGITS so a 12+ digit run containing a
    // phone-shaped substring is masked whole, never partially.
    private val PHONE = Regex(
        """\+\d{1,3}[\s.-]?(\(\d{3}\)\s?|\d{3}[\s.-])\d{3}[\s.-]\d{4}""" +
            """|\b1[\s.-]\d{3}[\s.-]\d{3}[\s.-]\d{4}""" +
            // Parenthesized area codes often omit the following separator: (555)123-4567.
            """|(?:\(\d{3}\)\s?|\d{3}[\s.-])\d{3}[\s.-]\d{4}""",
    )

    fun scrub(text: String): String {
        // Mask authorization headers while line boundaries still exist so a
        // header value cannot leak through a scheme-specific parser.
        var out = AUTH_HEADER.replace(text) { "${it.groupValues[1]}: $MASK" }
        out = BEARER.replace(out) { "${it.groupValues[1]} $MASK" }
        out = JWT.replace(out, MASK)
        // Newlines would forge extra lines in the line-oriented file sink;
        // flatten them before the remaining pattern work.
        out = out.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        out = CREDENTIAL_PAIR.replace(out) { "${it.groupValues[1]}$MASK" }
        out = EMAIL.replace(out, MASK)
        out = GEO_COORDS.replace(out, MASK)
        out = ABS_PATH.replace(out, "<path>")
        // Digit runs only count as identifiers at 12+ digits — shorter runs
        // (ISO dates like 2026-12-09, counts) must survive untouched. This
        // runs before PHONE so a 12+ digit run containing a phone-shaped
        // substring is masked whole, never partially.
        out = LONG_DIGITS.replace(out) { match ->
            if (match.value.count { it.isDigit() } >= MIN_ID_DIGITS) MASK else match.value
        }
        out = PHONE.replace(out, MASK)
        return out
    }

    /** Throwable rendering for sinks: type only. Messages/stacks embed paths/SQL. */
    fun throwableType(throwable: Throwable?): String? =
        throwable?.let { it.javaClass.name }
}
