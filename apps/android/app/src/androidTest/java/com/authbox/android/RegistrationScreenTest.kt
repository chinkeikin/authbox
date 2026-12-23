package com.authbox.android

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test

class RegistrationScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun freshDeviceOffersOnlyGoogleSignIn() {
        UiFixture(compose, withVault = false).use { fixture ->
            fixture.waitText("使用 Google 登录")
            compose.onNodeWithText("使用 Google 登录").assertIsEnabled()
            compose.onNodeWithText("从备份文件恢复").assertExists()
            compose.onAllNodesWithText("主密码").assertCountEquals(0)
        }
    }
}
