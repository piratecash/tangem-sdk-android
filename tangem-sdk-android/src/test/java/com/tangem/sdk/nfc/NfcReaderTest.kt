package com.tangem.sdk.nfc

import com.tangem.common.core.TangemSdkError
import com.tangem.common.nfc.ReadingActiveListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.coroutines.CoroutineContext

class NfcReaderTest {

    private lateinit var reader: NfcReader
    private lateinit var listener: RecordingReadingActiveListener
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        listener = RecordingReadingActiveListener()
        scope = CoroutineScope(Dispatchers.Unconfined + Job())
        reader = NfcReader().apply {
            scope = this@NfcReaderTest.scope
            this.listener = this@NfcReaderTest.listener
        }
    }

    @Test
    fun startSession_readerModeEnabled_doesNotRestartReaderMode() {
        assertReadingActivatedWithoutRestartingReaderMode(reader::startSession)
    }

    @Test
    fun resumeSession_readerModeEnabled_doesNotRestartReaderMode() {
        assertReadingActivatedWithoutRestartingReaderMode(reader::resumeSession)
    }

    @Test
    fun stopSession_cancelledScope_clearsReadingIsActiveImmediately() {
        reader.startSession()
        assertTrue(listener.readingIsActive)

        scope.cancel()
        reader.stopSession()

        assertFalse(listener.readingIsActive)
    }

    @Test
    fun stopSession_deferredDispatcherAndListenerCleared_clearsReadingIsActiveSynchronously() {
        val queuedTasks = mutableListOf<Runnable>()
        val deferredDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                queuedTasks += block
            }
        }
        reader.scope = CoroutineScope(deferredDispatcher + Job())
        listener.readingIsActive = true

        reader.stopSession(cancelled = true)
        reader.listener = null

        assertFalse(listener.readingIsActive)
        queuedTasks.forEach(Runnable::run)
        assertFalse(listener.readingIsActive)
    }

    @Test
    fun stopSession_cancelledTrueWithActiveScope_clearsReadingIsActiveAndCancelsScopeWithUserCancelled() {
        val job = Job()
        var completionCause: Throwable? = null
        job.invokeOnCompletion { completionCause = it }
        reader.scope = CoroutineScope(Dispatchers.Unconfined + job)

        reader.startSession()
        assertTrue(listener.readingIsActive)

        reader.stopSession(cancelled = true)

        assertFalse(listener.readingIsActive)
        assertTrue(job.isCancelled)
        assertTrue(completionCause is CancellationException)
        assertTrue(completionCause?.cause is TangemSdkError.UserCancelled)
    }

    private fun assertReadingActivatedWithoutRestartingReaderMode(action: () -> Unit) {
        action()

        assertEquals(
            listOf(Event.ReadingActive),
            listener.events,
        )
        assertTrue(listener.readingIsActive)
    }

    private class RecordingReadingActiveListener : ReadingActiveListener {
        val events = mutableListOf<Event>()

        override var readingIsActive: Boolean = false
            set(value) {
                field = value
                events += Event.ReadingActive
            }

        override fun onForceEnableReadingMode() {
            events += Event.ReaderModeEnabled
        }

        override fun onForceDisableReadingMode() = Unit
    }

    private enum class Event {
        ReaderModeEnabled,
        ReadingActive,
    }
}
