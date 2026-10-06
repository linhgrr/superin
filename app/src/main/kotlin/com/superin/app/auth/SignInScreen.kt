package com.superin.app.auth

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.app.legalUrl
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.resolve
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.MascotArt
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen

@Composable
fun SignInScreen(state: SignInUiState, onSignIn: () -> Unit) {
    SignInContent(state, onSignIn, Modifier.fillMaxSize().systemBarsPadding())
}

/** The sign-in body, also the intro pager's last page, which supplies the insets itself. */
@Composable
internal fun SignInContent(state: SignInUiState, onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    // Brand + value + action centred as one group: the button rides a fixed gap
    // under the value props rather than being pinned to the bottom edge, so it
    // sits higher with balanced space above and below. Vertical padding only: the
    // inset group spans the width and insets itself, as the kit assumes.
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(vertical = Spacing.screenMargin),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BrandMark()
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = Spacing.screenMargin).padding(top = Spacing.base)
                .semantics { heading() },
        )
        Text(
            stringResource(R.string.sign_in_tagline),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = Spacing.screenMargin).padding(top = Spacing.xs),
        )
        // The value props as one inset group (spec §4 Sign-in). Two rows, not the mockup's three: the
        // third ("Reminders at the right time") wanted a bell, which the SDK does not ship.
        InsetGroup(Modifier.padding(top = Spacing.xl)) {
            FeatureRow(com.superin.platform.sdk.R.drawable.superin_ic_auto_awesome, R.string.sign_in_feature_answers)
            InsetSeparator(startIndent = FeatureTextIndent)
            FeatureRow(com.superin.platform.sdk.R.drawable.superin_ic_extension, R.string.sign_in_feature_apps)
        }

        // Action, a moderate gap below the value props.
        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin).padding(top = Spacing.xxl)) {
            AnimatedRow((state as? SignInUiState.Error)?.message) { message ->
                Text(
                    stringResource(R.string.sign_in_error, message.resolve()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.md),
                )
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

/** The Pocket bot, full height, as the app's mark. */
@Composable
private fun BrandMark() {
    MascotArt(MascotPose.Idle, Modifier.size(112.dp))
}

/** An icon on a tint-soft square, then a label -- one value-prop row of the group. */
@Composable
private fun FeatureRow(@DrawableRes icon: Int, @StringRes label: Int) {
    Row(
        Modifier.fillMaxWidth().padding(Spacing.base),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Box(
            Modifier.size(FeatureIconBox).background(SuperinTheme.colors.tintSoft, MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(FeatureIconSize),
            )
        }
        Text(
            stringResource(label),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private val FeatureIconBox = 36.dp
private val FeatureIconSize = 20.dp
private val FeatureTextIndent = Spacing.base + FeatureIconBox + Spacing.md

/**
 * Google's sign-in button (spec §4): a capsule on the card colour with a 1 px `outline` stroke --
 * white in light, as Google's light neutral button; Google's dark neutral in dark -- carrying the
 * 4-colour "G" and its label. Disabled while [loading] guards the credential sheet against a second
 * tap; the label cross-fades to a spinner, and only the one on screen is spoken.
 */
@Composable
private fun GoogleSignInButton(loading: Boolean, onSignIn: () -> Unit) {
    val c = SuperinTheme.colors
    Button(
        onClick = onSignIn,
        enabled = !loading,
        shape = PillShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = c.card,
            contentColor = c.label,
            // Held steady while disabled -- the spinner, not a grey-out, signals work.
            disabledContainerColor = c.card,
            disabledContentColor = c.label,
        ),
        border = BorderStroke(GoogleStroke, c.outline),
        modifier = Modifier.fillMaxWidth().height(GoogleButtonHeight),
    ) {
        Crossfade(loading, animationSpec = Motion.fast(), label = "signInButton") { inFlight ->
            Box(Modifier.semanticsOnlyWhen(inFlight == loading), contentAlignment = Alignment.Center) {
                if (inFlight) {
                    CircularProgressIndicator(Modifier.size(SpinnerSize), strokeWidth = SpinnerStroke, color = c.label)
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Image(
                            painterResource(R.drawable.ic_google_g),
                            contentDescription = null,
                            modifier = Modifier.size(GoogleLogoSize),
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
}

private val GoogleButtonHeight = 52.dp

/** Spec §4's 1 px stroke, as 1 dp: `Dp.Hairline` is one physical pixel, too faint on a dense screen. */
private val GoogleStroke = 1.dp
private val GoogleLogoSize = 20.dp
private val SpinnerSize = 20.dp
private val SpinnerStroke = 2.dp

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
