package com.superin.app.chat

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpans
import com.mikepenz.markdown.compose.extendedspans.RoundedCornerSpanPainter
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.MarkdownAnnotator
import com.mikepenz.markdown.model.MarkdownColors
import com.mikepenz.markdown.model.MarkdownExtendedSpans
import com.mikepenz.markdown.model.MarkdownTypography
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownDimens
import com.mikepenz.markdown.model.markdownExtendedSpans
import com.mikepenz.markdown.model.markdownPadding
import com.superin.app.chat.ChatMessage
import com.superin.app.chat.ToolStep
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.intellij.markdown.MarkdownElementTypes

// Markdown rendering for the assistant's chat bubbles, plus the previews that
// are this project's only standing check on it (there is no androidTest source
// set yet, so nothing else looks at a rendered bubble).
//
// Everything here re-tunes multiplatform-markdown-renderer for a *bubble*. Its
// own defaults are calibrated for a full-width document on the app background,
// and three of them are actively wrong inside a coloured card: the text
// colour, the code-block background and the heading scale. Each override says
// what breaks without it.
//
// Where a colour goes is not obvious, because the library splits it in two:
//
// - `MarkdownColors` keeps only the *fills* plus one foreground, `text`. That
//   one is the fallback every renderer lands on: `MarkdownBasicText` resolves
//   `color ?: style.color ?: LocalMarkdownColors.current.text`, and none of the
//   default `MarkdownTypography` styles specifies a colour. So setting
//   `colors.text` alone colours paragraphs, headings, quotes, lists, tables,
//   fenced code and inline code.
// - Anything that must differ from the body — here, links — has to be carried
//   by the `TextStyle` itself in `MarkdownTypography`, because there is no
//   colour slot left for it anywhere else.

/**
 * Gap the renderer leaves between two top-level blocks — and, less obviously,
 * above the first one.
 *
 * `MarkdownElementInternal` emits `Spacer(height = padding.block)` before
 * *every* top-level node — it now takes an `includeSpacer` flag, but it
 * defaults to `true` and `MarkdownSuccess` leaves it at the default, so the
 * first node still gets one too. A blank line between two paragraphs
 * is itself two `EOL` nodes at the root (the `eol` component draws nothing but
 * still gets its spacer). So "a\n\nb" pays this three times between the
 * paragraphs and once above them. 4.dp is picked for the 12.dp gap that buys
 * between the two rounds of a tool-calling turn, which `joinReplyChunk` joins
 * with a blank line.
 */
private val BlockSpacing = 4.dp

/**
 * Bubble padding, short by exactly one [BlockSpacing] at the top to absorb
 * that leading spacer.
 *
 * Without the subtraction a one-line reply sits 4.dp lower in its bubble than
 * the user's plain-`Text` bubble directly above it, which is visible at this
 * size — and the one-line reply is the overwhelmingly common case.
 */
private val BubblePadding = PaddingValues(
    start = 12.dp,
    top = 12.dp - BlockSpacing,
    end = 12.dp,
    bottom = 12.dp,
)

/**
 * Inline-code chip geometry.
 *
 * The renderer paints inline code as an `AnnotatedString` background span, and
 * such a span is a *square rect spanning the whole line box*. Two consequences,
 * both of which look broken on a real reply:
 *
 * - line N's rect ends exactly where line N+1's rect begins, so a wrapped
 *   bullet with code on both lines fuses into one grey staircase;
 * - a square, full-line-height tint reads as a selection highlight, not as
 *   code.
 *
 * [ChipVerticalMargin] is taken off the top *and* the bottom of every rect, so
 * two stacked chips end up separated by twice it. It cannot clip anything: the
 * rect is a backdrop and the glyphs are drawn over it unclipped, so this only
 * shortens the tint. It is also what buys the extra air inside a two-line
 * bullet — see the note in [chatMarkdownExtendedSpans].
 */
private val ChipVerticalMargin = 2.sp
private val ChipCornerRadius = 6.sp
private val ChipBorderWidth = 1.sp

/**
 * The breathing space inside an inline-code chip, as a **no-break** space.
 *
 * The renderer's own inline-code branch is
 * `pushStyle(codeSpanStyle); append(' '); <content>; append(' '); pop()`, so a
 * chip has always had a space of inset inside its tint. The problem is that
 * `' '` is a line-break opportunity: when a chip lands near the end of a line
 * the breaker happily keeps the leading pad on line N and moves the code to
 * line N+1, leaving a one-space-wide fragment of chip stranded at the end of
 * the previous line. That was invisible while the chips were flat grey slabs
 * and became three obvious empty boxes the moment they got a border.
 *
 * U+00A0 removes the break opportunity, so a chip's padding can no longer be
 * separated from the chip. It is the same advance width as `' '` in the
 * monospace face, so nothing else moves. See [chatMarkdownAnnotator].
 */
