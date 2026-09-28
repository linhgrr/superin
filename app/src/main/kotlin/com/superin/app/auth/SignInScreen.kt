package com.superin.app.auth

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.app.legalUrl
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.resolve
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

/**
 * The sign-in screen's integration half.
 *
 * No navigation of its own, deliberately: a successful sign-in flips the token store's
 * `isSignedIn`, which the app root observes to swap this screen for the shell (see
 * [AuthViewModel.signIn]). So there is no navigation callback for this Route to own, and
 * nothing here to collect but the state.
 *
 * @param viewModel received, never created -- `MainActivity` builds it because only the
 *   Activity has the `applicationContext` and client id its credential provider needs.
 */
@Composable
fun SignInRoute(viewModel: AuthViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SignInScreen(state = state, onSignIn = viewModel::signIn)
}

@Composable
fun SignInScreen(state: SignInUiState, onSignIn: () -> Unit) {
    // Brand + value + action centred as one group: the button rides a fixed gap
    // under the value props rather than being pinned to the bottom edge, so it
    // sits higher with balanced space above and below.
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(Spacing.screenMargin),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BrandMark()
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = Spacing.base),
        )
        Text(
            stringResource(R.string.sign_in_tagline),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.xs),
        )
        Column(
            Modifier.fillMaxWidth().padding(top = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            // Two rows, not the mockup's three: the third ("Reminders at the right
            // time") wanted a bell, and the SDK ships no bell/clock/notification icon.
            // The spec's own fallback -- two rows over a new asset -- applies.
            FeatureRow(
                icon = com.superin.platform.sdk.R.drawable.superin_ic_auto_awesome,
                label = R.string.sign_in_feature_answers,
            )
            FeatureRow(
                icon = com.superin.platform.sdk.R.drawable.superin_ic_extension,
                label = R.string.sign_in_feature_apps,
            )
        }

        // Action, a moderate gap below the value props.
        Column(Modifier.fillMaxWidth().padding(top = Spacing.xxl)) {
            AnimatedVisibility(visible = state is SignInUiState.Error) {
                // Read on the smart-cast binding, not a cast: `AnimatedVisibility` keeps a
                // just-cleared error mounted through its exit animation, so re-check inside.
                val error = state as? SignInUiState.Error
                if (error != null) {
                    Text(
                        stringResource(R.string.sign_in_error, error.message.resolve()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.md),
                    )
                }
            }
            GoogleSignInButton(loading = state is SignInUiState.Loading, onSignIn = onSignIn)
            ConsentLine(Modifier.fillMaxWidth().padding(top = Spacing.md))
        }
    }
}

/**
 * What continuing means, with both documents one tap away before an account exists: the
 * express consent Vietnamese data-protection law asks for, and the policy Play expects to be
 * reachable. One sentence with a slot per name, so a translator owns the word order; the
 * names are strings of their own so each can carry its link.
 *
 * A link's hit area is its line of text, not 48dp -- `LinkAnnotation` has no touch-target
 * knob. It is inline text in a line of its own under the button, which is the case WCAG
 * 2.5.8 exempts from its target size.
 */
@Composable
private fun ConsentLine(modifier: Modifier = Modifier) {
    val terms = stringResource(R.string.sign_in_consent_terms)
    val privacy = stringResource(R.string.sign_in_consent_privacy)
    val sentence = stringResource(R.string.sign_in_consent, terms, privacy)
    val links = listOf(terms to legalUrl("terms"), privacy to legalUrl("privacy"))
    val linkStyles = TextLinkStyles(
        SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline),
    )
    val text = buildAnnotatedString {
        append(sentence)
        links.forEach { (name, url) ->
            // ponytail: first occurrence of the name, wrong only if a translation repeats its
            // exact words before the slot; split the template on %n$s if one ever does.
            // A translation that drops a slot loses that link rather than crashing the screen.
            val start = sentence.indexOf(name)
            if (start >= 0) addLink(LinkAnnotation.Url(url, linkStyles), start, start + name.length)
        }
    }
    Text(
        text,
        modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/** The 64dp app mark: the chat top bar's primary circle + auto_awesome, scaled up and squared. */
@Composable
private fun BrandMark() {
    Box(
        Modifier.size(64.dp).background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_auto_awesome),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(32.dp),
        )
    }
}

/** An icon in a soft primary-tinted square + a label -- one value-prop line. */
@Composable
private fun FeatureRow(@DrawableRes icon: Int, @StringRes label: Int) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            stringResource(label),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * The Google-branded sign-in button: full width, an outlined surface tile carrying the
 * 4-colour "G" and its label. Disabled while [loading] guards the credential sheet against
 * a second tap; the content crossfades to a spinner rather than snapping.
 */
@Composable
private fun GoogleSignInButton(loading: Boolean, onSignIn: () -> Unit) {
    val surface = MaterialTheme.colorScheme.surfaceContainerLowest
    val onSurface = MaterialTheme.colorScheme.onSurface
    Button(
        onClick = onSignIn,
        enabled = !loading,
        shape = MaterialTheme.shapes.large,
        colors = ButtonDefaults.buttonColors(
            containerColor = surface,
            contentColor = onSurface,
            // Hold the tile steady while disabled -- the spinner, not a grey-out, signals work.
            disabledContainerColor = surface,
            disabledContentColor = onSurface,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        Crossfade(targetState = loading, label = "signInButton") { inFlight ->
            if (inFlight) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = onSurface,
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Image(
                        painterResource(R.drawable.ic_google_g),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        stringResource(R.string.sign_in_google_button),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
        }
    }
}

@Preview(name = "Sign in, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun SignInScreenPreviewLight() = SignInScreenPreview(darkTheme = false)

@Preview(name = "Sign in, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun SignInScreenPreviewDark() = SignInScreenPreview(darkTheme = true)

/** The button disables itself, so a second tap cannot open a second credential sheet. */
@Preview(name = "Sign in, in flight", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun SignInScreenPreviewLoading() = SignInScreenPreview(darkTheme = false, state = SignInUiState.Loading)

@Preview(name = "Sign in, no Google account", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun SignInScreenPreviewError() = SignInScreenPreview(
    darkTheme = false,
    state = SignInUiState.Error(UserMessage(R.string.sign_in_no_google_account)),
)

@Composable
private fun SignInScreenPreview(darkTheme: Boolean, state: SignInUiState = SignInUiState.Idle) {
    SuperinTheme(darkTheme = darkTheme) {
        SignInScreen(state = state, onSignIn = {})
    }
}
