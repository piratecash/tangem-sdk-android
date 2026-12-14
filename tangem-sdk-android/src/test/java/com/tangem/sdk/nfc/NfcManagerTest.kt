package com.tangem.sdk.nfc

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import androidx.lifecycle.LifecycleOwner
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier
import kotlin.coroutines.CoroutineContext

class NfcManagerTest {

    @After
    fun tearDown() {
        unmockkStatic(NfcAdapter::class, IsoDep::class)
    }

    @Test
    fun readingIsActive_fieldIsVolatile() {
        val field = NfcManager::class.java.getDeclaredField("readingIsActive")

        assertTrue(Modifier.isVolatile(field.modifiers))
    }

    @Test
    fun onStop_clearsReadingIsActiveBeforeDetachingListener() {
        val nfcManager = NfcManager()
        val deferredDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
        }
        nfcManager.reader.listener = nfcManager
        nfcManager.reader.scope = CoroutineScope(deferredDispatcher + Job())
        nfcManager.readingIsActive = true

        nfcManager.onStop(mockk<LifecycleOwner>(relaxed = true))

        assertFalse(nfcManager.readingIsActive)
        assertNull(nfcManager.reader.listener)
    }

    @Test
    fun onTagDiscovered_whenReadingInactiveAndCloseThrowsSecurityException_ignoresTagAndClosesOnceWithoutThrowing() {
        mockkStatic(NfcAdapter::class, IsoDep::class)
        val activity = mockk<Activity>(relaxed = true)
        val nfcAdapter = mockk<NfcAdapter>()
        val tag = mockk<Tag>()
        val isoDep = mockk<IsoDep>()
        every { NfcAdapter.getDefaultAdapter(activity) } returns nfcAdapter
        every { nfcAdapter.ignore(tag, any(), null, null) } returns true
        every { IsoDep.get(tag) } returns isoDep
        every { isoDep.close() } throws SecurityException("Permission Denial: Tag (ID: 01020304) is out of date")

        val nfcManager = NfcManager().apply {
            setCurrentActivity(activity)
            readingIsActive = false
        }

        nfcManager.onTagDiscovered(tag)

        verify(exactly = 1) { nfcAdapter.ignore(tag, any(), null, null) }
        verify(exactly = 1) { isoDep.close() }
    }
}
