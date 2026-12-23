package com.authbox.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SecurityScreenTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun settingsHideLegacyCredentialsAndLockOnBackground() {
        UiFixture(compose).use { fixture ->
            fixture.unlock()
            compose.onNodeWithContentDescription("账号与设备").performClick()
            compose.onNodeWithTag("security").performScrollToNode(hasText("保险库主密钥"))
            compose.onNodeWithText("保险库主密钥").assertIsDisplayed()
            compose.onNodeWithText("NAS 自动备份").assertExists()
            compose.onNodeWithText("登录密码").assertDoesNotExist()
            compose.onNodeWithText("密码与恢复码").assertDoesNotExist()
            compose.onNodeWithText("Google 快捷登录").assertDoesNotExist()
            fixture.shell("input keyevent 3")
            compose.waitUntil(10000) { !fixture.state().unlocked && fixture.state().recovery.isEmpty() }
        }
    }
}
