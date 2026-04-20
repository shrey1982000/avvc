package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.app.Application
import android.util.Log

class MyApplication : Application() {

    companion object {
        init {
            try {
                System.loadLibrary("c++_shared")
                Log.d("APP", "✓ c++_shared loaded")
            } catch (e: UnsatisfiedLinkError) {
                Log.w("APP", "c++_shared not needed: ${e.message}")
            }

            try {
                System.loadLibrary("mediasoupclient")
                Log.d("APP", "✓ mediasoupclient loaded")
            } catch (e: UnsatisfiedLinkError) {
                Log.e("APP", "FAILED to load mediasoupclient: ${e.message}")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        // ── Initialise TokenManager ────────────────────────────────────────
        TokenManager.init(this)

        // Store your service-account credentials once.
        // These are used every time the token expires to re-login automatically.
        //
        // ⚠ For production: move these to BuildConfig fields injected via
        //   gradle.properties / CI secrets so they are never in source control.
        TokenManager.setCredentials(
            tenantId = "Aavrti-jbkgz",          // your tenantId
            email    = "mayank@aavrti.com",       // your email
            password = "mk1212"       // ← replace or inject via BuildConfig
        )

        Log.d("APP", "MyApplication started — TokenManager ready")
    }
}
