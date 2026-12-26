package dev.clavent.ui.theme

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The widest a page of text and rows grows; a phone held upright never reaches it. */
internal val READABLE_WIDTH = 640.dp

/** All of a phone's width; on a tablet or a phone on its side a column in the middle, so that a line stays easy to follow. */
internal fun Modifier.readable(): Modifier = fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = READABLE_WIDTH).fillMaxWidth()
