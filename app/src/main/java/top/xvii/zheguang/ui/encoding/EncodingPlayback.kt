package top.xvii.zheguang.ui.encoding

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/** 使用同一播放器切换片源，将样片时间映射回原片时间轴；退出弹窗时释放解码器。 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
@Composable
internal fun EncodingPlayback(
    result: Uri,
    original: Uri?,
    startMs: Long,
    durationMs: Long?,
    dismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var source by rememberSaveable(result.toString()) { mutableStateOf(false) }
    var offset by rememberSaveable(result.toString()) { mutableLongStateOf(0L) }
    var playerStatus by remember(result) { mutableStateOf("正在加载视频") }
    var failure by remember(result) { mutableStateOf<String?>(null) }
    val player = remember(result) { ExoPlayer.Builder(context.applicationContext).build() }

    fun load(sourceSelected: Boolean, relative: Long, play: Boolean) {
        val clip = sourceSelected && original != null
        val item = if (clip) {
            val range = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs)
            if (durationMs != null) range.setEndPositionMs(startMs + durationMs)
            MediaItem.Builder().setUri(original).setClippingConfiguration(range.build()).build()
        } else MediaItem.fromUri(result)
        failure = null
        playerStatus = "正在加载视频"
        player.setMediaItem(item, relative.coerceAtLeast(0))
        player.prepare()
        player.playWhenReady = play
    }

    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                playerStatus = when (playbackState) {
                    Player.STATE_READY -> "可播放"
                    Player.STATE_ENDED -> "播放结束"
                    else -> "正在加载视频"
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                playerStatus = "播放失败"
                android.util.Log.w("EncodingPlayback", "播放器读取失败", error)
                failure = "无法播放视频，请关闭播放器后重新打开。"
            }
        }
        player.addListener(listener)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                offset = player.currentPosition
                player.pause()
            }
        }
        lifecycle.addObserver(observer)
        load(source, offset, false)
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    Dialog(onDismissRequest = dismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (source) "源片" else "编码结果", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { stateDescription = playerStatus })
                AndroidView(
                    factory = { PlayerView(it).apply { this.player = player } },
                    modifier = Modifier.fillMaxWidth().weight(1f)
                )
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (original != null) {
                    OutlinedButton(onClick = {
                        offset = player.currentPosition
                        source = !source
                        load(source, offset, player.playWhenReady)
                    }) { Text(if (source) "切换到编码结果" else "切换到源片") }
                }
                TextButton(onClick = dismiss) { Text("关闭") }
                }
            }
        }
    }
}
