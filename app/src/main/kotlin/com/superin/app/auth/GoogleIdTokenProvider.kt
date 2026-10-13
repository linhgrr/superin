package com.superin.app.auth

import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/**
 * One Google sign-in credential: the id token the backend verifies, plus the display
 * name, email and given name the sheet already returned alongside it.
 *
 * [idToken] is the secret the server checks; [displayName]/[email] are what the Profile
 * screen shows. They travel together only as far as [AuthViewModel] — the token is never
 * persisted here, only the name, email and given name are (see [UserIdentityStore]). Both display
 * fields are nullable because the account may withhold either.
 */
data class GoogleCredential(
    val idToken: String,
    val displayName: String?,
    val email: String?,
    val givenName: String? = null,
)

/** Yields a Google sign-in credential. Behind an interface so [AuthViewModel] is testable
 *  without the Android Credential Manager. */
interface GoogleIdTokenProvider {
    suspend fun getCredential(): GoogleCredential
}

/** Real implementation. Not unit-tested — Credential Manager is Android framework. */
class CredentialManagerGoogleIdTokenProvider(private val context: Context, private val serverClientId: String) :
    GoogleIdTokenProvider {
    override suspend fun getCredential(): GoogleCredential {
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(serverClientId)
            .setFilterByAuthorizedAccounts(false)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val result = try {
            CredentialManager.create(context).getCredential(context, request)
        } catch (e: GetCredentialException) {
            // The screen shows a short message; the provider's own reason (a status code such as
            // [28444] for an OAuth client mismatch) is only ever here.
            Log.w(TAG, "getCredential failed: ${e.type}: ${e.errorMessage}", e)
            throw e
        }
        val credential = GoogleIdTokenCredential.createFrom(result.credential.data)
        // `id` is the account email in a Google ID token credential; `displayName` is the
        // full name. Either may be absent, so both stay nullable.
        return GoogleCredential(
            idToken = credential.idToken,
            displayName = credential.displayName,
            email = credential.id,
            givenName = credential.givenName,
        )
    }
}

private const val TAG = "GoogleSignIn"
