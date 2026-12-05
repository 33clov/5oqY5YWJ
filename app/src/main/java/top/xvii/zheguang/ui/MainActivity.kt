package top.xvii.zheguang.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import top.xvii.zheguang.FFmpegLogger
import top.xvii.zheguang.encoding.sharedVideos
import top.xvii.zheguang.ui.encoding.EncodingRuntime
import top.xvii.zheguang.ui.encoding.EncodingStudio
import top.xvii.zheguang.ui.encoding.EncodingViewModel
import top.xvii.zheguang.ui.theme.ZheguangTheme

/** 承载折光，在主线程接收初次和后续的视频分享。 */
class MainActivity : ComponentActivity() {
    internal val encodingModel by viewModels<EncodingViewModel> {
        viewModelFactory {
            initializer { EncodingViewModel(EncodingRuntime(applicationContext)) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FFmpegLogger.initialize(applicationContext)
        encodingModel.initialize()
        if (savedInstanceState == null || !encodingModel.receivedShare) receiveVideo(intent)
        setContent {
            ZheguangTheme(darkTheme = true) { EncodingStudio(encodingModel) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveVideo(intent)
    }

    private fun receiveVideo(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val grants = sharedVideos(intent)
            if (grants.isEmpty()) encodingModel.notify("分享中没有可读取的视频，请重新选片")
            else encodingModel.importVideos(grants, fromShare = true)
        }
    }
}
