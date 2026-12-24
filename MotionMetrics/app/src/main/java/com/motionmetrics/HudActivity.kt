package com.motionmetrics

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager

/**
 * The HUD as its own Horizon OS 2D window. The system handles moving and resizing it.
 * It is NOT drawn over immersive VR apps.
 */
class HudActivity : Activity() {
    private lateinit var hud: HudView
    private val update: () -> Unit = { hud.invalidate() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Motion HUD"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hud = HudView(this, Store(this).profile(), false)
        setContentView(hud)
    }

    override fun onStart() {
        super.onStart()
        hud.profile = Store(this).profile()
        Monitor.listeners.add(update)
        hud.invalidate()
    }

    override fun onStop() {
        Monitor.listeners.remove(update)
        super.onStop()
    }
}
