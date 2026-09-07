package com.superin.app

import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.generated.TokenPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.GeneralSecurityException

/**
 * What happens when the device's keystore will not cooperate.
 *
 * Robolectric is the fault injection, not a mock: it does not shadow
 * AndroidKeyStore, so `EncryptedSharedPreferences.create` really fails here, the
 * same way it fails on a phone whose keyset was restored from cloud backup without
 * the key that unwraps it. Before this, that threw out of
 * `Application.onCreate` — a launch loop the user could only escape by clearing
 * app data, and the reason StoreScreenTest still refuses to boot the app graph.
 *
 * These tests deliberately do not assert anything about encryption. They assert
 * that a broken keystore costs the user a sign-in and nothing more.
 *
 * Not covered: the guard around reading a value back. `create` only reaches it when
 * the store opened successfully, which cannot happen here, and it is only reachable
 * through `create` -- so covering it would mean a third seam for the rarest path (a
 * keyset that decrypts while one of its values does not). The guard stays; the claim
 * does not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class EncryptedTokenStoreTest {

    private fun context() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test
    fun `an unusable keystore yields a signed-out store instead of throwing`() {
        val store = EncryptedTokenStore.create(context())

        assertNull(store.load())
        assertFalse(store.isSignedIn.value)
    }

    @Test
    fun `the app graph still builds when the token store cannot be encrypted`() {
        // The property that actually matters: this runs inside
        // Application.onCreate, where there is no caller to catch anything.
        val graph = AppGraph(context())

        assertFalse(graph.tokenStore.isSignedIn.value)
        assertNull(graph.tokenStore.load())
    }

    @Test
    fun `a session works for this process even when nothing can be persisted`() {
        // Degraded, not dead. Ktor reads the pair back through load() on every
        // request, so serving reads from memory is what keeps a sign-in usable on a
        // device where the write silently goes nowhere.
        val store = EncryptedTokenStore.create(context())

        store.save(TokenPair(accessToken = "a", refreshToken = "r"))

        assertEquals("a", store.load()?.accessToken)
        assertEquals("r", store.load()?.refreshToken)
        assertTrue(store.isSignedIn.value)
    }

    @Test
    fun `a key that goes bad mid-session costs durability, not the process`() {
        // The case a null prefs short-circuits past, and the one that would crash
        // during ordinary use rather than at launch: the store opened fine, then the
        // key stopped working -- a lockscreen change can invalidate one. save() is
        // called right after a sign-in or a token refresh, so an escaping throw here
        // is a crash in the middle of a working session.
        //
        // Thrown from edit() rather than from the editor's apply(), where encryption
        // really happens; both are inside the same runCatching.
        val hostile = object : SharedPreferences by realPrefs() {
            override fun edit(): SharedPreferences.Editor = throw GeneralSecurityException("key is gone")
        }
        val store = EncryptedTokenStore(hostile, InMemoryTokenStore())

        store.save(TokenPair(accessToken = "a", refreshToken = "r"))

        assertEquals("a", store.load()?.accessToken)
        assertTrue(store.isSignedIn.value)

        store.clear()

        assertNull(store.load())
        assertFalse(store.isSignedIn.value)
    }

    /** A plain, working SharedPreferences to delegate the uninteresting members to. */
    private fun realPrefs(): SharedPreferences =
        context().getSharedPreferences("test_plain", android.content.Context.MODE_PRIVATE)

    @Test
    fun `clear signs the user out even when the write cannot land`() {
        val store = EncryptedTokenStore.create(context())
        store.save(TokenPair(accessToken = "a", refreshToken = "r"))

        store.clear()

        assertNull(store.load())
        assertFalse(store.isSignedIn.value)
    }
}
