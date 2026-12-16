package com.template.core.telemetry

/**
 * Masks PII-shaped substrings before a log line reaches any sink
 * (blueprint §3.4B middleware). This is defence-in-depth on top of the
 * codebase rule "never put user data/paths in log messages": callers may
 * log freely, but emails, bearer/JWT tokens, credential-shaped
 * `key=value` pairs and absolute private paths are stripped here so a
 * slip cannot persist into the rotating file or a future remote sink.
 */
object PiiScrubber {

    private const val MASK = "***"

    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

    // JWTs: three base64url segments, header segment starts with eyJ.
    private val JWT = Regex("""eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")

    // Bearer <token> / Authorization: <token>
    private val BEARER = Regex(
        """(?i)\b(authorization|bearer)(?:\s*:\s*|\s+)(?:bearer\s+)?[A-Za-z0-9._~+/\-]+""",
    )

    // key=value / key: value credential pairs (password, token, api_key, secret…).
    private val CREDENTIAL_PAIR = Regex(
        """(?i)\b(password|passwd|pwd|token|api[_-]?key|secret|access[_-]?key)\b(\s*[:=]\s*)("[^"]*"|'[^']*'|\S+)""",
    )

    // Absolute filesystem paths (private sandbox paths embed package/user ids).
    private val ABS_PATH = Regex("""/(?:data|storage|sdcard|home|tmp|var)/\S+""")

    // Candidate digit runs (card/account/phone-shaped); the digit-count
    // check in scrub() decides which ones are actually masked.
    private val LONG_DIGITS = Regex("""\d[\d\s-]{7,}\d""")
    private const val MIN_ID_DIGITS = 12

    fun scrub(text: String): String {
        // Newlines would forge extra lines in the line-oriented file sink;
        // flatten them before any pattern work.
        var out = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        out = BEARER.replace(out) { "${it.groupValues[1]} $MASK" }
        out = JWT.replace(out, MASK)
        out = CREDENTIAL_PAIR.replace(out) { "${it.groupValues[1]}${it.groupValues[2]}$MASK" }
        out = EMAIL.replace(out, MASK)
        out = ABS_PATH.replace(out, "<path>")
        // Digit runs only count as identifiers at 12+ digits — shorter runs
        // (ISO dates like 2026-12-09, counts) must survive untouched.
        out = LONG_DIGITS.replace(out) { match ->
            if (match.value.count { it.isDigit() } >= MIN_ID_DIGITS) MASK else match.value
        }
        return out
    }

    /** Throwable rendering for sinks: type only. Messages/stacks embed paths/SQL. */
    fun throwableType(throwable: Throwable?): String? =
        throwable?.let { it.javaClass.name }
}
