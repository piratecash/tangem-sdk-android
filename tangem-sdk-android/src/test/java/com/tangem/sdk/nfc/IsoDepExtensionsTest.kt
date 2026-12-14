package com.tangem.sdk.nfc

import android.nfc.tech.IsoDep
import com.tangem.Log
import com.tangem.TangemSdkLogger
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class IsoDepExtensionsTest {

    @Test
    fun closeInternal_success_doesNotInvokeOnError() {
        val isoDep = mockk<IsoDep>()
        every { isoDep.close() } just runs
        var errorCount = 0

        isoDep.closeInternal { errorCount++ }

        assertEquals(0, errorCount)
        verify(exactly = 1) { isoDep.close() }
    }

    @Test
    fun closeInternal_ioException_invokesOnError() {
        val isoDep = mockk<IsoDep>()
        every { isoDep.close() } throws IOException("Tag connection lost")
        var errorCount = 0

        isoDep.closeInternal { errorCount++ }

        assertEquals(1, errorCount)
        verify(exactly = 1) { isoDep.close() }
    }

    @Test
    fun closeInternal_securityException_invokesOnError() {
        val isoDep = mockk<IsoDep>()
        every { isoDep.close() } throws SecurityException("Permission Denial: Tag (ID: 01020304) is out of date")
        val messages = mutableListOf<String>()
        val logger = object : TangemSdkLogger {
            override fun log(message: () -> String, level: Log.Level) {
                if (level == Log.Level.Nfc) messages += message()
            }
        }
        var errorCount = 0

        Log.addLogger(logger)
        try {
            isoDep.closeInternal { errorCount++ }
        } finally {
            Log.removeLogger(logger)
        }

        assertEquals(1, errorCount)
        verify(exactly = 1) { isoDep.close() }
        assertTrue(messages.any { it.contains("SecurityException") })
        assertFalse(messages.any { it.contains("01020304") })
    }

    @Test
    fun closeInternal_unexpectedRuntimeException_rethrows() {
        val isoDep = mockk<IsoDep>()
        every { isoDep.close() } throws IllegalStateException("Unexpected failure")
        var errorCount = 0

        assertThrows(IllegalStateException::class.java) {
            isoDep.closeInternal { errorCount++ }
        }

        assertEquals(0, errorCount)
    }
}
