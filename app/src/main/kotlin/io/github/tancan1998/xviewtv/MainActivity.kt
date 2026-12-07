package io.github.tancan1998.xviewtv

import android.os.Bundle
import android.view.KeyEvent
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.tancan1998.xviewtv.core.designsystem.XViewTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val menuCallback = MenuWindowCallback(window.callback)
        window.callback = menuCallback
        val registerMenuHandler: ((() -> Boolean)?) -> Unit = { menuCallback.onMenuPress = it }
        setContent { AppLocale { XViewTheme { AppContent(registerMenuHandler) } } }
    }
}

private class MenuWindowCallback(private val delegate: Window.Callback) : Window.Callback by delegate {
    var onMenuPress: (() -> Boolean)? = null
    private var menuPressHandled = false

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
        return delegate.dispatchKeyEvent(event)
    }
}
