package top.xvii.zheguang.encoding

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Parcelable
import androidx.activity.result.contract.ActivityResultContract

/** 保留系统返回的授权标志，以便按每次授权的实际有效期导入。 */
internal data class InputGrant(val uri: Uri, val flags: Int)

/** 以 OpenDocument 多选视频并保留本次 Intent 的读授权标志。 */
internal class PickEncodingVideos(private val multiple: Boolean = true) : ActivityResultContract<Unit, List<InputGrant>>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("video/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)

    override fun parseResult(resultCode: Int, intent: Intent?): List<InputGrant> =
        if (resultCode == android.app.Activity.RESULT_OK && intent != null) {
            val uris = listOfNotNull(intent.data) + clipUris(intent)
            uris.distinct().filter { it.scheme == "content" }.map { InputGrant(it, intent.flags) }
        } else emptyList()
}

private fun clipUris(intent: Intent): List<Uri> = intent.clipData?.let { clip ->
    (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
}.orEmpty()

/** 从视频分享读取单个或多个 content URI，保持原顺序并去除重复项。主线程调用。 */
@Suppress("DEPRECATION")
internal fun sharedVideos(intent: Intent): List<InputGrant> {
    if (intent.type?.startsWith("video/") != true) return emptyList()
    val streams: List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
        )
        Intent.ACTION_SEND_MULTIPLE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else intent.getParcelableArrayListExtra<Parcelable>(Intent.EXTRA_STREAM).orEmpty().filterIsInstance<Uri>()
        else -> return emptyList()
    }
    return (streams + clipUris(intent)).distinct().filter { it.scheme == "content" }.map { InputGrant(it, intent.flags) }
}
