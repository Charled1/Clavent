package dev.clavent.ui.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign

/**
 * P0-12: what a data section shows — still Loading, loaded Content, legitimately Empty, or Error (with a retry).
 * "Still reading" and "nothing there" are different states and must not look the same.
 */
sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>

    data class Content<T>(val value: T) : UiState<T>

    data object Empty : UiState<Nothing>

    data class Error(val cause: Throwable? = null) : UiState<Nothing>

    companion object {
        /** Null (not read yet) is Loading; anything else is Content. */
        fun <T> ofNullable(value: T?): UiState<T> = if (value == null) Loading else Content(value)

        fun <T> contentOrEmpty(
            value: T,
            isEmpty: (T) -> Boolean,
        ): UiState<T> = if (isEmpty(value)) Empty else Content(value)

        /** Success is Content (or Empty when [isEmpty]); failure is Error carrying its cause. */
        fun <T> fromResult(
            result: Result<T>,
            isEmpty: (T) -> Boolean = { false },
        ): UiState<T> = result.fold(onSuccess = { contentOrEmpty(it, isEmpty) }, onFailure = { Error(it) })
    }
}

/** Plain progress while a section reads its data; shown instead of a silent blank. */
@Composable
fun loadingBlock(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = Space.xl), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

/** "Nothing there" — deliberately different from Loading and from Error. */
@Composable
fun emptyState(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier.fillMaxWidth().padding(vertical = Space.xl, horizontal = Space.md),
        style = MaterialTheme.typography.bodyMedium,
        color = Cp.colors.labelSecondary,
        textAlign = TextAlign.Center,
    )
}

/** A failed read with a way back: [onRetry] re-runs the read that failed. */
@Composable
fun errorState(
    text: String,
    onRetry: () -> Unit,
    retryText: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = Space.xl, horizontal = Space.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = Cp.colors.labelSecondary,
            textAlign = TextAlign.Center,
        )
        TextButton(onRetry) { Text(retryText) }
    }
}
