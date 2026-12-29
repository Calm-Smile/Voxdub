package com.example

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import java.util.UUID

private const val TAG = "AppCheckInit"

// App Check contract keys defined by the Firebase SDK and runtime harness.
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
private const val PENDING_RECAPTCHA_PLACEHOLDER = "recaptcha-site-key-pending-publish"

object AppCheckDiagnostics {
    @Volatile
    var activeMode: String = "uninitialized"
        internal set

    @Volatile
    var activeDebugToken: String? = null
        internal set
}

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

        val siteKey = readStringResource(context, RECAPTCHA_SITE_KEY_RES)
        val hasRealRecaptchaKey = siteKey.isNotBlank() && siteKey != PENDING_RECAPTCHA_PLACEHOLDER

        if (BuildConfig.DEBUG) {
            val persistenceKey = FirebaseApp.getInstance().persistenceKey
            val prefs = context.getSharedPreferences(
                "$DEBUG_STORE_PREFIX$persistenceKey",
                Context.MODE_PRIVATE
            )
            val intentDebugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.takeIf { it.isNotBlank() }
            val savedDebugToken = prefs.getString(DEBUG_SECRET_KEY, null)?.takeIf { it.isNotBlank() }

            when {
                intentDebugToken != null -> {
                    // Synchronous commit() ensures the secret is written before DebugAppCheckProviderFactory reads it.
                    prefs.edit()
                        .putString(DEBUG_SECRET_KEY, intentDebugToken)
                        .commit()
                    AppCheckDiagnostics.activeMode = "debug-intent"
                    AppCheckDiagnostics.activeDebugToken = intentDebugToken
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance()
                    )
                    Log.d(TAG, "DebugAppCheckProviderFactory installed with intent debug token.")
                }
                savedDebugToken != null -> {
                    AppCheckDiagnostics.activeMode = "debug-saved"
                    AppCheckDiagnostics.activeDebugToken = savedDebugToken
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance()
                    )
                    Log.d(TAG, "DebugAppCheckProviderFactory installed with saved debug token.")
                }
                hasRealRecaptchaKey -> {
                    // Sideloaded GitHub Actions debug APK on a real phone has no FIREBASE_APPCHECK_DEBUG_TOKEN extra;
                    // use the provisioned reCAPTCHA Enterprise provider instead of an unregistered random debug UUID.
                    AppCheckDiagnostics.activeMode = "recaptcha"
                    AppCheckDiagnostics.activeDebugToken = null
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                    Log.d(TAG, "No debug token supplied; installed RecaptchaAppCheckProviderFactory.")
                }
                else -> {
                    val generated = UUID.randomUUID().toString()
                    prefs.edit()
                        .putString(DEBUG_SECRET_KEY, generated)
                        .commit()
                    AppCheckDiagnostics.activeMode = "debug-generated"
                    AppCheckDiagnostics.activeDebugToken = generated
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance()
                    )
                    Log.w(TAG, "No debug token or reCAPTCHA key found; generated debug token: $generated")
                }
            }
        } else {
            if (hasRealRecaptchaKey) {
                AppCheckDiagnostics.activeMode = "recaptcha"
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
            } else {
                AppCheckDiagnostics.activeMode = "missing-recaptcha-key"
                Log.e(TAG, "recaptcha_site_key resource missing or blank.")
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}
