package top.xvii.zheguang

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import top.xvii.zheguang.ffmpeg.FFmpegManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import top.xvii.zheguang.encoding.*

@RunWith(AndroidJUnit4::class)
class SoftwareEncodeTest {
    @Test fun cancelWaitsForNativeSessionAndAllowsImmediateRetry() = runBlocking(Dispatchers.IO) {
        val fixture = EncodingDeviceFixture()
        val task = launch {
            fixture.manager.executeArguments(listOf("ffmpeg", "-re", "-f", "lavfi", "-i",
                "testsrc2=s=64x64:r=10", "-f", "null", "-"))
        }
        try {
            withTimeout(30_000) { fixture.manager.commandState.first { it is FFmpegManager.CommandState.Progress } }
        } finally {
            withTimeout(15_000) { task.cancelAndJoin() }
        }
        assertFalse(fixture.manager.isCurrentlyExecuting())
        fixture.run(listOf("ffmpeg", "-version"))
        Unit
    }

    @Test fun packagedEncodersFinishBothPassesAndDecodeWithAudio() = runBlocking(Dispatchers.IO) {
        val fixture = EncodingDeviceFixture()
        fixture.sample()
        val candidates = softwareCapabilities(fixture.manager)
        assertEquals(setOf("libx264", "libx265"), candidates.map { it.name }.toSet())
        for (candidate in candidates) {
            val plan = ResolvedEncoding(candidate.name, candidate.mime, 0, 160, 96, ResolvedColor("yuv420p", 8),
                EncoderRate(bitrate = 200000, twoPass = true), listOf(OutputTrack(1, TrackAction.CopyAudio)),
                PictureOptions(frameRate = "30000/1001"))
            val result = SoftwareEncoder(fixture.manager).encode(BackendRequest(plan, fixture.source,
                File(fixture.directory, "${candidate.name}.mp4"), fixture.directory))
            fixture.verify(result.file, if (candidate.mime == "video/avc") "h264" else "hevc", 2.0, result.encoderName)
        }
    }
}
