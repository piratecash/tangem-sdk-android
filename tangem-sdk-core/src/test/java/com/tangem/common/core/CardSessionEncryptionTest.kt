package com.tangem.common.core

import com.tangem.Message
import com.tangem.SessionViewDelegate
import com.tangem.ViewDelegateMessage
import com.tangem.WrongValueType
import com.tangem.common.CompletionResult
import com.tangem.common.UserCodeType
import com.tangem.common.apdu.CommandApdu
import com.tangem.common.apdu.Instruction
import com.tangem.common.apdu.ResponseApdu
import com.tangem.common.card.Card
import com.tangem.common.card.EllipticCurve
import com.tangem.common.card.EncryptionMode
import com.tangem.common.card.FirmwareVersion
import com.tangem.common.extensions.VoidCallback
import com.tangem.common.json.JSONRPCConverter
import com.tangem.common.json.MoshiJsonConverter
import com.tangem.common.nfc.CardReader
import com.tangem.common.services.InMemoryStorage
import com.tangem.common.tlv.TlvBuilder
import com.tangem.common.tlv.TlvTag
import com.tangem.crypto.CryptoUtils
import com.tangem.crypto.bip39.Wordlist
import com.tangem.crypto.hdWallet.bip32.ExtendedPrivateKey
import com.tangem.operations.resetcode.ResetCodesViewDelegate
import com.tangem.operations.wallet.CreateWalletCommand
import com.tangem.operations.wallet.CreateWalletTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.junit.Before
import org.junit.Test
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CardSessionEncryptionTest {

    @Before
    fun setUp() {
        CryptoUtils.initCrypto()
    }

    @Test
    fun send_openSessionFailure_abortsWithoutSendingProtectedCommand() {
        val sentInstructions = mutableListOf<Int>()
        val reader = FakeCardReader { apdu ->
            sentInstructions.add(apdu.ins)
            CompletionResult.Failure(TangemSdkError.CryptoUtilsError("Handshake failed"))
        }
        val environment = SessionEnvironment(
            config = Config(),
            secureStorage = InMemoryStorage(),
        ).apply {
            encryptionMode = EncryptionMode.Strong
            encryptionKey = null
        }
        val session = createSession(reader, environment)
        val latch = CountDownLatch(1)
        var captured: CompletionResult<ResponseApdu>? = null

        reader.emitTag(TagType.Nfc)
        val protectedApdu = CommandApdu(Instruction.CreateWallet, byteArrayOf(1, 2, 3))
        session.send(protectedApdu, retryOnTagLost = false) { result ->
            captured = result
            latch.countDown()
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertTrue(captured is CompletionResult.Failure)
        assertEquals(listOf(Instruction.OpenSession.code), sentInstructions)
    }

    @Test
    fun send_tagLostWithRetryDisabled_failsImmediatelyWithoutWaitingForReplacementTag() {
        val sentInstructions = mutableListOf<Int>()
        val reader = FakeCardReader { apdu ->
            sentInstructions.add(apdu.ins)
            CompletionResult.Failure(TangemSdkError.TagLost())
        }
        val environment = SessionEnvironment(
            config = Config(),
            secureStorage = InMemoryStorage(),
        ).apply {
            encryptionMode = EncryptionMode.Strong
            encryptionKey = ByteArray(32) { 7 }
        }
        val session = createSession(reader, environment)
        val latch = CountDownLatch(1)
        var captured: CompletionResult<ResponseApdu>? = null

        reader.emitTag(TagType.Nfc)
        val protectedApdu = CommandApdu(Instruction.CreateWallet, byteArrayOf(1, 2, 3))
        session.send(protectedApdu, retryOnTagLost = false) { result ->
            captured = result
            latch.countDown()
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val failure = captured as? CompletionResult.Failure
        assertTrue(failure?.error is TangemSdkError.TagLost)
        assertEquals(listOf(Instruction.CreateWallet.code), sentInstructions)
    }

    @Test
    fun send_nullTagWithRetryDisabled_failsImmediatelyWithTagLost() {
        val sentInstructions = mutableListOf<Int>()
        val reader = FakeCardReader { apdu ->
            sentInstructions.add(apdu.ins)
            CompletionResult.Failure(TangemSdkError.UnknownError())
        }
        val environment = SessionEnvironment(
            config = Config(),
            secureStorage = InMemoryStorage(),
        ).apply {
            encryptionMode = EncryptionMode.Strong
            encryptionKey = ByteArray(32) { 7 }
        }
        val session = createSession(reader, environment)
        val latch = CountDownLatch(1)
        var captured: CompletionResult<ResponseApdu>? = null

        reader.emitTag(null)
        val protectedApdu = CommandApdu(Instruction.CreateWallet, byteArrayOf(1, 2, 3))
        session.send(protectedApdu, retryOnTagLost = false) { result ->
            captured = result
            latch.countDown()
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val failure = captured as? CompletionResult.Failure
        assertTrue(failure?.error is TangemSdkError.TagLost)
        assertTrue(sentInstructions.isEmpty())
    }

    @Test
    fun send_unexpectedReaderExceptionWithRetryDisabled_invokesFailureCallback() {
        val reader = FakeCardReader {
            throw ArrayIndexOutOfBoundsException("truncated response")
        }
        val environment = SessionEnvironment(
            config = Config(),
            secureStorage = InMemoryStorage(),
        ).apply {
            encryptionMode = EncryptionMode.Strong
            encryptionKey = ByteArray(32) { 7 }
        }
        val session = createSession(reader, environment)
        val latch = CountDownLatch(1)
        var captured: CompletionResult<ResponseApdu>? = null

        reader.emitTag(TagType.Nfc)
        val protectedApdu = CommandApdu(Instruction.CreateWallet, byteArrayOf(1, 2, 3))
        session.send(protectedApdu, retryOnTagLost = false) { result ->
            captured = result
            latch.countDown()
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertTrue(captured is CompletionResult.Failure)
    }

    @Test
    fun createWalletTask_withPrivateKey_forcesStrongEncryptionAndClearsOldKey() {
        val reader = FakeCardReader {
            CompletionResult.Failure(TangemSdkError.CryptoUtilsError("Stop after handshake"))
        }
        val card = importEligibleCard()
        val environment = SessionEnvironment(
            config = Config(),
            secureStorage = InMemoryStorage(),
        ).apply {
            this.card = card
            encryptionMode = EncryptionMode.None
            encryptionKey = ByteArray(16) { 9 }
        }
        val session = createSession(reader, environment)
        val latch = CountDownLatch(1)
        val privateKey = ExtendedPrivateKey(ByteArray(32) { 1 }, ByteArray(32) { 2 })

        reader.emitTag(TagType.Nfc)
        CreateWalletTask(EllipticCurve.Secp256k1, privateKey).run(session) {
            latch.countDown()
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertEquals(EncryptionMode.Strong, environment.encryptionMode)
        assertNull(environment.encryptionKey)
    }

    @Test
    fun createWalletCommand_directWithPrivateKey_forcesStrongEncryptionAndClearsOldKey() {
        val reader = FakeCardReader {
            CompletionResult.Failure(TangemSdkError.CryptoUtilsError("Stop after handshake"))
        }
        val card = importEligibleCard()
        val environment = SessionEnvironment(
            config = Config(),
            secureStorage = InMemoryStorage(),
        ).apply {
            this.card = card
            encryptionMode = EncryptionMode.None
            encryptionKey = ByteArray(16) { 9 }
        }
        val session = createSession(reader, environment)
        val latch = CountDownLatch(1)
        val privateKey = ExtendedPrivateKey(ByteArray(32) { 1 }, ByteArray(32) { 2 })

        reader.emitTag(TagType.Nfc)
        CreateWalletCommand(EllipticCurve.Secp256k1, privateKey).run(session) {
            latch.countDown()
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertEquals(EncryptionMode.Strong, environment.encryptionMode)
        assertNull(environment.encryptionKey)
    }

    @Test
    fun createWalletCommand_failedPreCheck_preservesExistingEncryptionState() {
        val sentInstructions = mutableListOf<Int>()
        val reader = FakeCardReader { apdu ->
            sentInstructions.add(apdu.ins)
            CompletionResult.Failure(TangemSdkError.UnknownError())
        }
        val card = importEligibleCard(supportedCurves = listOf(EllipticCurve.Secp256k1))
        val originalKey = ByteArray(32) { 5 }
        val environment = SessionEnvironment(
            config = Config(),
            secureStorage = InMemoryStorage(),
        ).apply {
            this.card = card
            encryptionMode = EncryptionMode.Fast
            encryptionKey = originalKey
        }
        val session = createSession(reader, environment)
        val latch = CountDownLatch(1)
        var captured: CompletionResult<*>? = null
        val privateKey = ExtendedPrivateKey(ByteArray(32) { 1 }, ByteArray(32) { 2 })

        CreateWalletCommand(EllipticCurve.Ed25519Slip0010, privateKey).run(session) { result ->
            captured = result
            latch.countDown()
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val failure = captured as? CompletionResult.Failure
        assertTrue(failure?.error is TangemSdkError.UnsupportedCurve)
        assertEquals(EncryptionMode.Fast, environment.encryptionMode)
        assertArrayEquals(originalKey, environment.encryptionKey)
        assertTrue(sentInstructions.isEmpty())
    }

    @Test
    fun send_malformedSessionKeyB_returnsCryptoUtilsErrorInsteadOfHanging() {
        val malformedHandshakeResponse = ResponseApdu(
            TlvBuilder().apply {
                append(TlvTag.Uid, ByteArray(16) { 3 })
                append(TlvTag.SessionKeyB, byteArrayOf(1, 2, 3))
            }.serialize() + byteArrayOf(0x90.toByte(), 0x00),
        )
        val reader = FakeCardReader { apdu ->
            if (apdu.ins == Instruction.OpenSession.code) {
                CompletionResult.Success(malformedHandshakeResponse)
            } else {
                CompletionResult.Failure(TangemSdkError.UnknownError())
            }
        }
        val environment = SessionEnvironment(
            config = Config(),
            secureStorage = InMemoryStorage(),
        ).apply {
            encryptionMode = EncryptionMode.Strong
            encryptionKey = null
        }
        val session = createSession(reader, environment)
        val latch = CountDownLatch(1)
        var captured: CompletionResult<ResponseApdu>? = null

        reader.emitTag(TagType.Nfc)
        val protectedApdu = CommandApdu(Instruction.CreateWallet, byteArrayOf(1, 2, 3))
        session.send(protectedApdu, retryOnTagLost = false) { result ->
            captured = result
            latch.countDown()
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val failure = captured as? CompletionResult.Failure
        assertTrue(failure?.error is TangemSdkError.CryptoUtilsError)
    }

    private fun importEligibleCard(
        supportedCurves: List<EllipticCurve> = listOf(EllipticCurve.Secp256k1),
    ): Card {
        val fixtureCard = readFixtureCard().copy(
            firmwareVersion = FirmwareVersion.KeysImportAvailable,
            supportedCurves = supportedCurves,
            wallets = emptyList(),
        )
        return fixtureCard.copy(settings = fixtureCard.settings.copy(isKeysImportAllowed = true))
    }

    private fun createSession(
        reader: FakeCardReader,
        environment: SessionEnvironment,
    ): CardSession {
        return CardSession(
            cardId = null,
            viewDelegate = NoOpSessionViewDelegate(),
            environment = environment,
            userCodeRepository = null,
            preflightReadFilter = null,
            reader = reader,
            jsonRpcConverter = JSONRPCConverter.shared(
                object : Wordlist {
                    override val words: List<String> = emptyList()
                },
            ),
            secureStorage = InMemoryStorage(),
        )
    }

    private fun readFixtureCard(): Card {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("jsonRpc/Card.json"))
        val json = stream.bufferedReader().use { it.readText() }
        return checkNotNull(MoshiJsonConverter.INSTANCE.fromJson(json))
    }

    private class FakeCardReader(
        private val onTransceive: (CommandApdu) -> CompletionResult<ResponseApdu>,
    ) : CardReader {
        private val _tag = MutableSharedFlow<TagType?>(
            replay = 1,
            extraBufferCapacity = 16,
        )
        override val tag: SharedFlow<TagType?> = _tag
        override var scope: CoroutineScope? = null

        fun emitTag(tagType: TagType?) {
            assertTrue(_tag.tryEmit(tagType))
        }

        override suspend fun transceiveApdu(apdu: CommandApdu): CompletionResult<ResponseApdu> = onTransceive(apdu)

        override fun transceiveApdu(apdu: CommandApdu, callback: CompletionCallback<ResponseApdu>) {
            callback(onTransceive(apdu))
        }

        override suspend fun transceiveRaw(apduData: ByteArray): CompletionResult<ByteArray?> =
            CompletionResult.Failure(TangemSdkError.UnknownError())

        override fun transceiveRaw(apduData: ByteArray, callback: CompletionCallback<ByteArray?>) {
            callback(CompletionResult.Failure(TangemSdkError.UnknownError()))
        }

        override fun startSession() = Unit
        override fun stopSession(cancelled: Boolean) = Unit
        override fun pauseSession() = Unit
        override fun resumeSession() = Unit
        override fun readSlixTag(callback: CompletionCallback<ResponseApdu>) = Unit
        override fun forceEnableReaderMode() = Unit
        override fun forceDisableReaderMode() = Unit
    }

    private class NoOpSessionViewDelegate : SessionViewDelegate {
        override val resetCodesViewDelegate: ResetCodesViewDelegate
            get() = error("Not used in encryption test")

        override fun onSessionStarted(
            cardId: String?,
            message: ViewDelegateMessage?,
            enableHowTo: Boolean,
            iconScanRes: Int?,
            productType: ProductType,
        ) = Unit

        override fun onSecurityDelay(ms: Int, totalDurationSeconds: Int, productType: ProductType) = Unit
        override fun onDelay(total: Int, current: Int, step: Int, productType: ProductType) = Unit
        override fun onTagLost(productType: ProductType) = Unit
        override fun onTagConnected() = Unit
        override fun onWrongCard(wrongValueType: WrongValueType) = Unit
        override fun onSessionStopped(message: Message?, onDialogHidden: () -> Unit) = onDialogHidden()
        override fun onError(error: TangemError) = Unit
        override fun requestUserCode(
            type: UserCodeType,
            isFirstAttempt: Boolean,
            showForgotButton: Boolean,
            cardId: String?,
            callback: CompletionCallback<String>,
        ) = Unit

        override fun requestUserCodeChange(type: UserCodeType, cardId: String?, callback: CompletionCallback<String>) = Unit
        override fun setConfig(config: Config) = Unit
        override fun setMessage(message: ViewDelegateMessage?) = Unit
        override fun dismiss() = Unit
        override fun attestationDidFail(isDevCard: Boolean, positive: VoidCallback, negative: VoidCallback) = Unit
        override fun attestationCompletedOffline(positive: VoidCallback, negative: VoidCallback, retry: VoidCallback) = Unit
        override fun attestationCompletedWithWarnings(positive: VoidCallback) = Unit
    }
}
