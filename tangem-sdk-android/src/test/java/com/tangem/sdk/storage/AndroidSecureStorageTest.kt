package com.tangem.sdk.storage

import android.content.SharedPreferences
import at.favre.lib.armadillo.ArmadilloSharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidSecureStorageTest {

    @Test
    fun clearAll_commitSucceeds_returnsTrue() {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val prefs = mockk<ArmadilloSharedPreferences>(relaxed = true)
        every { prefs.edit() } returns editor
        every { editor.clear() } returns editor
        every { editor.commit() } returns true

        val storage = AndroidSecureStorage(prefs)

        assertTrue(storage.clearAll())
        verify(exactly = 1) { editor.clear() }
        verify(exactly = 1) { editor.commit() }
    }

    @Test
    fun clearAll_commitFails_returnsFalse() {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val prefs = mockk<ArmadilloSharedPreferences>(relaxed = true)
        every { prefs.edit() } returns editor
        every { editor.clear() } returns editor
        every { editor.commit() } returns false

        val storage = AndroidSecureStorage(prefs)

        assertFalse(storage.clearAll())
    }

    @Test
    fun store_afterClearAll_usesFreshEditorInstance() {
        val firstEditor = mockk<SharedPreferences.Editor>(relaxed = true)
        val clearEditor = mockk<SharedPreferences.Editor>(relaxed = true)
        val secondEditor = mockk<SharedPreferences.Editor>(relaxed = true)
        val prefs = mockk<ArmadilloSharedPreferences>(relaxed = true)
        every { prefs.edit() } returnsMany listOf(firstEditor, clearEditor, secondEditor)
        every { firstEditor.putString(any(), any()) } returns firstEditor
        every { clearEditor.clear() } returns clearEditor
        every { clearEditor.commit() } returns true
        every { secondEditor.putString(any(), any()) } returns secondEditor

        val storage = AndroidSecureStorage(prefs)
        storage.store("k1", "v1")
        assertTrue(storage.clearAll())
        storage.store("k2", "v2")

        verify(exactly = 3) { prefs.edit() }
        verify(exactly = 1) { firstEditor.putString("k1", "v1") }
        verify(exactly = 1) { clearEditor.clear() }
        verify(exactly = 1) { secondEditor.putString("k2", "v2") }
    }
}
