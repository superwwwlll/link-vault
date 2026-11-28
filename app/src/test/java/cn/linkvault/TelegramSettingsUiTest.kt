package cn.linkvault

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TelegramSettingsUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun homeShowsCurrentValuesAndAppearanceChangesCollectionDensity() {
        val vm = ViewModelProvider(rule.activity)[VaultViewModel::class.java]
        rule.runOnIdle {
            vm.theme("dark")
            vm.fetchEnabled(false)
            vm.analysis.auto(false)
            vm.aiEnabled(false)
            vm.compactCollection(false)
            vm.tab(3)
        }
        rule.onNodeWithText("LINK VAULT").assertDoesNotExist()
        rule.onAllNodesWithText("深色").onFirst().assertIsDisplayed()
        rule.onNodeWithText("紧凑").performScrollTo().performClick()
        rule.runOnIdle { assertTrue(vm.compactCollection) }
        rule.onNodeWithText("舒适").performScrollTo().performClick()
        rule.runOnIdle { assertFalse(vm.compactCollection) }
        rule.onNodeWithText("自动分析未开启").performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("当前 ${vm.installedVersionName}", substring = true).onFirst().assertIsDisplayed()
        rule.onNodeWithText("AI 接口").performScrollTo().performClick()
        rule.onNodeWithText("可能计费", substring = true).performScrollTo().assertIsDisplayed()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("备份与更新").performScrollTo().assertIsDisplayed()
    }
}