private const val CHIP_PAD = "\u00A0"

/**
 * Renders one assistant reply as Markdown, padded to sit in a chat bubble.
 *
 * [content] must already be trimmed and non-empty — see [ChatBubble].
 */
@Composable
internal fun MarkdownBubbleText(content: String, modifier: Modifier = Modifier) {
    val colors = chatMarkdownColors()
    val typography = chatMarkdownTypography()
    Markdown(
        content = content,
        colors = colors,
        typography = typography,
        padding = markdownPadding(block = BlockSpacing),
        // Narrower cells than the 160.dp default, which puts even a two-column
        // table past the 85% width cap. The library scrolls a table that does
        // not fit (and a code fence that does not fit) rather than clipping it,
        // so this is about not making the reader scroll for a two-column table
        // that could just have fitted — no component override needed for
        // either block type.
        dimens = markdownDimens(tableCellWidth = 120.dp, tableCellPadding = 8.dp),
        annotator = chatMarkdownAnnotator(colors, typography),
        extendedSpans = chatMarkdownExtendedSpans(),
        // Markdown()'s own modifier default is Modifier.fillMaxSize(), which
        // would stretch every bubble — including a two-word reply — to the
        // full 85% cap.
        modifier = modifier.padding(BubblePadding),
    )
}

/**
 * Colours read off the bubble, not off the app background.
 *
 * The library's defaults are all derived from `colorScheme.onBackground` and
 * `surface`; the bubble is `secondaryContainer`. Left alone, body text renders
 * in `onBackground` on a tinted card (low contrast, and wrong the moment a
 * dark scheme lands) and the code panel renders in a shade that is within a
 * couple of percent of `secondaryContainer` in the baseline light scheme —
 * i.e. invisible.
 *
 * So every colour here is a function of [LocalContentColor], which `Card`
 * already resolved to `onSecondaryContainer` from its own `containerColor`.
 * That keeps the contrast correct against whatever the bubble is, and makes
 * the eventual dark scheme free.
 *
 * `text` is the single foreground the library still owns, and it is the
 * fallback for *everything*: fenced code, inline code and table cells all
 * render through styles that specify no colour of their own, so they land here.
 * The one foreground that must not — the link — is set on its `TextStyle` in
 * [chatMarkdownTypography] instead.
 *
 * `alert` is left at the library default. GitHub alert callouts are neither
 * asked for nor produced by the agent, and theming a block that never renders
 * is a maintenance cost for nothing.
 *
 * `inlineCodeBackground` is only the *fill* of the chip — [chatMarkdownExtendedSpans]
 * repaints it as a rounded, outlined rect. It is deliberately no heavier than
 * the code panel: at the 0.14 it needed when it was a bare square span, several
 * chips in one sentence read as a highlighted region. The border now carries
 * the "this is code" signal, so the fill can stay quiet.
 */
@Composable
private fun chatMarkdownColors(): MarkdownColors {
    val content = LocalContentColor.current
    return markdownColor(
        text = content,
        codeBackground = content.copy(alpha = 0.10f),
        inlineCodeBackground = content.copy(alpha = 0.10f),
        dividerColor = content.copy(alpha = 0.25f),
        tableBackground = content.copy(alpha = 0.05f),
    )
}

/**
 * Re-emits inline code with non-breaking padding, so a chip can never be split
 * from its own inset.
 *
 * This is the renderer's own `CODE_SPAN` branch with two deliberate changes:
 *
 * - the pad is [CHIP_PAD] rather than `' '` — the reason this exists, see there;
 * - the content is taken verbatim between the fences instead of being walked as
 *   markup. A code span cannot contain nested markup, and CommonMark says
 *   backslash escapes and character entities are *not* processed inside one, so
 *   the raw slice is the more faithful reading as well as the shorter one.
 *
 * Returning `true` tells the renderer the node is handled; every other node
 * type falls through to it untouched.
 */
