package androidx.compose.ui.platform

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import com.rubooks.app.desktop.DesktopContextHolder

val LocalContext = staticCompositionLocalOf<Context> {
    DesktopContextHolder.requireApp()
}
