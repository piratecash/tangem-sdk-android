package com.tangem.sdk.nfc

import android.nfc.tech.IsoDep
import com.tangem.Log
import java.io.IOException

internal fun IsoDep.connectInternal(onError: () -> Unit) {
    Log.nfc { "connectInternal" }
    try {
        this.connect()
    } catch (e: IOException) {
        Log.nfc { "connectInternal error $e" }
        onError()
    }
}

internal fun IsoDep.closeInternal(onError: () -> Unit) {
    Log.nfc { "closeInternal" }
    try {
        this.close()
    } catch (e: Exception) {
        // SecurityException happens when a tag has been ignored or has left and is out of date
        if (e !is IOException && e !is SecurityException) throw e
        Log.nfc { "closeInternal error ${e.javaClass.simpleName}" }
        onError()
    }
}
