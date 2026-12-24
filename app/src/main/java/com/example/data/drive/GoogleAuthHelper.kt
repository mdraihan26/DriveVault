package com.example.data.drive

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.security.MessageDigest

sealed interface DriveAuthOutcome {
    data class Authorized(val accessToken: String) : DriveAuthOutcome
    data class ResolutionRequired(val pendingIntent: PendingIntent) : DriveAuthOutcome
    data class Failed(
        val message: String,
        val statusCode: Int? = null,
        val needsOAuthConfig: Boolean = false,
    ) : DriveAuthOutcome
}

class GoogleAuthHelper(private val context: Context) {

    @Volatile
    private var lastAccessToken: String? = null

    companion object {
        private const val TAG = "GoogleAuthHelper"

        // Matches the exact scopes approved in Google Cloud OAuth consent configuration.
        val DRIVE_SCOPES: List<Scope> = listOf(
            Scope("https://www.googleapis.com/auth/drive.file"),
            Scope("https://www.googleapis.com/auth/userinfo.email"),
            Scope("https://www.googleapis.com/auth/userinfo.profile"),
        )
    }

    suspend fun requestAuthorization(
        activity: Activity? = null,
        accountEmail: String? = null,
    ): DriveAuthOutcome {
        val targetContext: Context = activity ?: context
        val client = Identity.getAuthorizationClient(targetContext)
        return try {
            val builder = AuthorizationRequest.builder()
                .setRequestedScopes(DRIVE_SCOPES)
            if (!accountEmail.isNullOrBlank() && accountEmail.contains("@")) {
                builder.setAccount(Account(accountEmail, "com.google"))
            }
            val result = client.authorize(builder.build()).await()
            toOutcome(result)
        } catch (e: ApiException) {
            Log.w(TAG, "Authorization failed with status code ${e.statusCode}")
            mapApiException(e.statusCode)
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected authorization error: ${e.javaClass.simpleName}")
            DriveAuthOutcome.Failed(
                message = "Unable to connect to Google Drive. Check that Google Play Services is updated and try again.",
            )
        }
    }

    /**
     * Builds the system Google Account Picker intent listing every Gmail account
     * on the device (plus "+ Add account"), requiring zero runtime permissions.
     */
    fun createGoogleAccountPickerIntent(selectedEmail: String? = null): Intent {
        val selectedAccount = selectedEmail
            ?.takeIf { it.contains("@") }
            ?.let { Account(it, "com.google") }
        return AccountManager.newChooseAccountIntent(
            selectedAccount,
            null,
            arrayOf("com.google"),
            null,
            null,
            null,
            null,
        )
    }

    /**
     * Silent authorization check suitable for WorkManager background jobs.
     * Targets the exact Gmail account the user picked. Never throws.
     */
    suspend fun getSilentAccessToken(accountEmail: String? = null): String? {
        return when (val outcome = requestAuthorization(activity = null, accountEmail = accountEmail)) {
            is DriveAuthOutcome.Authorized -> outcome.accessToken
            is DriveAuthOutcome.ResolutionRequired -> null
            is DriveAuthOutcome.Failed -> null
        }
    }

    fun extractResultFromIntent(
        resultCode: Int,
        data: Intent?,
        activity: Activity? = null,
    ): DriveAuthOutcome {
        if (resultCode != Activity.RESULT_OK && data == null) {
            return DriveAuthOutcome.Failed("Google Drive authorization was cancelled.", statusCode = 12501)
        }
        if (data == null) {
            return DriveAuthOutcome.Failed("No authorization response received from Google.")
        }
        val targetContext: Context = activity ?: context
        val client = Identity.getAuthorizationClient(targetContext)
        return try {
            val result = client.getAuthorizationResultFromIntent(data)
            toOutcome(result)
        } catch (e: ApiException) {
            Log.w(TAG, "Failed extracting auth intent result: ${e.statusCode}")
            mapApiException(e.statusCode)
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected intent extraction error: ${e.javaClass.simpleName}")
            DriveAuthOutcome.Failed("Could not complete Google Drive authorization.")
        }
    }

    suspend fun clearCachedToken(token: String? = lastAccessToken) {
        val target = token?.takeIf { it.isNotBlank() } ?: return
        lastAccessToken = null
        withContext(Dispatchers.IO) {
            runCatching {
                GoogleAuthUtil.clearToken(context, target)
            }
        }
    }

    /**
     * Reads the currently installed APK's signing certificate SHA-1 fingerprint
     * so users can easily verify or register it in Google Cloud Console if needed.
     */
    @Suppress("DEPRECATION")
    fun getSigningSha1Fingerprint(): String {
        return runCatching {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES,
                )
                val signingInfo = info.signingInfo
                if (signingInfo == null) {
                    emptyArray()
                } else if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
            } else {
                val info = context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNATURES,
                )
                info.signatures ?: emptyArray()
            }
            val certBytes = signatures.firstOrNull()?.toByteArray() ?: return@runCatching "Unavailable"
            val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
            digest.joinToString(":") { "%02X".format(it) }
        }.getOrDefault("Unavailable")
    }

    private fun mapApiException(code: Int): DriveAuthOutcome.Failed {
        return when (code) {
            10 -> DriveAuthOutcome.Failed(
                message = "Android OAuth client is not configured yet for this app's package name and SHA-1 signature.",
                statusCode = code,
                needsOAuthConfig = true,
            )
            12500 -> DriveAuthOutcome.Failed(
                message = "Google sign-in could not complete. Check that your Google account is added as a Test User in Google Cloud Console and the SHA-1 fingerprint matches.",
                statusCode = code,
                needsOAuthConfig = true,
            )
            12501 -> DriveAuthOutcome.Failed(
                message = "Google sign-in was cancelled.",
                statusCode = code,
            )
            7 -> DriveAuthOutcome.Failed(
                message = "Network error while contacting Google. Check your internet connection.",
                statusCode = code,
            )
            16 -> DriveAuthOutcome.Failed(
                message = "Authorization expired or was revoked. Tap Connect Google Drive again.",
                statusCode = code,
            )
            else -> DriveAuthOutcome.Failed(
                message = "Google Drive authorization returned code $code. Please check your connection and try again.",
                statusCode = code,
            )
        }
    }

    private fun toOutcome(result: AuthorizationResult): DriveAuthOutcome {
        if (result.hasResolution()) {
            val pendingIntent = result.pendingIntent
            if (pendingIntent != null) {
                return DriveAuthOutcome.ResolutionRequired(pendingIntent)
            }
        }
        val token = result.accessToken
        return if (!token.isNullOrBlank()) {
            lastAccessToken = token
            DriveAuthOutcome.Authorized(token)
        } else {
            DriveAuthOutcome.Failed("No Google Drive access token was returned.")
        }
    }
}
