package top.xvii.zheguang

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ContentResolver
import android.content.ContentUris
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import top.xvii.zheguang.ui.MainActivity

/** 在保留旧版原片的升级测试设备上，从系统文件选择器重新打开原片并读取字节。 */
@RunWith(AndroidJUnit4::class)
class EncodingUpgradePickerTest {

    @Test fun openExistingMovieThroughSystemPickerAfterUpgrade() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("encodingUpgradeFixture") == "true")
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val fileName = "video_20261016_233803.mp4"
        val expectedHash = "d45c8964cd156c9e710603155eebb5f53dcfecaf840a79b4036031c98158cadf"
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        val resolver = instrumentation.targetContext.contentResolver
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            val appPackage = instrumentation.targetContext.packageName
            click(awaitNode { it.packageName == appPackage && it.text?.toString() == "选择视频" })
            // 最近使用列表可能已有多份同名前缀的成片，按系统文件行的完整标题选择原件。
            click(awaitNode(scroll = true) {
                it.text?.toString() == fileName && it.viewIdResourceName?.endsWith("/title") == true && it.isVisibleToUser
            })
            // 支持多选的系统文件管理器可能在单选后显示明确的“打开”操作。
            val opened = awaitNode {
                it.packageName == instrumentation.targetContext.packageName ||
                    it.viewIdResourceName?.endsWith(":id/button_open") == true
            }
            if (opened.packageName != instrumentation.targetContext.packageName) click(opened)
            val timeout = SystemClock.uptimeMillis() + 45_000
            var selectedUri: android.net.Uri? = null
            while (selectedUri == null && SystemClock.uptimeMillis() < timeout) {
                activity.onActivity { screen ->
                    val source = screen.encodingModel.state.value.source
                    if (source?.name == fileName && source.info != null) selectedUri = source.original
                }
                if (selectedUri == null) SystemClock.sleep(200)
            }
            val uri = requireNotNull(selectedUri) { "工作室没有导入选择器返回的原片" }
            val digest = runBlocking(Dispatchers.IO) {
                assertTrue("原片 URI 须有持久读取授权", resolver.persistedUriPermissions.any {
                    it.isReadPermission && it.uri == uri
                })
                val sha = MessageDigest.getInstance("SHA-256")
                requireNotNull(resolver.openInputStream(uri)).use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var size = input.read(buffer)
                    while (size != -1) {
                        sha.update(buffer, 0, size)
                        size = input.read(buffer)
                    }
                }
                sha.digest().joinToString("") { "%02x".format(it) }
            }
            assertEquals(expectedHash, digest)

            val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val oldIds = movieIds(resolver, collection, fileName)
            val export = awaitNode(scroll = true) { it.text?.toString() == "导出整片" && it.isVisibleToUser }
            click(export)
            val deadline = SystemClock.uptimeMillis() + 300_000
            var newIds = emptySet<Long>()
            while (newIds.isEmpty() && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(500)
                newIds = movieIds(resolver, collection, fileName) - oldIds
            }
            assertEquals("导出应新增一条已发布媒体记录", 1, newIds.size)
            val exported = ContentUris.withAppendedId(collection, newIds.single())
            instrumentation.sendStatus(0, Bundle().apply { putString("encodingExportUri", exported.toString()) })
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun movieIds(resolver: ContentResolver, collection: android.net.Uri, sourceName: String): Set<Long> {
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        val prefix = sourceName.substringBeforeLast('.') + "-"
        return requireNotNull(resolver.query(collection, columns, selection, arrayOf("Movies/折光/"), null)).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) {
                    if (cursor.getString(1).startsWith(prefix)) add(cursor.getLong(0))
                }
            }
        }
    }

    private fun click(node: AccessibilityNodeInfo) {
        val target = generateSequence(node) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
        assertTrue("系统文件选择器的目标不可点击", target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
    }

    private fun awaitNode(scroll: Boolean = false, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 45_000
        while (SystemClock.uptimeMillis() < deadline) {
            val pending = ArrayDeque<AccessibilityNodeInfo>()
            automation.rootInActiveWindow?.let(pending::addLast)
            var scroller: AccessibilityNodeInfo? = null
            while (pending.isNotEmpty()) {
                val node = pending.removeFirst()
                if (matches(node)) return node
                if (node.isScrollable && (scroller == null || node.viewIdResourceName?.endsWith(":id/dir_list") == true)) {
                    scroller = node
                }
                for (index in 0 until node.childCount) node.getChild(index)?.let(pending::addLast)
            }
            if (scroll) scroller?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            SystemClock.sleep(200)
        }
        throw AssertionError("未找到系统选片器中的目标控件")
    }
}