@Composable
private fun chatMarkdownAnnotator(colors: MarkdownColors, typography: MarkdownTypography): MarkdownAnnotator {
    // Exactly how the library derives codeSpanStyle, which is unreachable from
    // out here: it reads the colour off a CompositionLocal that Markdown() only
    // provides further down, so calling it here would silently pick up the
    // library defaults instead of the bubble's. The background is now the only
    // thing overlaid on the style — the chip's *foreground* is whatever the
    // paragraph resolved to, which is `colors.text`.
    val codeSpanStyle: SpanStyle = typography.inlineCode
        .copy(background = colors.inlineCodeBackground)
        .toSpanStyle()
    return markdownAnnotator { content, child ->
        // children are [`, <content...>, `]; anything shorter is malformed
        // (mid-stream, usually) and is better left to the library.
        val fences = child.children
        if (child.type != MarkdownElementTypes.CODE_SPAN || fences.size < 3) {
            false
        } else {
            val start = fences[1].startOffset
            val end = fences[fences.size - 1].startOffset
            if (start < end) {
                pushStyle(codeSpanStyle)
                append(CHIP_PAD)
                // A code span may straddle a source newline; it still has to
                // render as one run.
                append(content.substring(start, end).replace('\n', ' '))
                append(CHIP_PAD)
                pop()
            }
            true
        }
    }
}

/**
 * Repaints the flat inline-code background as a rounded, vertically inset,
 * outlined chip.
 *
 * `RoundedCornerSpanPainter` intercepts every span that carries a `background`,
 * strips it off the `SpanStyle`, and redraws it as a path in a `drawBehind`
 * keyed to the text layout. In this pipeline the only span with a background is
 * `codeSpanStyle` (`typography.inlineCode` plus `colors.inlineCodeBackground`),
 * so this targets inline code and nothing else — a fenced block's panel is a
 * `Box` background rather than a span and is untouched.
 *
 * Two details that are the whole reason this works:
 *
 * - **Horizontal padding is zero, on purpose.** The renderer already emits
 *   `pushStyle(codeSpanStyle); append(' '); …; append(' '); pop()`, so every
 *   chip already carries a space of inset *inside* the tint — the chips were
 *   never short of horizontal padding. Expanding the rect any further would
 *   swallow the single unstyled space that separates two adjacent chips and
 *   weld them together, which is the opposite of the fix.
 * - **The painter is remembered per `MarkdownText`.** `ExtendedSpans` holds the
 *   draw instructions its own `onTextLayout` produced, so one instance cannot
 *   be shared between two texts. `markdownExtendedSpans` takes a `@Composable`
 *   factory that the library invokes inside each `MarkdownText`, which is why
 *   the `remember` sits inside the lambda and not around it.
 *
 * Corner rounding is applied only to a chip's outer corners — the leading edge
 * of its first line box and the trailing edge of its last — so a code span that
 * wraps still reads as one chip continued onto the next line rather than two.
 */
@Composable
private fun chatMarkdownExtendedSpans(): MarkdownExtendedSpans {
    val content = LocalContentColor.current
    return markdownExtendedSpans {
        remember(content) {
            ExtendedSpans(
                RoundedCornerSpanPainter(
                    cornerRadius = ChipCornerRadius,
                    // A hairline border is what actually stops a run of chips
                    // reading as one highlighted slab; it also lets the fill
                    // above stay light enough not to look like a selection.
                    stroke = RoundedCornerSpanPainter.Stroke(
                        content.copy(alpha = 0.24f),
                        ChipBorderWidth,
                    ),
                    // Never grow the rect: it already spans the full line box
                    // horizontally-padded by the renderer's own spaces.
                    padding = RoundedCornerSpanPainter.TextPaddingValues(
                        horizontal = 0.sp,
                        vertical = 0.sp,
                    ),
                    topMargin = ChipVerticalMargin,
                    bottomMargin = ChipVerticalMargin,
                ),
            )
        }
    }
}

/**
 * A heading scale sized for a bubble instead of a page — and the two styles
 * that have to carry a colour of their own.
 *
 * The library's `h1` is `displayLarge` — 57sp, more than three times the body
 * text and wider than the bubble on its own. A chat bubble has room for one
 * real heading level and then bold body text, so that is what it gets; `h3`
 * down to `h6` deliberately collapse to the same style rather than shrinking
 * below the surrounding paragraphs.
 *
 * Body text is left alone on purpose: the library's `text` and `paragraph`
 * both default to `bodyLarge`, which is exactly what a bare `Text()` resolves
 * to, so a one-line reply is typographically identical to the user's bubble.
 *
 * [inlineCode] is the one deliberate deviation from the library, which sizes it
 * to whatever the surrounding prose is. A monospace face is wider per character
 * than the body face, so a chip at full body size is noticeably fatter than the
 * words either side of it and a long identifier can push a line to wrap. Taking
 * the whole of `bodyMedium` (14sp, i.e. ~87% — what every serious renderer
 * does) narrows the chip without touching the line box: `toSpanStyle()` drops
 * `lineHeight`, so the run is smaller but the line is the same height and the
 * chip geometry in [chatMarkdownExtendedSpans] is unaffected. It is also
 * exactly the library's own default for *fenced* `code`, so the two now match.
 *
 * [textLink] is where the link colour lives now that `MarkdownColors` has no
 * foreground for it. A minimal `SpanStyle` rather than a whole `TextStyle`:
 * everything unset inherits from the paragraph, so only the three properties
 * that make a link a link are pinned.
 */
