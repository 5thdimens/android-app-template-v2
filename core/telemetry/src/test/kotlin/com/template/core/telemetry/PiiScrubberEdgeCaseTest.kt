package com.template.core.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiScrubberEdgeCaseTest {

    @Test
    fun quotedCredential_escapedDoubleQuote_masksWholeValue() {
        val out = PiiScrubber.scrub("""{"password":"pass\"secretword"}""")
        assertEquals("""{"password":***}""", out)
        assertFalse(out.contains("secretword"))
    }

    @Test
    fun quotedCredential_escapedTokenTail_isFullyMasked() {
        val out = PiiScrubber.scrub("""{"token": "tok\"rest_of_token"}""")
        assertFalse(out.contains("rest_of_token"))
        assertTrue(out.endsWith("***}"))

        val single = PiiScrubber.scrub("password='it\\'s secret'")
        assertFalse(single.contains("secret"))
        assertFalse(single.contains("it"))
    }

    @Test
    fun quotedCredential_escapedBackslashParity_handlesEvenAndOddBackslashes() {
        // Value: abc\<space>def ghi (escaped backslash then space inside quote).
        val evenSlash = "{\"token\":\"abc\\\\ def ghi\"}"
        assertEquals("{\"token\":***}", PiiScrubber.scrub(evenSlash))

        // Three backslashes before quote (odd parity: escaped backslash + escaped quote)
        // inside a properly closed quoted value.
        val oddSlashClosed = """{"token":"abc\\\" def ghi"}"""
        assertEquals("""{"token":***}""", PiiScrubber.scrub(oddSlashClosed))
    }

    @Test
    fun oversizedQuotedCredential_cutInsideValue_doesNotUnmaskTailWords() {
        val secretWord = "b".repeat(30)
        val secretWord2 = "c".repeat(60)
        val text = "x".repeat(4040) + " token=\"" + "alpha" + " " + secretWord + " " + secretWord2 + "\"" + "y".repeat(200)

        val out = PiiScrubber.scrub(text)

        assertTrue(out.endsWith("…[truncated]"))
        assertFalse("secret word after *** leaked: $out", out.contains(secretWord))
        assertFalse(out.contains(secretWord2))
        assertFalse("partial credential assignment should be backed off cleanly", out.contains("token="))
    }

    @Test
    fun oversizedQuotedCredential_trailingEscapedQuoteBeforeSpace_doesNotLeakTail() {
        // head after separator cut ends inside token="abc\" def (escaped quote
        // makes a naive "starts and ends with quote" check think it is closed).
        val text = "x".repeat(3990) + " token=\"abc\\\" def ghi" + "y".repeat(500)

        val out = PiiScrubber.scrub(text)

        assertTrue(out.endsWith("…[truncated]"))
        assertFalse("credential value fragment leaked: $out", out.contains("abc"))
        assertFalse(out.contains("def"))
        assertFalse(out.contains("ghi"))
        assertFalse("incomplete credential key should be dropped", out.contains("token="))
    }

    @Test
    fun oversizedProseWithApostrophe_retainsFullHead() {
        val text = "Worker can't finish upload for item 42 " + "x".repeat(5000)

        val out = PiiScrubber.scrub(text)

        assertTrue(out.endsWith("…[truncated]"))
        assertTrue(
            "ordinary apostrophe must not shrink truncated head: $out",
            out.startsWith("Worker can't finish upload for item 42"),
        )
    }

    @Test
    fun oversizedProseWithQuotedWordAndApostrophe_retainsFullHead() {
        val text = "Retry policy \"strict\" didn't apply after timeout while syncing " + "y".repeat(5000)

        val out = PiiScrubber.scrub(text)

        assertTrue(
            "balanced quotes + later apostrophe must not shrink retained head: $out",
            out.startsWith("Retry policy \"strict\" didn't apply after timeout while syncing"),
        )
        assertFalse("truncated prose contains no credential and must stay unmasked", out.contains("***"))
    }

    @Test
    fun oversizedClosedQuotedCredentialAfterApostrophe_isMaskedWithoutDroppingHead() {
        val text = "can't retry: token=\"secret\" " + "z".repeat(5000)

        val out = PiiScrubber.scrub(text)

        assertTrue(out.endsWith("…[truncated]"))
        assertTrue("surrounding prose should survive: $out", out.startsWith("can't retry: token=***"))
        assertFalse(out.contains("secret"))
    }

    @Test
    fun oversizedUnquotedInput_stillCutsAtLastSeparator() {
        val text = ("word1 word2 " + "z".repeat(5000))
        val out = PiiScrubber.scrub(text)
        assertTrue(out.endsWith("…[truncated]"))
        assertTrue(out.startsWith("word1"))
    }

    @Test
    fun bearerToken_withBase64Padding_masksWholeToken() {
        assertEquals("Bearer ***", PiiScrubber.scrub("Bearer abc123=="))
        assertEquals("Bearer ***", PiiScrubber.scrub("Bearer abc=def"))
    }
}
