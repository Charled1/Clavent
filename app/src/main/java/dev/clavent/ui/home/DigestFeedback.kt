package dev.clavent.ui.home

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.Space

/** Local votes keyed by date and slot. No digest body or user data goes into preferences. */
@Composable
internal fun DigestFeedback(key: String) {
    val context = LocalContext.current
    val votes = remember(context) { context.getSharedPreferences("digest-feedback", Context.MODE_PRIVATE) }
    var selected by remember(key) { mutableIntStateOf(votes.getInt(key, 0)) }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        for ((vote, label) in listOf(1 to R.string.digest_helpful, -1 to R.string.digest_unhelpful)) {
            CpFilterChip(
                selected = vote == selected,
                onClick = {
                    selected = if (vote == selected) 0 else vote
                    votes.edit().putInt(key, selected).apply()
                },
                label = stringResource(label),
            )
        }
    }
}