@Composable
private fun chatMarkdownTypography(): MarkdownTypography {
    val type = MaterialTheme.typography
    val boldBody = type.bodyLarge.copy(fontWeight = FontWeight.Bold)
    return markdownTypography(
        h1 = type.titleLarge.copy(fontWeight = FontWeight.Bold),
        h2 = type.titleMedium.copy(fontWeight = FontWeight.Bold),
        h3 = boldBody,
        h4 = boldBody,
        h5 = boldBody,
        h6 = boldBody,
        inlineCode = type.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        textLink = TextLinkStyles(
            // The only colour in the file not derived from the bubble: a link
            // has to be *identifiably* a link, and no `on*Container` role reads
            // as one. `primary` on `secondaryContainer` measures 4.98:1 in the
            // baseline light scheme and 5.45:1 in baseline dark, both clear of
            // the 4.5:1 AA floor -- and bold + underline mean it never leans on
            // colour alone anyway. Recheck both when the design supplies a
            // palette; this is the one value SuperinTheme cannot keep honest.
            style = SpanStyle(
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                textDecoration = TextDecoration.Underline,
            ),
        ),
    )
}

// --- Previews -------------------------------------------------------------
//
// These cover rendering, which the Robolectric UI tests do not assert on. They go
// through the real ChatBubble rather than MarkdownBubbleText so that the card
// colour, the selection wrapper and the padding are all part of what is being
// looked at — the failure modes here are contrast and spacing, and neither is
// visible without the bubble around them.

@Composable
private fun BubblePreview(vararg messages: ChatMessage) {
    SuperinTheme {
        Surface {
            // Mirrors ChatScreen's LazyColumn: 16.dp inset, 8.dp between bubbles.
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                messages.forEach { message ->
                    ChatBubble(
                        message = message,
                        entitledAppIds = emptySet(),
                        bundled = emptyMap(),
                        // Empty, honestly: this preview has no catalogue, so it
                        // exercises the card's "app unknown" path rather than
                        // faking one.
                        apps = emptyList(),
                        onOpen = {},
                    )
                }
            }
        }
    }
}

/**
 * The case that has to stay tight. The user bubble above it is the reference:
 * both should look identically padded.
 */
@Preview(name = "One-line reply", showBackground = true, widthDp = 360)
@Composable
private fun OneLineReplyPreview() = BubblePreview(
    ChatMessage("Nhắc tôi mua sữa chiều nay", fromUser = true),
    ChatMessage("Đã thêm vào danh sách của bạn.", fromUser = false),
)

/** Bold, a bullet list and inline code — the light Markdown the agent is asked for. */
@Preview(name = "Bold + bullets + inline code", showBackground = true, widthDp = 360)
@Composable
private fun RichReplyPreview() = BubblePreview(
    ChatMessage(
        """
        Đã thêm **Mua sữa** vào danh sách. Còn lại:

        - Mua sữa
        - Gọi cho mẹ
        - Trả sách thư viện

        Gõ `xong 1` để đánh dấu việc đầu tiên.
        """.trimIndent(),
        fromUser = false,
    ),
)

/**
 * The reply that exposed the chip defect on device: several inline-code spans
 * per sentence, inside bullets, wrapping across lines, in Vietnamese.
 *
 * What to look for, in order of how badly each failed before:
 *
 * 1. two chips on consecutive wrapped lines must show clear space between them
 *    — no grey staircase (`data class` -> `User(...)` in the second bullet, and
 *    `var` over `properties` in the first, are the two that fused);
 * 2. two chips a single space apart must read as two chips, not one slab
 *    (`val` / `var` in the first bullet);
 * 3. the bullet as a whole must read as prose with code in it, not as a
 *    selected region.
 */
