package com.authbox.android

import org.junit.Assert.*
import org.junit.Test

class RegistrationStoreTest {
    @Test fun existingAccountAndDraftCannotBeReplaced() {
        TestVault().use {
            val before = canonical(it.saved())
            assertThrows(IllegalArgumentException::class.java) { it.repository.prepareRegistration("New synthetic password") }
            assertEquals(before, canonical(it.saved()))
        }
    }
}
