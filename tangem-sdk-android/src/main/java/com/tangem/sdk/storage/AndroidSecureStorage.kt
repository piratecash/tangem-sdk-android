package com.tangem.sdk.storage

import android.content.Context
import at.favre.lib.armadillo.Armadillo
import at.favre.lib.armadillo.ArmadilloSharedPreferences
import com.tangem.common.extensions.hexToBytes
import com.tangem.common.extensions.toHexString
import com.tangem.common.services.secure.ClearableSecureStorage
import com.tangem.common.services.secure.SecureStorage

/**
 * Created by Anton Zhilenkov on 25/07/2021.
 */
class AndroidSecureStorage(
    private val preferences: ArmadilloSharedPreferences,
) : ClearableSecureStorage {

    override fun get(account: String): ByteArray? {
        return preferences.getString(account, null)?.hexToBytes()
    }

    override fun getAsString(key: String): String? {
        return preferences.getString(key, null)
    }

    override fun store(key: String, value: String) {
        preferences.edit().putString(key, value).apply()
    }

    override fun store(data: ByteArray, account: String, overwrite: Boolean) {
        preferences.edit().putString(account, data.toHexString()).apply()
    }

    override fun delete(account: String) {
        preferences.edit().remove(account).apply()
    }

    override fun storeKey(key: ByteArray, account: String) {
        store(key, account)
    }

    override fun readKey(account: String): ByteArray? {
        return get(account)
    }

    override fun clearAll(): Boolean {
        return preferences.edit().clear().commit()
    }
}

fun SecureStorage.Companion.createEncryptedSharedPreferences(
    context: Context,
    storageName: String,
): ArmadilloSharedPreferences = Armadillo.create(context, storageName).encryptionFingerprint(context).build()

fun SecureStorage.Companion.create(context: Context): SecureStorage {
    return create(context, "tangemSdkStorage")
}

fun SecureStorage.Companion.create(context: Context, storageName: String): SecureStorage {
    val sharedPreferences = createEncryptedSharedPreferences(context, storageName)
    return AndroidSecureStorage(sharedPreferences)
}
