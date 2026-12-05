package top.xvii.zheguang

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import top.xvii.zheguang.encoding.*
import top.xvii.zheguang.ui.MainActivity
import top.xvii.zheguang.ui.encoding.*
import java.io.File

@RunWith(AndroidJUnit4::class)
class EncodingWorkflowTest {
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun shareEditRotatePreviewPublishAndDecodeBatch() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val fixture = makeWorkflowFixture(context)
        val destination = ExportDestination(context)
        val first = destination.publish(fixture, null, "workflow-test-a", PublicationGuard())
        val second = destination.publish(fixture, null, "workflow-test-b", PublicationGuard())
        val created = mutableSetOf(first, second)
        val prefs = context.getSharedPreferences("encoding-studio", 0)
        val priorMode = prefs.getBoolean("professional", false)
        prefs.edit().putBoolean("professional", false).commit()
        val intent = share(first)
        try {
            ActivityScenario.launch<MainActivity>(intent).use { activity ->
                await(activity) { it.ready && it.resolved != null }
                click("输出规格")
                choose("编码方式", "软件")
                click("应用")
                await(activity) { it.settings.backend is BackendPreference.Software }
                click("恒定画质  ›")
                click("目标大小")
                setDraftText("0.5")
                activity.recreate()
                until(5000, "恢复目标大小草稿") { nodes().any { it.isEditable && it.text.toString().contains("0.5") } }
                click("应用", scroll = false)
                await(activity) { it.settings.goal == EncodingGoal.TargetSize(500_000) }
                click("专业控制")
                click("轨道与封装")
                val track = sourceAudioLabels(snapshot(activity).source?.info).first()
                choose(track, "直接复制")
                await(activity) { it.settings.audioOverrides[0] == AudioRule.Copy }
                click("视频")
                choose("音频", "不保留")
                await(activity) { it.settings.audio == AudioRule.Remove }
                until(5_000, "逐轨覆盖提示") { findVisible("1 条音轨单独设置") != null }
                choose("音频", "逐条设置音轨")
                click("视频")
                choose("音频", "所有音轨改用统一设置")
                await(activity) { it.settings.audioOverrides.isEmpty() && it.settings.audio == AudioRule.Remove }
                choose("音频", "直接复制")
                await(activity) { it.settings.audio == AudioRule.Copy }
                click("画面与帧结构")
                edit("关键帧间隔（GOP，帧）", "48")
                await(activity) { it.settings.advanced.gop == 48 }
                click("简化控制")
                click("输出规格")
                choose("分辨率", "160 × 90")
                click("应用")
                await(activity) { it.resolved?.width == 160 }
                activity.recreate()
                val restored = snapshot(activity)
                assertEquals(first, restored.sources.single().original)
                assertEquals(EncodingGoal.TargetSize(500_000), restored.settings.goal)
                assertEquals(48, restored.settings.advanced.gop)

                click("预览效果")
                click("生成预览", scroll = false)
                val preview = finished(activity, 1).single()
                click("导出全片")
                activity.recreate()
                assertTrue(snapshot(activity).history.any { it.id == preview.id })
                val full = finished(activity, 2).first { it.range == null }
                assertEquals(preview.plan, full.plan)
                assertEquals(48, full.settings.advanced.gop)
                assertEquals(preview.plan?.rate?.bitrate, full.plan?.rate?.bitrate)
                android.util.Log.i("EncodingWorkflowTest", "预览和整片 ${full.plan?.encoderName}，" +
                    "目标视频码率 ${full.plan?.rate?.bitrate} bit/s，GOP ${full.settings.advanced.gop}")
                val fullUri = Uri.parse(requireNotNull(full.uri))
                created.add(fullUri)
                val publishedBytes = context.contentResolver.openFileDescriptor(fullUri, "r")?.use { it.statSize }
                assertTrue((publishedBytes ?: 0L) > 0L)
                assertEquals(publishedBytes, full.outputBytes)
                verifyPlayable(fullUri, 4000)
                verifyPlayable(Uri.parse(requireNotNull(preview.uri)), 3000)

                click("专业控制")
                click("导出完成 ›")
                click("播放成片")
                awaitPlayback()
                click("切换到源片", scroll = false)
                awaitPlayback()
                click("关闭", scroll = false)
                click("关闭", scroll = false)

                activity.onActivity { it.startActivity(share(second).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
                await(activity) { it.sources.size == 2 && it.imports == 0 }
                click("导出全部 2 个视频")
                val batch = finished(activity, 4).filter { it.id !in listOf(full.id, preview.id) }
                assertEquals(setOf(first, second), batch.map { it.input.original }.toSet())
                batch.forEach { result ->
                    val uri = Uri.parse(requireNotNull(result.uri))
                    assertTrue(created.add(uri))
                    verifyPlayable(uri, 4000)
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use { fresh ->
                await(fresh) { it.ready }
                assertTrue(snapshot(fresh).professional)
            }
        } finally {
            prefs.edit().putBoolean("professional", priorMode).commit()
            created.forEach { context.contentResolver.delete(it, null, null) }
            fixture.delete()
        }
    }

    @Test fun choosePublishedVideoInSystemPicker() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val fixture = makeWorkflowFixture(context)
        val uri = ExportDestination(context).publish(fixture, null, "workflow-picker", PublicationGuard())
        val replacement = ExportDestination(context).publish(fixture, null, "workflow-replacement", PublicationGuard())
        try {
            val displayName = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null, null, null)?.use { cursor -> check(cursor.moveToFirst()); cursor.getString(0) }
            val name = requireNotNull(displayName)
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                click("选择视频")
                selectDocument(name)
                await(activity) { it.source?.info != null }
                val chosen = requireNotNull(snapshot(activity).source)
                assertEquals(name, chosen.name)
                assertEquals(320, chosen.info?.displayWidth)
                assertEquals(180, chosen.info?.displayHeight)
                click("选片")
                click("替换当前源片")
                val replacementName = context.contentResolver.query(replacement, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                    null, null, null)?.use { cursor -> check(cursor.moveToFirst()); cursor.getString(0) }
                selectDocument(requireNotNull(replacementName))
                await(activity) { it.sources.singleOrNull()?.name == replacementName && it.resolved != null }
                click("选片")
                click("添加源片")
                selectDocument(name)
                await(activity) { it.sources.size == 2 && it.source?.name == name }
                if (context.contentResolver.persistedUriPermissions.any { it.uri == chosen.original && it.isReadPermission }) {
                    context.contentResolver.releasePersistableUriPermission(chosen.original, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        } finally {
            context.contentResolver.delete(uri, null, null)
            context.contentResolver.delete(replacement, null, null)
            fixture.delete()
        }
    }

    private fun selectDocument(name: String) {
        until(30_000, name) {
            // DocumentsUI 的缩略图有独立预览按钮；标题所在的文件行负责返回 URI。
            val title = nodes().firstOrNull { it.text?.toString() == name } ?: return@until false
            generateSequence(title) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
                ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
    }

    @Test fun cancelUponNativeProgressStopsBatchWithoutPublishing() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val fixture = makeWorkflowFixture(context)
        val sourceUri = ExportDestination(context).publish(fixture, null, "workflow-cancel-test", PublicationGuard())
        val runtime = EncodingRuntime(context)
        val produced = mutableSetOf<Uri>()
        try {
            runBlocking(Dispatchers.IO) {
                val input = runtime.read(InputGrant(sourceUri, Intent.FLAG_GRANT_READ_URI_PERMISSION))
                requireNotNull(input.info) { input.error.orEmpty() }
                val coordinator = runtime.coordinator(runtime.capabilities(), null)
                val settings = EncodingSettings(backend = BackendPreference.Software(),
                    size = PictureSize.Fixed(640, 360), advanced = AdvancedSettings(preset = "veryslow"))
                val final = java.util.concurrent.ConcurrentHashMap<String, ExportPhase>()
                val active = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
                coordinator.run(listOf(input, input), settings, null) { record ->
                    final[record.id] = record.phase
                    record.uri?.let { produced.add(Uri.parse(it)) }
                    if (record.encodedMs != null) {
                        active.add(record.id)
                        coordinator.cancel()
                        coordinator.cancel()
                    }
                }
                assertEquals(1, active.size)
                assertEquals(listOf(ExportPhase.CANCELLED, ExportPhase.CANCELLED), final.values.toList())
                assertTrue(produced.isEmpty())
            }
        } finally {
            produced.forEach { context.contentResolver.delete(it, null, null) }
            runtime.close()
            context.contentResolver.delete(sourceUri, null, null)
            fixture.delete()
        }
    }

    private fun share(uri: Uri) = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_SEND)
        .setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun nodes(): List<AccessibilityNodeInfo> {
        val root = automation.rootInActiveWindow ?: return emptyList()
        fun visit(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> =
            listOf(node) + (0 until node.childCount).mapNotNull(node::getChild).flatMap(::visit)
        return visit(root)
    }

    private fun findVisible(label: String): AccessibilityNodeInfo? = nodes().firstOrNull { node ->
        node.isVisibleToUser && node.text?.toString()?.lineSequence()?.any { it == label } == true
    }

    private fun click(text: String, scroll: Boolean = true) {
        var nextScroll = 0L
        var direction = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        // 先从顶部向下查找；菜单和对话框只在各自窗口内查找。
        if (scroll && findVisible(text) == null) {
            for (page in 0 until 12) {
                val list = nodes().firstOrNull { it.isScrollable }
                if (list?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) != true) break
                SystemClock.sleep(80)
            }
        }
        until(30_000, text) {
            val found = findVisible(text)
            if (found != null) {
                val button = generateSequence(found) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
                if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return@until true
            }
            if (scroll && SystemClock.elapsedRealtime() > nextScroll) {
                val list = nodes().firstOrNull { it.isScrollable }
                if (list != null && !list.performAction(direction)) direction =
                    if (direction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                nextScroll = SystemClock.elapsedRealtime() + 350
            }
            false
        }
        SystemClock.sleep(180)
    }

    private fun choose(field: String, option: String) {
        click(field)
        click(option, scroll = false)
    }

    private fun edit(label: String, value: String) {
        click(label)
        setDraftText(value)
        click("应用", scroll = false)
    }

    private fun setDraftText(value: String) {
        until(5000, "填写参数") {
            nodes().firstOrNull { it.isEditable }?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }) == true
        }
    }

    private fun awaitPlayback() {
        until(30_000, "可播放") { nodes().any { it.extras.getCharSequence("androidx.view.accessibility.AccessibilityNodeInfoCompat.STATE_DESCRIPTION_KEY") == "可播放" ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && it.stateDescription == "可播放") } }
    }

