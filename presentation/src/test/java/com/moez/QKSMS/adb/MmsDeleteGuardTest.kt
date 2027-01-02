package dev.octoshrimpy.quik.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MmsDeleteGuardTest {
    private val record = MmsFingerprintRecord(
        id = 30,
        date = 1700000000,
        dateSent = null,
        messageId = "m\"id",
        messageType = 132,
        messageBox = 1,
        read = 0,
        subject = "[Web발신]",
        threadId = 38,
        textParts = listOf(MmsTextPart(11, "hello,\n세계\t\u0001"), MmsTextPart(12, ""))
    )

    /** Binder's MmsFingerprintTest checks the same record against the same digest. */
    @Test
    fun fingerprintMatchesBinderCanonicalJson() {
        assertEquals(
            "a8e229b96c36e3dc1ad3778830edf8f80e3663a3f02915ca345a0462a927a8a3",
            MmsDeleteGuard.fingerprint(record)
        )
    }

    @Test
    fun everyCoveredValueChangesTheFingerprint() {
        val base = MmsDeleteGuard.fingerprint(record)
        listOf(
            record.copy(read = 1),
            record.copy(messageBox = 2),
            record.copy(dateSent = 1700000000),
            record.copy(subject = ""),
            record.copy(messageId = ""),
            record.copy(threadId = 39),
            record.copy(textParts = listOf(MmsTextPart(11, "hello,\n세계\t\u0001"))),
            record.copy(textParts = listOf(MmsTextPart(11, "changed"), MmsTextPart(12, ""))),
            record.copy(textParts = record.textParts.reversed())
        ).forEach { changed ->
            assertNotEquals(changed.toString(), base, MmsDeleteGuard.fingerprint(changed))
        }
    }

    @Test
    fun noTextPartsIsAnEmptyList() {
        assertEquals(
            sha256Hex(
                "{\"_id\":1,\"date\":2,\"date_sent\":null,\"m_id\":\"\",\"m_type\":null," +
                    "\"msg_box\":1,\"read\":1,\"sub\":\"\",\"text_parts\":[],\"thread_id\":3}"
            ),
            MmsDeleteGuard.fingerprint(
                MmsFingerprintRecord(1, 2, null, "", null, 1, 1, "", 3, emptyList())
            )
        )
    }
}
