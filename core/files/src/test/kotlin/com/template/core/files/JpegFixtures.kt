package com.template.core.files

import java.util.Base64

/**
 * Real encoder-produced JPEG fixtures for the structural completeness check
 * ([AppFileStore.hasCompleteJpegScan]). Bitmap.compress cannot produce these
 * shapes (it only emits baseline single-scan JPEGs without restart markers),
 * so they were generated locally with Pillow (libjpeg) from a 64x48 RGB
 * gradient and verified to decode (Pillow + Java ImageIO) and to carry the
 * expected marker structure. Both are bog-standard libjpeg output that
 * Android BitmapFactory decodes (progressive DCT and restart intervals are
 * standard features), so they are suitable for instrumented tests.
 *
 * [progressive] (822 bytes): SOF2 (progressive DCT), 10 SOS scans with
 *   interleaved DHT segments, no restart markers. Scan layout
 *   (SOS marker offset -> entropy-data range):
 *   scan1  SOS@229 data 243..287, scan2 SOS@312 data 322..376,
 *   scan3  SOS@401 data 411..430, scan4 SOS@459 data 469..492,
 *   scan5  SOS@517 data 527..531, scan6 SOS@557 data 567..586,
 *   scan7  SOS@586 data 600..609, scan8 SOS@635 data 645..654,
 *   scan9  SOS@683 data 693..715, scan10 SOS@743 data 753..820, EOI@820.
 *
 * [restartMarker] (1002 bytes): baseline SOF0 + DRI (restart interval = 1
 *   MCU) + 11 RSTn markers inside the single scan. Layout:
 *   SOS@615, entropy data 629..1000 (RSTn markers interleaved), EOI@1000.
 */
internal object JpegFixtures {

    /** Progressive (multi-SOS) JPEG — 10 scans. */
    val progressive: ByteArray by lazy { decode(PROGRESSIVE_B64) }

    /** Baseline JPEG with DRI + RSTn restart markers in the scan. */
    val restartMarker: ByteArray by lazy { decode(RESTART_B64) }

    private fun decode(b64: String): ByteArray =
        Base64.getDecoder().decode(b64.filter { !it.isWhitespace() })

    private const val PROGRESSIVE_B64 =
        """
/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAx
NDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIy
MjIyMjIyMjL/wgARCAAwAEADASIAAhEBAxEB/8QAGAABAAMBAAAAAAAAAAAAAAAAAwECBQb/xAAYAQEBAQEBAAAAAAAAAAAAAAAE
AwYCBf/aAAwDAQACEAMQAAAB4dnbrkHdrMBnazQZ2szBdn8zEgztZoM7WYDPSTstnY+IBnazAZ6ScEu2b9T/xAAXEAADAQAAAAAA
AAAAAAAAAAAAAQIh/9oACAEBAAEFAlIpFIpFIpFIpFIpFIpFIpFIpFIpFIpFIpFIpFIpFIpFIpFI9FIpFIpFIpHopFIpFIpFI9FI
pP/EABcRAAMBAAAAAAAAAAAAAAAAAAACAxH/2gAIAQMBAT8BSglBKCUEoJQShJ9EoJQk+k6Yf//EABsRAAICAwEAAAAAAAAAAAAA
AAABAgQDETES/9oACAECAQE/AUIQhCEWbca8NvohFm3GvDb6ZM08s/cz/8QAFxAAAwEAAAAAAAAAAAAAAAAAECBhQP/aAAgBAQAG
PwLfHjw//8QAGBAAAwEBAAAAAAAAAAAAAAAAASBBEED/2gAIAQEAAT8h71VVVVVVVFVSYcqpMOVUmNL/AP/aAAwDAQACAAMAAAAQ
8hE9pAd7Ad7e/8QAGBEBAQADAAAAAAAAAAAAAAAAAQAQESD/2gAIAQMBAT8Q7/8A9nn2cQ0X/8QAGxEBAQACAwEAAAAAAAAAAAAA
AQAxURFh4aH/2gAIAQIBAT8Qc5znOdk2sG/Ns52Tawb82yJOV+dHV//EABoQAAMBAQEBAAAAAAAAAAAAAAABYREhQaH/2gAIAQEA
AT8QkSJEiRIkSJEiRIkSJEiRIkSJEiQlLXxL0kSJEiRISlr4l6abPE+kiRIkSEpa+JemmzxPpIkSJEhKWviXpps8T6SJH//Z
    """

    private const val RESTART_B64 =
        """
/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAx
NDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIy
MjIyMjIyMjL/wAARCAAwAEADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUF
BAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVW
V1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi
4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAEC
AxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVm
Z2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq
8vP09fb3+Pn6/90ABAAB/9oADAMBAAIRAxEAPwDxCK19quRWvtV6K19quRWvtWkGZ0MSf//Q8oitfarsVr7VeitfarkVr7V6EGer
QxJ//9HgYrX2q5Fa+1XorX2q7Fa+1e5Bn11DEn//0uaitfarkVr7VeitfarkVr7V9RBn6PQxJ//T4SK19quxWvtV2K19quxWvtVQ
Z81QxJ//1OditfarkVr7VeitfarkVr7V3QZx0MSf/9WrFa+1XYrX2q9Fa+1XIrX2r2oM7aGJP//WvxWvtVyO2AGTwB3q9HbADJ4A
71BNmY7EGIx+tejmWbUsuo889ZPZd/8Agd2fU4Ss5s//14YrX2q5Fa+1XorX2q5Fa+1EGfnNDEn/0NKK19quxWvtV6K19quRWvtX
ZBnyVDEn/9Hq4rX2q5HbADJ4A71ejtgBk8Ad6gmzMdiDEY/WrzLNqWXUeeesnsu//A7s87CVnNn/0uwmzMdiDEY/WnxWvtV6K19q
uRWvtX51iMZWxdZ1qzu3+HkvI9bDYhRVkf/Z
    """
}
