package dev.octoshrimpy.quik.adb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeCallersTest {
    private val binder = "ac.circles.binder.android.dev"
    private val binderCert = BridgeCallers.hexToBytes(
        "fca8720c88771743d7e832e5f12976b6964d5aa12bc25dbe6f81a85834d70960"
    )

    @Test
    fun trustsBinderOnlyWithItsCertificate() {
        val signedByBinderKey = { name: String, digest: ByteArray ->
            name == binder && digest.contentEquals(binderCert)
        }
        assertTrue(BridgeCallers.isTrusted(arrayOf(binder), signedByBinderKey))
        assertTrue(BridgeCallers.isTrusted(arrayOf("com.example.shared", binder), signedByBinderKey))

        val otherKey = { _: String, _: ByteArray -> false }
        assertFalse(BridgeCallers.isTrusted(arrayOf(binder), otherKey))
    }

    @Test
    fun refusesUnlistedPackagesEvenWhenSignedWithTheSameKey() {
        val anyCert = { _: String, _: ByteArray -> true }
        assertFalse(BridgeCallers.isTrusted(arrayOf("com.example.other"), anyCert))
        assertFalse(BridgeCallers.isTrusted(arrayOf("ac.circles.binder.android"), anyCert))
        assertFalse(BridgeCallers.isTrusted(emptyArray(), anyCert))
        assertFalse(BridgeCallers.isTrusted(null, anyCert))
    }

    @Test
    fun decodesCertificateDigests() {
        assertEquals(32, binderCert.size)
        assertArrayEquals(byteArrayOf(0x00, 0x7f, 0x80.toByte(), 0xff.toByte()), BridgeCallers.hexToBytes("007f80ff"))
    }
}
