package cn.linkvault

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CollectionHomeVisualTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun millis(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun seed(scale: Float = 1f, dark: Boolean = false): VaultViewModel {
        val vm = ViewModelProvider(rule.activity)[VaultViewModel::class.java]
        runBlocking {
            val dao = VaultDb.get(rule.activity).bookmarks()
            dao.allIncludingDeleted().forEach { dao.delete(it.id) }
            val samples = listOf(
                Bookmark(url = "https://sspai.com/post/reading-shelf", canonical = "https://sspai.com/post/reading-shelf",
                    title = "少数派：把读过的长文留在自己的书架上", notes = "先看结构，再决定要不要翻译。", tags = "阅读", pinned = true, createdAt = millis(2026, 10, 3)),
                Bookmark(url = "https://www.zhihu.com/question/reading-log", canonical = "https://www.zhihu.com/question/reading-log",
                    title = "如何给十年后的自己留一份还能检索的阅读记录，而不是又一个打不开的收藏夹", tags = "笔记,方法", createdAt = millis(2026, 8, 18)),
                Bookmark(url = "https://36kr.com/p/bookstores", canonical = "https://36kr.com/p/bookstores",
                    title = "城市里还在营业的独立书店，靠什么撑过这一年", read = true, createdAt = millis(2026, 6, 2)),
                Bookmark(url = "https://github.com/http/connection-cost", canonical = "https://github.com/http/connection-cost",
                    title = "一次连接里还剩下什么成本", tags = "网络", createdAt = millis(2025, 12, 11)),
                Bookmark(url = "https://zh.wikipedia.org/wiki/Printing", canonical = "https://zh.wikipedia.org/wiki/Printing",
                    title = "活版印刷的条目比想象中更好读", read = true, createdAt = millis(2025, 4, 9)),
                Bookmark(url = "https://juejin.cn/post/thin-list", canonical = "https://juejin.cn/post/thin-list",
                    title = "把收藏从堆叠收成能扫一眼的列表", tags = "界面", createdAt = millis(2026, 11, 2))
            )
            samples.forEach { dao.insert(it) }
        }
        rule.runOnIdle {
            vm.notes.edit(null); vm.closeDetail(); vm.tab(0); vm.scope(0); vm.filter(""); vm.search(""); vm.setSort(0)
            vm.compactCollection(true); vm.analysis.auto(false); vm.fetchEnabled(false); vm.clearMessage(); vm.dismissClipboard()
            vm.reload()
            rule.activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                    VaultTheme(dark) { VaultScreen(vm) }
                }
            }
        }
        rule.waitUntil(20_000) { rule.runOnIdle { !vm.loading && vm.items.size == 6 } }
        rule.runOnIdle { vm.clearMessage(); vm.dismissClipboard() }
        return vm
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        rule.runOnIdle {
            val root = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            val file = File(System.getProperty("vault.screenshots", "build/home-v2"), "$name.png")
            file.parentFile!!.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    private fun assertHomeChrome(vm: VaultViewModel) {
        listOf("未归档", "未读", "已读", "归档").forEachIndexed { index, label ->
            val scope = rule.onNodeWithTag("collection-scope-$index").fetchSemanticsNode().boundsInRoot
            val text = rule.onNode(hasText(label) and hasAnyAncestor(hasTestTag("collection-scope-$index")), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue("$label 被裁切 text=$text scope=$scope", text.left >= scope.left - 1f && text.right <= scope.right + 1f && text.top >= scope.top - 1f && text.bottom <= scope.bottom + 1f)
        }
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val add = rule.onNodeWithContentDescription("收藏链接").fetchSemanticsNode().boundsInRoot
        val nav = rule.onNodeWithText("收藏").fetchSemanticsNode().boundsInRoot
        assertTrue("收录主按钮应位于屏幕下半部拇指热区 add=$add root=$root", add.top >= root.height * 0.5f && add.left >= root.width * 0.45f)
        assertTrue("收录主按钮不应压住底部导航栏 add=$add nav=$nav", add.bottom <= nav.top + 1f)
        rule.onNodeWithText("书架").assertIsDisplayed()
        rule.onNodeWithTag("collection-result-count").assertIsDisplayed()
        listOf("未归档", "未读", "已读", "归档").forEachIndexed { index, label ->
            rule.onNodeWithTag("collection-scope-$index").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            val again = rule.onNodeWithTag("collection-scope-$index").fetchSemanticsNode().boundsInRoot
            val textAgain = rule.onNode(hasText(label) and hasAnyAncestor(hasTestTag("collection-scope-$index")), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue("$label 点选后被裁切 text=$textAgain scope=$again", textAgain.left >= again.left - 1f && textAgain.right <= again.right + 1f && textAgain.top >= again.top - 1f && textAgain.bottom <= again.bottom + 1f)
        }
    }

    @Test fun regularHome() {
        val vm = seed()
        val firstCard = hasAnyAncestor(hasTestTag("collection-bookmark-${vm.visible().first().id}"))
        val stampBounds = rule.onNode(hasText("10月3日") and firstCard, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val sourceBounds = rule.onNode(hasText("少数派") and firstCard, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val tagBounds = rule.onNode(hasText("阅读") and firstCard, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("时间应在来源标签左侧 stamp=$stampBounds source=$sourceBounds", stampBounds.right <= sourceBounds.left + 1f)
        assertTrue("来源与自定义标签应排在同一行 source=$sourceBounds tag=$tagBounds", kotlin.math.abs(sourceBounds.center.y - tagBounds.center.y) <= 6f && sourceBounds.right <= tagBounds.left + 1f)
        assertTrue("时间与标签应在同一水平基线 stamp=$stampBounds tag=$tagBounds", kotlin.math.abs(stampBounds.center.y - tagBounds.center.y) <= 6f)
        capture("home-v2-regular")
        assertHomeChrome(vm)
        capture("home-v2-scope-archived")
    }

    @Test @Config(qualifiers = "w320dp-h740dp-xxhdpi")
    fun narrowLargeTypeHome() {
        val vm = seed(scale = 2f)
        capture("home-v2-narrow-large")
        val last = rule.runOnIdle { vm.visible().last() }
        rule.onNodeWithTag("collection-list").performScrollToNode(hasTestTag("collection-bookmark-${last.id}"))
        rule.onNodeWithTag("collection-list").performTouchInput { swipeUp() }
        rule.waitForIdle()
        val row = rule.onNodeWithTag("collection-bookmark-${last.id}").fetchSemanticsNode().boundsInRoot
        val nav = rule.onNodeWithText("收藏").fetchSemanticsNode().boundsInRoot
        val gap = with(rule.density) { 24.dp.toPx() }
        assertTrue("最后一条被底栏挡住 row=$row nav=$nav", row.bottom <= nav.top - gap)
        capture("home-v2-narrow-large-end")
        rule.onNodeWithTag("collection-list").performScrollToIndex(0)
        assertHomeChrome(vm)
        capture("home-v2-narrow-large-archived")
    }

    @Test fun darkHome() {
        val vm = seed(dark = true)
        capture("home-v2-dark")
        assertHomeChrome(vm)
    }

}
