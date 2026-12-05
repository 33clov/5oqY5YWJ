package top.xvii.zheguang

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.*
import top.xvii.zheguang.ffmpeg.FFmpegManager

internal class EncodingDeviceFixture {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val manager = FFmpegManager(context)
    val directory = File(context.cacheDir, "encoding-tests/" + UUID.randomUUID()).also { check(it.mkdirs()) }
    val source = File(directory, "fractional audio source.mp4")

    suspend fun run(args: List<String>): String {
        val session = manager.executeArguments(args)
        assertTrue(session.output.orEmpty(), ReturnCode.isSuccess(session.returnCode))
        return session.output.orEmpty()
    }

    suspend fun sample() {
        run(listOf("ffmpeg", "-f", "lavfi", "-i", "testsrc2=s=320x192:r=30000/1001:d=2",
            "-f", "lavfi", "-i", "sine=duration=2", "-c:v", "libx264", "-preset", "ultrafast",
            "-c:a", "aac", "-n", source.absolutePath))
    }

    suspend fun inspect(file: File): JSONObject = JSONObject(run(listOf("ffprobe", "-v", "error",
        "-show_streams", "-show_format", "-of", "json", file.absolutePath)))

    suspend fun verify(file: File, codec: String, duration: Double, encoder: String) {
        val metadata = inspect(file)
        val streams = metadata.getJSONArray("streams")
        val video = streams.getJSONObject(0)
        val audio = streams.getJSONObject(1)
        assertEquals(codec, video.getString("codec_name"))
        assertEquals(160, video.getInt("width"))
        assertEquals(96, video.getInt("height"))
        assertEquals("aac", audio.getString("codec_name"))
        assertEquals(duration, video.getDouble("duration"), 0.1)
        assertEquals(video.getDouble("duration"), audio.getDouble("duration"), 0.1)
        assertEquals(video.getDouble("start_time"), audio.getDouble("start_time"), 0.08)
        run(listOf("ffmpeg", "-v", "error", "-xerror", "-i", file.absolutePath, "-map", "0:v:0",
            "-map", "0:a:0", "-f", "null", "-"))
        android.util.Log.i("EncodingFixture", "${Build.MODEL} API ${Build.VERSION.SDK_INT} source=${source.name} " +
            "encoder=$encoder output=${file.name} probe=$metadata")
    }
}
