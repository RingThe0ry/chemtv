package dev.chemtv

import android.service.dreams.DreamService

class ChemDreamService : DreamService() {
    private var controller: ScreensaverController? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true
        val c = ScreensaverController(this)
        controller = c
        setContentView(c.view)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        controller?.start()
    }

    override fun onDreamingStopped() {
        controller?.stop()
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        controller?.destroy()
        controller = null
        super.onDetachedFromWindow()
    }
}