    private fun until(timeout: Long, label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) {
                "等待 $label 超时；当前界面 ${nodes().mapNotNull { it.text?.toString() }.take(60)}"
            }
            SystemClock.sleep(100)
        }
    }

    private fun snapshot(activity: ActivityScenario<MainActivity>): StudioState {
        lateinit var state: StudioState
        activity.onActivity { state = it.encodingModel.state.value }
        return state
    }

    private fun await(activity: ActivityScenario<MainActivity>, condition: (StudioState) -> Boolean) {
        until(120_000, "任务状态") {
            val state = snapshot(activity)
            check(state.proposedIssue == null) { "意外的配置冲突：${state.proposedIssue}" }
            condition(state)
        }
    }

    private fun finished(activity: ActivityScenario<MainActivity>, count: Int): List<StudioExport> {
        await(activity) { it.history.size >= count && !it.busy }
        val records = snapshot(activity).history
        records.forEach { assertEquals("${it.message}\n${it.details}", ExportPhase.DONE, it.phase) }
        return records
    }

    private fun verifyPlayable(uri: Uri, durationMs: Long) = runBlocking(Dispatchers.IO) {
        val staged = File.createTempFile("workflow-verify-", ".mp4", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                staged.outputStream().use { requireNotNull(input).copyTo(it) }
            }
            val checked = FFprobeKit.executeWithArguments(arrayOf("-v", "error", "-show_streams", "-show_format", "-of", "json", staged.path))
            assertTrue(checked.output, ReturnCode.isSuccess(checked.returnCode))
            val json = JSONObject(checked.output.orEmpty())
            val streams = json.getJSONArray("streams")
            val tracks = (0 until streams.length()).map(streams::getJSONObject)
            val video = tracks.single { it.optString("codec_type") == "video" }
            val audio = tracks.single { it.optString("codec_type") == "audio" }
            assertEquals("h264", video.getString("codec_name"))
            assertEquals("aac", audio.getString("codec_name"))
            assertEquals(160, video.getInt("width"))
            assertEquals(90, video.getInt("height"))
            assertEquals(durationMs / 1000.0, video.getDouble("duration"), 0.15)
            val frameTolerance = 1.0 / 24 + 1024.0 / 48000
            assertEquals(video.getDouble("start_time"), audio.getDouble("start_time"), frameTolerance)
            assertEquals(video.getDouble("duration"), audio.getDouble("duration"), frameTolerance)
            val decoded = FFmpegKit.executeWithArguments(arrayOf("-v", "error", "-xerror", "-i", staged.path,
                "-map", "0:v:0", "-map", "0:a:0", "-f", "null", "-"))
            assertTrue(decoded.output, ReturnCode.isSuccess(decoded.returnCode))
            android.util.Log.i("EncodingWorkflowTest", "${video.getString("codec_name")} 160x90 video=${video.optString("duration")} audio=${audio.optString("duration")} bytes=${staged.length()}")
        } finally { staged.delete() }
        Unit
    }
}
