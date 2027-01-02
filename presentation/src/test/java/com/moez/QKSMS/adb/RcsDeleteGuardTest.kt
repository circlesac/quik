package dev.octoshrimpy.quik.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class RcsDeleteGuardTest {
    private val record = RcsFingerprintRecord(
        id = 5120,
        address = "15000000",
        body = "{\"message\":{\"generalPurposeCard\":\"광고\"}}\n\t\u0001\\",
        contentType = "application/vnd.gsma.botmessage.v1.0+json",
        date = 1700000000000,
        dateSent = null,
        read = 0,
        status = 0,
        threadId = 42,
        type = 1
    )

    /** Binder's RcsFingerprintTest checks the same row against the same digest. */
    @Test
    fun fingerprintMatchesBinderCanonicalJson() {
        assertEquals("fccf02959ff5575fe07a036d8b3efb5481dbdb623803271701f6bc51ee2436b9", RcsDeleteGuard.fingerprint(record))
    }

    @Test
    fun everyCoveredValueChangesTheFingerprint() {
        val base = RcsDeleteGuard.fingerprint(record)
        listOf(
            record.copy(id = 5121),
            record.copy(address = "15000001"),
            record.copy(body = "changed"),
            record.copy(contentType = "text/plain"),
            record.copy(date = 1700000000001),
            record.copy(dateSent = 1700000000000),
            record.copy(read = 1),
            record.copy(status = 1),
            record.copy(threadId = 43),
            record.copy(type = 2)
        ).forEach { changed ->
            assertNotEquals(changed.toString(), base, RcsDeleteGuard.fingerprint(changed))
        }
    }

    @Test
    fun missingValuesAreEmptyStringsAndNulls() {
        assertEquals(
            sha256Hex(
                "{\"_id\":1,\"address\":\"\",\"body\":\"\",\"content_type\":\"\",\"date\":2," +
                    "\"date_sent\":null,\"read\":null,\"status\":null,\"thread_id\":3,\"type\":null}"
            ),
            RcsDeleteGuard.fingerprint(RcsFingerprintRecord(1, "", "", "", 2, null, null, null, 3, null))
        )
    }
}
