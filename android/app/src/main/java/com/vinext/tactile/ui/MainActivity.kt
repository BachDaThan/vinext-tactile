package com.vinext.tactile.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.vinext.tactile.R
import com.vinext.tactile.ViNextTactileApp
import com.vinext.tactile.service.TactileOverlayService

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        (application as ViNextTactileApp).initializeTactile()
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.tactile_root).fitSystemBars()

        val bottomNav = findViewById<BottomNavigationView>(R.id.bottom_nav)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, DashboardFragment())
                .commit()
        }

        bottomNav.setOnItemSelectedListener { item ->
            if (item.itemId == R.id.nav_vpn_gate) {
                startActivity(Intent(this, VpnLauncherActivity::class.java))
                return@setOnItemSelectedListener false // Return keeps the original Tactile tab.
            }
            val fragment = when (item.itemId) {
                R.id.nav_tuning -> TuningFragment()
                else -> DashboardFragment()
            }
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, fragment)
                .commit()
            true
        }

    }

    override fun onResume() {
        super.onResume()
        // Return from permission settings also reconciles existing overlay/sensor state.
        if ((application as ViNextTactileApp).config.masterEnabled) {
            TactileOverlayService.start(this, TactileOverlayService.ACTION_SYNC)
        }
    }

}
