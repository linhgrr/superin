package com.superin.platform.sdk

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/**
 * A user-facing message as a string resource plus its format arguments.
 *
 * Not a `String`: the SDK has no business holding prose in one language. Not a
 * bare `@StringRes Int` either, because the fallback message carries the HTTP
 * status and a resource id alone cannot express an argument.
 */
data class UserMessage(@StringRes val res: Int, val args: List<Any> = emptyList())

@Composable
fun UserMessage.resolve(): String = stringResource(res, *args.toTypedArray())
