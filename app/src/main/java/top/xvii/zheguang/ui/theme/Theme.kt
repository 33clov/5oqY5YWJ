package top.xvii.zheguang.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFD7D8DA), onPrimary = Color(0xFF222327),
    secondary = Color(0xFFF28A67), background = Color(0xFF212226),
    surface = Color(0xFF28292E), surfaceVariant = Color(0xFF303136),
    onSurface = Color(0xFFEFF0F1), onBackground = Color(0xFFEFF0F1),
    onSurfaceVariant = Color(0xFFBBC0C5), outlineVariant = Color(0xFF48494E),
    errorContainer = Color(0xFF42352B), onErrorContainer = Color(0xFFFFCF91)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF202020),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEAE8E3),
    onPrimaryContainer = Color(0xFF242424),
    secondary = Color(0xFFA33120),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF8E8E3),
    onSecondaryContainer = Color(0xFF612519),
    background = Color(0xFFFCFBF8),
    onBackground = Color(0xFF202020),
    surface = Color.White,
    onSurface = Color(0xFF202020),
    surfaceVariant = Color(0xFFF1F0EC),
    onSurfaceVariant = Color(0xFF605E59),
    outline = Color(0xFF797670),
    outlineVariant = Color(0xFFDEDCD6),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFFCE4E1),
    onErrorContainer = Color(0xFF6B1510)
)

/**
 * 应用主题：默认使用统一浅/深配色，主线程组合并同步系统栏。
 * @param darkTheme 是否使用深色主题，默认跟随系统。
 * @param dynamicColor 是否显式使用 Android 12+ 壁纸配色，默认关闭。
 * @param content 需要主题的组合内容，无返回值。
 */
@Composable
fun ZheguangTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            (view.context as? Activity)?.window?.let { window ->
                window.statusBarColor = colorScheme.background.toArgb()
                window.navigationBarColor = colorScheme.background.toArgb()
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = Shapes(
            small = RoundedCornerShape(4.dp),
            medium = RoundedCornerShape(6.dp),
            large = RoundedCornerShape(8.dp)
        ),
        content = content
    )
}
