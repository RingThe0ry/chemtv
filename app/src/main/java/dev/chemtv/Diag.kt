package dev.chemtv

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Tiny file log in the app's external files dir so `adb pull` can read it (TV ROMs often hide logcat). */
object Diag {
    private var file: File? = null
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    fun init(ctx: Context) {
        if (file != null) return
        file = ctx.getExternalFilesDir(null)?.let { File(it, "chemtv.log") }
    }

    @Synchronized
    fun log(msg: String) {
        Log.i(FeedRepository.TAG, msg)
        val f = file ?: return
        try {
            if (f.exists() && f.length() > 256 * 1024) f.writeText("")
            f.appendText("${fmt.format(Date())}  $msg\n")
        } catch (_: Exception) { }
    }
}
