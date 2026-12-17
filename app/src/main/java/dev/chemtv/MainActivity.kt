package dev.chemtv

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast

/**
 * Opens ChemTV full screen (also reached from Settings > Screensaver > ChemTV).
 * OK or Menu = settings panel (theme, seconds per paper, refresh), Right = next paper, Back = exit.
 */
class MainActivity : Activity() {
    private lateinit var controller: ScreensaverController
    private lateinit var panel: SettingsPanel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        controller = ScreensaverController(this)
        panel = SettingsPanel(this, controller.settings,
            onChange = { controller.applySettings() },
            onRefresh = {
                Toast.makeText(this, "Refreshing paper feed…", Toast.LENGTH_SHORT).show()
                controller.refreshAsync()
            })
        controller.view.stage.addView(panel, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(controller.view)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
    }

    override fun onStart() {
        super.onStart()
        controller.start()
    }

    override fun onStop() {
        controller.stop()
        super.onStop()
    }

    override fun onDestroy() {
        controller.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (panel.isOpen) panel.close() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (panel.isOpen) {
            if (keyCode == KeyEvent.KEYCODE_MENU) { panel.close(); return true }
            return super.onKeyDown(keyCode, event)
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU -> {
                panel.open()
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                controller.advance()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}
