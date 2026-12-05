package top.xvii.zheguang

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 在设备上核对启动器资源接线，并将平台矢量渲染与已确认的 v3 独立 PNG 对照。
 * 不依赖媒体权限、模型或业务数据；渲染结果写入应用 files/icon-render-evidence。
 */
@RunWith(AndroidJUnit4::class)
class LauncherIconInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun applicationAndRoundIconsExposeExpectedLayers() {
        val applicationIcon = context.applicationInfo.loadIcon(context.packageManager)
        assertNotNull(applicationIcon)
        save(render(applicationIcon, 512), "application.png")
        for (id in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            val icon = checkNotNull(ContextCompat.getDrawable(context, id))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                assertTrue("API 26+ 应解析自适应图标", icon is AdaptiveIconDrawable)
                val adaptive = icon as AdaptiveIconDrawable
                assertTrue(adaptive.background is ColorDrawable)
                assertEquals(Color.rgb(229, 243, 186), (adaptive.background as ColorDrawable).color)
                assertNotNull(adaptive.foreground)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    assertNotNull("主题图标必须提供独立透明单色层", adaptive.monochrome)
                }
            }
        }
    }

    @Test
    fun platformRendersApprovedV3ForegroundAndMonochrome() {
        compareApproved(R.drawable.ic_launcher_foreground, "v3_foreground.png", "foreground.png")
        compareApproved(R.drawable.ic_launcher_monochrome, "v3_monochrome.png", "monochrome.png")
    }

    private fun compareApproved(resource: Int, goldenName: String, evidenceName: String) {
        val expected = instrumentation.context.assets.open("launcher/$goldenName").use {
            checkNotNull(BitmapFactory.decodeStream(it))
        }
        val actual = render(checkNotNull(ContextCompat.getDrawable(context, resource)), expected.width)
        save(actual, evidenceName)
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        val width = expected.width
        val height = expected.height
        val reference = IntArray(width * height)
        val rendered = IntArray(width * height)
        expected.getPixels(reference, 0, width, 0, 0, width, height)
        actual.getPixels(rendered, 0, width, 0, 0, width, height)
        var intersection = 0
        var union = 0
        var opaqueInterior = 0
        var mismatchedInterior = 0
        for (y in 0 until height) for (x in 0 until width) {
            val offset = y * width + x
            val a = Color.alpha(reference[offset]) >= 128
            val b = Color.alpha(rendered[offset]) >= 128
            if (a && b) intersection++
            if (a || b) union++
            if (x == 0 || y == 0 || x == width - 1 || y == height - 1 ||
                Color.alpha(reference[offset]) != 255) continue
            // 剔除参考图全部色块边缘，允许平台抗锯齿差异；保留脸、眼睛和色块内部断言。
            val color = reference[offset]
            val interior = (-1..1).all { dy ->
                (-1..1).all { dx -> reference[(y + dy) * width + x + dx] == color }
            }
            if (interior) {
                opaqueInterior++
                if (Color.alpha(rendered[offset]) < 250 ||
                    kotlin.math.abs(Color.red(color) - Color.red(rendered[offset])) > 3 ||
                    kotlin.math.abs(Color.green(color) - Color.green(rendered[offset])) > 3 ||
                    kotlin.math.abs(Color.blue(color) - Color.blue(rendered[offset])) > 3) {
                    mismatchedInterior++
                }
            }
        }
        assertTrue("参考资源必须包含有效轮廓", union > 0 && opaqueInterior > 0)
        val overlap = intersection.toDouble() / union
        val mismatch = mismatchedInterior.toDouble() / opaqueInterior
        assertTrue("$goldenName 轮廓不匹配，IoU=$overlap", overlap >= 0.99)
        assertTrue("$goldenName 内部颜色或透明裁切错误，差异比例=$mismatch", mismatch <= 0.001)
        println("Launcher icon $goldenName: silhouetteIoU=$overlap, interiorMismatch=$mismatch")
        expected.recycle()
        actual.recycle()
    }

    private fun render(drawable: Drawable, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.mutate().apply { setBounds(0, 0, size, size) }.draw(Canvas(bitmap))
        return bitmap
    }

    private fun save(bitmap: Bitmap, name: String) {
        val directory = File(context.filesDir, "icon-render-evidence")
        check(directory.isDirectory || directory.mkdirs())
        File(directory, name).outputStream().use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
        }
    }
}