@Preview(name = "Inline code, dense", showBackground = true, widthDp = 360)
@Composable
private fun DenseInlineCodePreview() = BubblePreview(
    ChatMessage(
        """
        Dưới đây là 3 mẹo Kotlin ngắn:

        - `val` **hơn** `var` — Ưu tiên `val` (bất biến) thay vì `var` để tránh
          bugs trạng thái. Gõ `properties` bằng `val` khi chỉ đọc.
        - `data class` **cho models** — Dùng `data class` cho POJO sẽ tự sinh
          `equals()`, `hashCode()`, `toString()`, và `copy()`. Ví dụ:
          `data class User(val id: Long, val name: String)`.
        - `let` / `also` **cho nullable** — Dùng `?.let { }` để thực thi code chỉ
          khi giá trị khác `null`, hoặc `also` cho side-effect:
          `config?.also { log(it) }`.
        """.trimIndent(),
        fromUser = false,
    ),
)

/**
 * A fenced block whose single line is far wider than the bubble. It must
 * scroll sideways, not wrap mid-token and not clip.
 */
@Preview(name = "Code fence, over-long line", showBackground = true, widthDp = 360)
@Composable
private fun CodeFencePreview() = BubblePreview(
    ChatMessage(
        """
        Đoạn này:

        ```kotlin
        val overdue = tasks.filter { it.dueAt < now && !it.done }.sortedBy { it.dueAt }.take(5)
        fun x() = 1
        ```

        Chạy thử nhé.
        """.trimIndent(),
        fromUser = false,
    ),
)

/**
 * Mid-stream. `message.text` grows one model round at a time, so the parser
 * regularly sees a `**` with no partner and a fence that never closes. Neither
 * may crash, and the unterminated fence must still render as a code panel
 * rather than leaking its backticks into the paragraph.
 */
@Preview(name = "Streaming: unterminated markup", showBackground = true, widthDp = 360)
@Composable
private fun StreamingPreview() = BubblePreview(
    ChatMessage("Đang xem lại danh sách. **Mua s", fromUser = false),
    ChatMessage("Thử đoạn này:\n\n```kotlin\nval x = listOf(1, 2, 3)", fromUser = false),
)

/**
 * The bubble ChatViewModel appends before the first `text` event arrives.
 * Correct output is an empty preview: no card, no padding, no blank line.
 */
@Preview(name = "Empty (pre-stream placeholder)", showBackground = true, widthDp = 360)
@Composable
private fun EmptyReplyPreview() = BubblePreview(
    ChatMessage("", fromUser = false),
)

/**
 * Everything the agent is asked *not* to emit, which it will emit anyway.
 * Nothing here should overflow the bubble or dwarf the body text.
 *
 * Rendered twice, because this is the one preview whose content exercises
 * every colour the file decides. The chips, the code panel, the divider and
 * the table fill are all derived from [LocalContentColor] and so follow the
 * bubble into a dark scheme on their own; the link does not — its `primary`
 * on `secondaryContainer` contrast is a fact about one scheme, and dark is the
 * scheme where it can go wrong. `uiMode` rather than `darkTheme = true` so
 * that what is under test is the same `isSystemInDarkTheme()` path the app
 * takes.
 */
@Preview(name = "Degradation: headings, quote, table, rule", showBackground = true, widthDp = 360)
@Preview(name = "Degradation, dark", showBackground = true, widthDp = 360, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun DegradationPreview() = BubblePreview(
    ChatMessage(
        """
        # Tiêu đề lớn
        ## Tiêu đề nhỏ hơn
        ### Tiêu đề cấp ba

        > Một câu trích dẫn dài vừa đủ để xuống dòng trong bong bóng chat.

        | Việc | Hạn | Trạng thái |
        | --- | --- | --- |
        | Mua sữa | Hôm nay | Chưa xong |

        ---

        Xem thêm tại [trang chủ](https://superin.app).
        """.trimIndent(),
        fromUser = false,
    ),
)

/**
 * The tool trace in all three states at once: a call still running, one that
 * succeeded with an elapsed time, and one that failed -- Task 7's addition to
 * [ChatBubble].
 */
@Preview(name = "Tool trace", showBackground = true, widthDp = 360)
@Preview(name = "Tool trace, dark", showBackground = true, widthDp = 360, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ToolTracePreview() = BubblePreview(
    ChatMessage(
        text = "Mình đã thêm **Mua sữa** vào danh sách.",
        fromUser = false,
        steps = listOf(
            ToolStep("todo_add", ok = true, elapsedMs = 120),
            ToolStep("todo_list", ok = false, elapsedMs = 40),
            ToolStep("todo_sync"),
        ),
    ),
)
