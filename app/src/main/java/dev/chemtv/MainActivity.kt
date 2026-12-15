package dev.chemtv

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast

/** Opens the screensaver full screen. OK = refresh the feed now, Right = next paper. */
class MainActivity : Activity() {
    private lateinit var controller: ScreensaverController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        controller = ScreensaverController(this)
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

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                Toast.makeText(this, "Refreshing paper feed…", Toast.LENGTH_SHORT).show()
                controller.refreshAsync()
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
