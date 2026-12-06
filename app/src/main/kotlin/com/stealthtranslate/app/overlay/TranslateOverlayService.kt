package com.stealthtranslate.app.overlay

import android.app.Service
import com.stealthtranslate.R
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.stealthtranslate.app.appContainer
import com.stealthtranslate.core.model.EngineChoice
import com.stealthtranslate.core.model.Languages
import com.stealthtranslate.core.model.TranslationRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Floating translation window (spec §4): a small overlay usable on top of
 * other apps. Requires SYSTEM_ALERT_WINDOW granted by the user; the window
 * carries no chrome beyond input, result and close — nothing leaves the
 * device unless the user picks a remote engine in the main app.
 */
class TranslateOverlayService : Service() {

    private var window: WindowManager? = null
    private var root: View? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (root != null) {
            bringToFront()
            return START_NOT_STICKY
        }
        showWindow()
        return START_NOT_STICKY
    }

    private fun showWindow() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        window = wm
        val view = LayoutInflater.from(this).inflate(
            R.layout.overlay_translate,
            null,
        )
        root = view

        val input = view.findViewById<EditText>(R.id.overlay_input)
        val output = view.findViewById<TextView>(R.id.overlay_output)
        val button = view.findViewById<Button>(R.id.overlay_translate)
        val close = view.findViewById<TextView>(R.id.overlay_close)
        val busy = view.findViewById<TextView>(R.id.overlay_status)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 24
            y = 160
            title = "StealthTranslate"
        }

        close.setOnClickListener { stopSelf() }

        button.setOnClickListener {
            val text = input.text?.toString().orEmpty()
            if (text.isBlank()) return@setOnClickListener
            busy.text = "Traduciendo…"
            button.isEnabled = false
            scope.launch {
                try {
                    val result = appContainer.service.translate(
                        TranslationRequest(
                            text = text,
                            source = null,
                            target = Languages.find(java.util.Locale.getDefault().language)
                                ?: Languages.ENGLISH,
                            engine = EngineChoice.AUTO,
                        ),
                    )
                    output.text = result.text
                    busy.text = ""
                } catch (e: Exception) {
                    busy.text = "Error: ${e.message}"
                } finally {
                    button.isEnabled = true
                }
            }
        }

        try {
            wm.addView(view, params)
        } catch (e: Exception) {
            busy.text = "Sin permiso de superposición"
        }
    }

    private fun bringToFront() {
        // Window already visible; nothing to do (START_NOT_STICKY dedupe).
    }

    override fun onDestroy() {
        root?.let {
            runCatching { window?.removeView(it) }
        }
        root = null
        scope.cancel()
        super.onDestroy()
    }
}
