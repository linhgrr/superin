package com.superin.app.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.app.chat.UserBubbleCard
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.ActionCard
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.MascotArt
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

internal const val INTRO_PAGES = 4
private const val LAST_PAGE = INTRO_PAGES - 1

/**
 * The sign-in screen's integration half.
 *
 * No navigation of its own, deliberately: a successful sign-in flips the token store's
 * `isSignedIn`, which the app root observes to swap this screen for the shell (see
 * [AuthViewModel.signIn]).
 *
 * @param viewModel received, never created -- `MainActivity` builds it because only the
 *   Activity has the `applicationContext` and client id its credential provider needs.
 */
@Composable
fun SignInRoute(viewModel: AuthViewModel, introSeen: Boolean, onIntroSeen: () -> Unit, entries: List<AppEntry>) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    IntroScreen(state, introSeen, entries, onSignIn = viewModel::signIn, onIntroSeen = onIntroSeen)
}

/**
 * Three pages that sell the idea, then sign-in as the fourth. A device that has seen them opens
 * straight on sign-in; reaching the last page, by Next or Skip, is what counts as seeing them.
 */
@Composable
fun IntroScreen(
    state: SignInUiState,
    introSeen: Boolean,
    entries: List<AppEntry>,
    onSignIn: () -> Unit,
    onIntroSeen: () -> Unit,
) {
    val pager = rememberPagerState(initialPage = if (introSeen) LAST_PAGE else 0) { INTRO_PAGES }
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager.settledPage) {
        if (pager.settledPage == LAST_PAGE && !introSeen) onIntroSeen()
    }
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            when (page) {
                0 -> IntroPage(
                    { MascotArt(MascotPose.Idle, Modifier.size(160.dp)) },
                    stringResource(R.string.intro_meet_title),
                    stringResource(R.string.intro_meet_body),
                )
                1 -> IntroPage(
                    { IntroDemo(playing = pager.settledPage == 1, entries = entries) },
                    stringResource(R.string.intro_say_title),
                    stringResource(R.string.intro_say_body),
                )
                2 -> IntroPage(
                    { IntroAppsArt(entries, playing = pager.settledPage == 2) },
                    stringResource(R.string.intro_apps_title),
                    stringResource(R.string.intro_apps_body),
                )
                else -> SignInContent(state, onSignIn, Modifier.fillMaxSize())
            }
        }
        AnimatedVisibility(pager.currentPage < LAST_PAGE) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton({ scope.launch { pager.animateScrollToPage(LAST_PAGE) } }) {
                    Text(stringResource(R.string.intro_skip))
                }
                PageDots(pager.currentPage)
                Button({ scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }) {
                    Text(stringResource(R.string.intro_next))
                }
            }
        }
    }
}

@Composable
private fun IntroPage(art: @Composable () -> Unit, title: String, body: String) {
    Column(
        Modifier.fillMaxSize().padding(Spacing.screenMargin),
        verticalArrangement = Arrangement.spacedBy(Spacing.base, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        art()
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            body,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** One node for a screen reader -- "Page 2 of 4" -- not four unlabelled circles. */
@Composable
private fun PageDots(current: Int) {
    val description = stringResource(R.string.intro_page, current + 1, INTRO_PAGES)
    Row(
        Modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        repeat(INTRO_PAGES) { i ->
            val color by animateColorAsState(
                if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                label = "introDot",
            )
            Box(Modifier.size(8.dp).background(color, CircleShape))
        }
    }
}

/**
 * Page 2's art: the user's ask, then the card the agent answers with. Static for now; [playing] is
 * the hook for the motion (true only while this page is the settled one).
 */
@Composable
internal fun IntroDemo(playing: Boolean, entries: List<AppEntry>, modifier: Modifier = Modifier) {
    val bundled = remember(entries) { entries.associateBy { it.appId } }
    val reminders = bundled["reminders"]
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        UserBubbleCard(Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.intro_demo_prompt), Modifier.padding(Spacing.base))
        }
        ActionCard(
            icon = appIconOf("reminders", bundled, null),
            accent = accentOf("reminders", bundled),
            appName = reminders?.let { stringResource(it.titleRes) }.orEmpty(),
            event = stringResource(R.string.intro_demo_event),
        ) {
            Text(stringResource(R.string.intro_demo_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.intro_demo_when), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Page 3's art: the mascot with the apps fanned over it on an arc. Static for now, like [IntroDemo]. */
@Composable
internal fun IntroAppsArt(entries: List<AppEntry>, playing: Boolean, modifier: Modifier = Modifier) {
    val bundled = remember(entries) { entries.associateBy { it.appId } }
    val tiles = entries.take(MAX_TILES)
    Box(modifier.size(width = 280.dp, height = 220.dp), contentAlignment = Alignment.BottomCenter) {
        MascotArt(MascotPose.Happy, Modifier.size(140.dp))
        tiles.forEachIndexed { i, entry ->
            // 150 deg down to 30 deg, left to right; a lone tile sits straight up.
            val angle = Math.toRadians(if (tiles.size == 1) 90.0 else 150.0 - 120.0 * i / (tiles.size - 1))
            AppTile(
                appIconOf(entry.appId, bundled, null),
                accentOf(entry.appId, bundled),
                TILE,
                Modifier.align(Alignment.BottomCenter).offset(
                    x = (ARC_RADIUS.value * cos(angle)).dp,
                    y = -(MASCOT_CENTRE.value + ARC_RADIUS.value * sin(angle) - TILE.value / 2).dp,
                ),
            )
        }
    }
}

private const val MAX_TILES = 6
private val TILE = 48.dp
private val ARC_RADIUS = 120.dp
private val MASCOT_CENTRE = 70.dp

@Preview(name = "Intro, first page, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IntroPreviewLight() = IntroPreview(darkTheme = false, introSeen = false)

@Preview(name = "Intro, first page, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IntroPreviewDark() = IntroPreview(darkTheme = true, introSeen = false)

@Preview(name = "Intro, sign-in, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IntroSignInPreviewLight() = IntroPreview(darkTheme = false)

@Preview(name = "Intro, sign-in, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IntroSignInPreviewDark() = IntroPreview(darkTheme = true)

@Preview(name = "Intro, sign-in in flight, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IntroLoadingPreviewLight() = IntroPreview(darkTheme = false, state = SignInUiState.Loading)

@Preview(name = "Intro, sign-in in flight, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IntroLoadingPreviewDark() = IntroPreview(darkTheme = true, state = SignInUiState.Loading)

@Preview(name = "Intro, sign-in error, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IntroErrorPreviewLight() = IntroPreview(darkTheme = false, state = errorState)

@Preview(name = "Intro, sign-in error, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IntroErrorPreviewDark() = IntroPreview(darkTheme = true, state = errorState)

private val errorState = SignInUiState.Error(UserMessage(R.string.sign_in_no_google_account))

@Composable
private fun IntroPreview(darkTheme: Boolean, introSeen: Boolean = true, state: SignInUiState = SignInUiState.Idle) {
    SuperinTheme(darkTheme = darkTheme) {
        IntroScreen(state, introSeen, entries = emptyList(), onSignIn = {}, onIntroSeen = {})
    }
}
