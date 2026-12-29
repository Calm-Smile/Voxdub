package com.example

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

// App Check contract keys defined by the Firebase SDK and runtime harness.
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

/**
 * Ensures the default [FirebaseApp] is initialized before any Firebase AI or App Check call.
 * Falls back to building [FirebaseOptions] from generated `google-services.json` string resources
 * if auto-initialization via [com.google.firebase.provider.FirebaseInitProvider] did not run.
 */
fun ensureFirebaseInitialized(context: Context): Boolean {
    val appContext = context.applicationContext ?: context
    return try {
        if (FirebaseApp.getApps(appContext).isNotEmpty()) {
            return true
        }
        if (FirebaseApp.initializeApp(appContext) != null) {
            return true
        }
        val appId = readStringResource(appContext, "google_app_id")
        val apiKey = readStringResource(appContext, "google_api_key")
        val projectId = readStringResource(appContext, "project_id")
        val senderId = readStringResource(appContext, "gcm_defaultSenderId")
        val storageBucket = readStringResource(appContext, "google_storage_bucket")
        if (appId.isBlank() || apiKey.isBlank()) {
            Log.e(
                TAG,
                "Firebase resources missing from APK (google_app_id present=${appId.isNotBlank()}, " +
                    "google_api_key present=${apiKey.isNotBlank()}). Verify app/google-services.json was present at build time."
            )
            return false
        }
        val options = FirebaseOptions.Builder()
            .setApplicationId(appId)
            .setApiKey(apiKey)
            .apply {
                if (projectId.isNotBlank()) setProjectId(projectId)
                if (senderId.isNotBlank()) setGcmSenderId(senderId)
                if (storageBucket.isNotBlank()) setStorageBucket(storageBucket)
            }
            .build()
        FirebaseApp.initializeApp(appContext, options)
        FirebaseApp.getApps(appContext).isNotEmpty()
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize FirebaseApp", e)
        false
    }
}

private fun readStringResource(context: Context, name: String): String {
    val resId = context.resources.getIdentifier(name, "string", context.packageName)
    return if (resId != 0) runCatching { context.getString(resId) }.getOrDefault("") else ""
}

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (!ensureFirebaseInitialized(context)) {
            Log.e(TAG, "Skipping App Check setup because FirebaseApp could not be initialized.")
            return
        }

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val prefs = context.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // Synchronous commit() ensures the secret is written before DebugAppCheckProviderFactory reads it.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                Log.d(TAG, "App Check debug secret configured successfully.")
            } else {
                Log.w(TAG, "No debug token found in Intent extra.")
            }

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            Log.d(TAG, "DebugAppCheckProviderFactory installed.")
        } else {
            val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
            if (resId != 0) {
                val siteKey = context.getString(resId)
                if (siteKey.isNotBlank()) {
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
                } else {
                    Log.e(TAG, "recaptcha_site_key resource string is blank.")
                }
            } else {
                Log.e(TAG, "recaptcha_site_key string resource not found in package.")
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}
