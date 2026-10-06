package com.superin.app.auth

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.CenteredColumn
import com.superin.app.R
import com.superin.app.SignedOutMaxWidth
import com.superin.app.chat.ThinkingDots
import com.superin.app.chat.UserBubbleCard
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.ActionCard
import com.superin.platform.sdk.ui.AgentAvatar
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.MascotArt
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

internal const val INTRO_PAGES = 4
internal const val DEMO_CARD_TAG = "intro_demo_card"

/** An upper bound, not the exact length: 64 typed characters plus the think beat. The demo ends sooner. */
internal const val DEMO_TOTAL_MS = 64 * 35L + 900L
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
    // Back steps through the pages; the first page and sign-in (where a seen device lands) exit.
    BackHandler(enabled = pager.currentPage in 1 until LAST_PAGE) {
        scope.launch { pager.animateScrollToPage(pager.currentPage - 1) }
    }
    CenteredColumn(SignedOutMaxWidth, Modifier.systemBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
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
            AnimatedVisibility(pager.settledPage < LAST_PAGE, enter = Motion.rowEnter, exit = Motion.rowExit) {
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
}

@Composable
private fun IntroPage(art: @Composable () -> Unit, title: String, body: String) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.screenMargin),
        verticalArrangement = Arrangement.spacedBy(Spacing.base, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        art()
        Text(
            title,
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            body,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * One node for a screen reader -- "Page 2 of 4" -- not four unlabelled shapes. The current page is a
 * tint capsule that widens and eases in; the others are `outline` dots, 3:1 on the background (WCAG
 * 1.4.11 for a graphic that conveys state; carry 16).
 */
@Composable
private fun PageDots(current: Int) {
    val c = SuperinTheme.colors
    val description = stringResource(R.string.intro_page, current + 1, INTRO_PAGES)
    Row(
        Modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(INTRO_PAGES) { i ->
            val on = i == current
            val width by animateDpAsState(
                if (on) DotActiveWidth else DotSize,
                Motion.medium(Dp.VisibilityThreshold),
                label = "introDotWidth",
            )
            val color = animatedColor(if (on) c.tint else c.outline, "introDot")
            Box(Modifier.size(width, DotSize).background(color, PillShape))
        }
    }
}

private val DotSize = 8.dp
private val DotActiveWidth = 20.dp

/**
 * Page 2 art: the user ask types itself, the agent thinks, and the card it answers with lands.
 * [playing] is true only while this page is the settled one. A page not yet played waits at the
 * start frame (nothing drawn) while it slides in; with animators off, or once played and left, it
 * is the final frame -- never half-typed.
 */
@Composable
internal fun IntroDemo(playing: Boolean, entries: List<AppEntry>, modifier: Modifier = Modifier) {
    val bundled = remember(entries) { entries.associateBy { it.appId } }
    val reminders = bundled["reminders"]
    val prompt = stringResource(R.string.intro_demo_prompt)
    val enabled = ValueAnimator.areAnimatorsEnabled()
    val animate = playing && enabled
    var played by remember { mutableStateOf(false) }
    var typed by remember(prompt) { mutableIntStateOf(if (enabled) 0 else prompt.length) }
    var thinking by remember { mutableStateOf(false) }
    var cardShown by remember { mutableStateOf(!enabled) }
    LaunchedEffect(animate, prompt) {
        if (!animate) {
            if (!enabled || played) {
                typed = prompt.length
                thinking = false
                cardShown = true
            }
            return@LaunchedEffect
        }
        played = true
        typed = 0
        cardShown = false
        while (typed < prompt.length) {
            delay(TYPE_MS)
            typed++
        }
        thinking = true
        delay(THINK_MS)
        thinking = false
        cardShown = true
    }
    // Reserve the final frame's height so the title below holds still while the beats land.
    Column(modifier.fillMaxWidth().heightIn(min = 220.dp), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        if (typed > 0) {
            // The full prompt is what a screen reader gets; the typing is only for eyes.
            UserBubbleCard(Modifier.align(Alignment.End).semantics { contentDescription = prompt }) {
                Text(prompt.take(typed), Modifier.semantics { hideFromAccessibility() })
            }
        }
        AnimatedVisibility(thinking, enter = Motion.rowEnter, exit = Motion.rowExit) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                AgentAvatar(thinking = true, contentDescription = null)
                ThinkingDots()
            }
        }
        AnimatedVisibility(
            cardShown,
            enter = fadeIn(Motion.fast()) + slideInVertically(Motion.medium(IntOffset.VisibilityThreshold)) { it / 3 },
        ) {
            ActionCard(
                icon = appIconOf("reminders", bundled, null),
                accent = accentOf("reminders", bundled),
                appName = reminders?.let { stringResource(it.titleRes) }.orEmpty(),
                event = stringResource(R.string.intro_demo_event),
                modifier = Modifier.testTag(DEMO_CARD_TAG),
            ) {
                Text(stringResource(R.string.intro_demo_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.intro_demo_when), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private const val TYPE_MS = 35L
private const val THINK_MS = 900L
private const val TILE_STAGGER_MS = 90L

/** Page 3 art: the mascot with the apps flying out of it to fan over it on an arc. */
@Composable
internal fun IntroAppsArt(entries: List<AppEntry>, playing: Boolean, modifier: Modifier = Modifier) {
    val bundled = remember(entries) { entries.associateBy { it.appId } }
    val tiles = entries.take(MAX_TILES)
    val enabled = ValueAnimator.areAnimatorsEnabled()
    val animate = playing && enabled
    var played by remember { mutableStateOf(false) }
    val progress = remember(tiles.size) { List(tiles.size) { Animatable(if (enabled) 0f else 1f) } }
    LaunchedEffect(animate, progress) {
        if (animate) played = true
        progress.forEachIndexed { i, p ->
            if (animate) {
                p.snapTo(0f)
                launch {
                    delay(TILE_STAGGER_MS * i)
                    p.animateTo(1f, Motion.medium())
                }
            } else if (!enabled || played) {
                p.snapTo(1f)
            }
        }
    }
    Box(modifier.size(width = 280.dp, height = 220.dp), contentAlignment = Alignment.BottomCenter) {
        MascotArt(MascotPose.Happy, Modifier.size(140.dp))
        tiles.forEachIndexed { i, entry ->
            // 150 deg down to 30 deg, left to right; a lone tile sits straight up.
            val angle = Math.toRadians(if (tiles.size == 1) 90.0 else 150.0 - 120.0 * i / (tiles.size - 1))
            val x = (ARC_RADIUS.value * cos(angle)).dp
            val y = -(MASCOT_CENTRE.value + ARC_RADIUS.value * sin(angle) - TILE.value / 2).dp
            val fromY = -(MASCOT_CENTRE.value - TILE.value / 2).dp // the mascot centre
            AppTile(
                appIconOf(entry.appId, bundled, null),
                accentOf(entry.appId, bundled),
                TILE,
                Modifier.align(Alignment.BottomCenter)
                    .graphicsLayer { alpha = progress[i].value.coerceIn(0f, 1f) }
                    .offset {
                        val p = progress[i].value
                        IntOffset((x * p).roundToPx(), (fromY + (y - fromY) * p).roundToPx())
                    },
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

@Preview(name = "Intro, first page, tablet", showBackground = true, widthDp = 1000, heightDp = 700)
@Composable
private fun IntroPreviewTablet() = IntroPreview(darkTheme = false, introSeen = false)
