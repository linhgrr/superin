package com.superin.app

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/** Yields a Google ID token. Behind an interface so [AuthViewModel] is testable
 *  without the Android Credential Manager. */
interface GoogleIdTokenProvider {
    suspend fun getIdToken(): String
}

/** Real implementation. Not unit-tested — Credential Manager is Android framework. */
class CredentialManagerGoogleIdTokenProvider(
    private val context: Context,
    private val serverClientId: String,
) : GoogleIdTokenProvider {
    override suspend fun getIdToken(): String {
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(serverClientId)
            .setFilterByAuthorizedAccounts(false)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val result = CredentialManager.create(context).getCredential(context, request)
        return GoogleIdTokenCredential.createFrom(result.credential.data).idToken
    }
}
