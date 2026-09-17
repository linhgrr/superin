package com.superin.app.auth

import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.superin.app.SuperinApp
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
 * Not covered: reading a value back. `read` is private and reachable only from
 * `create`, and `create` cannot obtain working prefs here, so the rarest path -- a
 * keyset that decrypts while one of its values does not -- would need a third seam.
 * The guard stays; the claim does not.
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
    @Config(application = SuperinApp::class)
    fun `the app still launches when the token store cannot be encrypted`() {
        // Robolectric runs Application.onCreate for whichever application is configured,
        // so this is the production launch path rather than a hand-built graph: since the
        // graph took its dependencies as parameters, SuperinApp is where the store is
        // built, and that is inside onCreate where no caller can catch a throw.
        //
        // Note how this one fails if the fail-soft is lost: not on an assertion, but
        // before reaching one, exactly as the app would fail to start.
        val app = ApplicationProvider.getApplicationContext<SuperinApp>()

        assertFalse(app.graph.tokenStore.isSignedIn.value)
        assertNull(app.graph.tokenStore.load())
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
        val hostile = object : SharedPreferences by prefs("hostile") {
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

    @Test
    fun `clear signs the user out even when the write cannot land`() {
        val store = EncryptedTokenStore.create(context())
        store.save(TokenPair(accessToken = "a", refreshToken = "r"))

        store.clear()

        assertNull(store.load())
        assertFalse(store.isSignedIn.value)
    }

    @Test
    fun `save mirrors both halves of the pair into the store, and clear empties it`() {
        // Every other test here runs with persistence already broken, which is exactly
        // the condition under which a save() that wrote nothing looks identical to one
        // that worked. This is the only test that can tell them apart -- and surviving a
        // restart is what the class is for.
        //
        // Asserted on the values rather than the keys: the key names are private and are
        // nobody's contract, while "both tokens reached the store" is.
        val prefs = prefs("persisted")
        val store = EncryptedTokenStore(prefs, InMemoryTokenStore())

        store.save(TokenPair(accessToken = "a", refreshToken = "r"))

        assertEquals(setOf("a", "r"), prefs.all.values.toSet())

        store.clear()

        // Emptied, not half-emptied: a leftover refresh token is a credential the user
        // has already signed out of.
        assertEquals(emptyMap<String, Any>(), prefs.all)
    }

    @Test
    fun `save mirrors userId into the store too`() {
        // Same rationale as the pair-only test above: the billing client binds a
        // purchase to userId, so it must survive a restart the same way the tokens do.
        val prefs = prefs("persisted-user")
        val store = EncryptedTokenStore(prefs, InMemoryTokenStore())

        store.save(TokenPair(accessToken = "a", refreshToken = "r", userId = "u-1"))

        assertEquals(setOf("a", "r", "u-1"), prefs.all.values.toSet())
    }

    /** A plain, working SharedPreferences -- one file per test, so order cannot matter. */
    private fun prefs(name: String): SharedPreferences =
        context().getSharedPreferences(name, android.content.Context.MODE_PRIVATE)
}
