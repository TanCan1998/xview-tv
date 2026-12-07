package io.github.tancan1998.xviewtv

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.tancan1998.xviewtv.core.designsystem.XViewTheme

class MainActivity : ComponentActivity() {
    private var onMenuPress: (() -> Boolean)? = null
    private var menuPressHandled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val registerMenuHandler: ((() -> Boolean)?) -> Unit = { onMenuPress = it }
        setContent { AppLocale { XViewTheme { AppContent(registerMenuHandler) } } }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount == 0) menuPressHandled = onMenuPress?.invoke() == true
                    if (menuPressHandled) return true
                }
                KeyEvent.ACTION_UP -> if (menuPressHandled) {
                    menuPressHandled = false
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
