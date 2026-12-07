package dev.fotogramia.engine.playback

import android.app.Activity
import android.os.Bundle
import android.view.SurfaceView
import android.widget.FrameLayout

/** Actividad mínima que muestra un SurfaceView para el preview en las pruebas instrumentadas. */
class PreviewHostActivity : Activity() {
    lateinit var surfaceView: SurfaceView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        surfaceView = SurfaceView(this)
        setContentView(FrameLayout(this).apply { addView(surfaceView, FrameLayout.LayoutParams(360, 640)) })
    }
}
