package dev.clavent.support

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.settings.PlainLine
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.searchAnchor

/** Opens the coffee page in the browser; paying happens there, the app never sees it. */
internal fun openCoffee(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Coffee.URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.coffee_no_browser, Toast.LENGTH_LONG).show()
    }
}

/** Settings → About → "Kahve ısmarla". */
@Composable
fun CoffeePage(app: ClaventApp) {
    val context = LocalContext.current
    val given by app.settings.coffeeGiven.collectAsState()
    CoffeeView(given, { openCoffee(context) }) { app.settings.setCoffeeGiven(true) }
}

@Composable
internal fun CoffeeView(
    given: Boolean,
    onOpen: () -> Unit,
    onGiven: () -> Unit,
) {
    val buy = stringResource(R.string.coffee_buy)
    Column {
        Cup(full = given, Modifier.padding(top = Space.md).size(72.dp))
        MoneyHeadline(stringResource(if (given) R.string.coffee_thanks else R.string.coffee_said))
        MoneyText(stringResource(R.string.coffee_free))
        CpButton(buy, onClick = onOpen, modifier = Modifier.padding(vertical = Space.md).searchAnchor(buy))
        if (!given) {
            var asking by rememberSaveable { mutableStateOf(false) }
            PlainLine(stringResource(R.string.coffee_given), stringResource(R.string.coffee_given_detail), last = true) { asking = true }
            if (asking) CoffeeCodeDialog(onGiven) { asking = false }
        }
    }
}

/** The weekly mention on an empty chat; every way out keeps it away for at least a week. */
@Composable
fun WeeklyCoffee(
    app: ClaventApp,
    emptyChat: Boolean,
    tourDone: Boolean,
) {
    val context = LocalContext.current
    val given by app.settings.coffeeGiven.collectAsState()
    val nextAt by app.settings.coffeeNextAt.collectAsState()
    val now = remember(nextAt, emptyChat) { System.currentTimeMillis() }
    LaunchedEffect(nextAt) { if (Coffee.needsStart(nextAt, now)) app.settings.setCoffeeNextAt(Coffee.nextFrom(now)) }
    if (!Coffee.show(given, nextAt, now, emptyChat, tourDone)) return
    val later = { app.settings.setCoffeeNextAt(Coffee.nextFrom(System.currentTimeMillis())) }
    CoffeeCard(
        onOpen = {
            later()
            openCoffee(context)
        },
        onGiven = { app.settings.setCoffeeGiven(true) },
        onLater = later,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CoffeeCard(
    onOpen: () -> Unit,
    onGiven: () -> Unit,
    onLater: () -> Unit,
) {
    val c = Cp.colors
    var asking by rememberSaveable { mutableStateOf(false) }
    if (asking) CoffeeCodeDialog(onGiven) { asking = false }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.xs).clip(Radius.lg)
            .background(c.bgModule).hairline(Radius.lg, c.border).padding(start = Space.md, end = Space.md, top = Space.md),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.Top) {
            Cup(full = false, Modifier.size(44.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(stringResource(R.string.coffee_said), style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
                Text(stringResource(R.string.coffee_card_body), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            MoneyGo(stringResource(R.string.coffee_buy), Modifier, onClick = onOpen)
            MoneyGo(stringResource(R.string.coffee_given), Modifier) { asking = true }
            MoneyGo(stringResource(R.string.coffee_later), Modifier, onClick = onLater)
        }
    }
}

/** Asks for the code of the thank-you message; a wrong one is said, and the user can try again. */
@Composable
internal fun CoffeeCodeDialog(
    onGiven: () -> Unit,
    onDismiss: () -> Unit,
) {
    var code by rememberSaveable { mutableStateOf("") }
    var wrong by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.coffee_code_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Text(stringResource(R.string.coffee_code_where))
                OutlinedTextField(
                    code,
                    {
                        code = it.take(CODE_MAX)
                        wrong = false
                    },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.coffee_code_label)) },
                    supportingText = if (wrong) ({ Text(stringResource(R.string.coffee_code_wrong)) }) else null,
                    isError = wrong,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (Coffee.accepts(code)) {
                        onDismiss()
                        onGiven()
                    } else {
                        wrong = true
                    }
                },
                enabled = code.isNotBlank(),
            ) { Text(stringResource(R.string.coffee_code_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

/** A cup with the two eyes of Clavent's face; full and steaming once somebody has bought one. */
@Composable
private fun Cup(
    full: Boolean,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    Canvas(modifier) {
        val u = size.minDimension / CUP_UNITS
        val line = Stroke(5f * u, cap = StrokeCap.Round)
        val body =
            Path().apply {
                addRoundRect(
                    RoundRect(
                        14f * u, 36f * u, 70f * u, 84f * u,
                        topLeftCornerRadius = CornerRadius(5f * u), topRightCornerRadius = CornerRadius(5f * u),
                        bottomRightCornerRadius = CornerRadius(22f * u), bottomLeftCornerRadius = CornerRadius(22f * u),
                    ),
                )
            }
        drawArc(c.accent, -80f, 160f, false, Offset(56f * u, 44f * u), Size(28f * u, 26f * u), style = line)
        drawPath(body, if (full) c.accent else c.bgBase)
        drawPath(body, c.accent, style = line)
        val eye = if (full) c.onAccent else c.accentText
        listOf(33f, 51f).forEach { x -> drawLine(eye, Offset(x * u, 54f * u), Offset(x * u, 63f * u), 5.5f * u, StrokeCap.Round) }
        if (full) {
            listOf(30f, 42f, 54f).forEach { x ->
                val steam =
                    Path().apply {
                        moveTo(x * u, 27f * u)
                        cubicTo((x - 6f) * u, 21f * u, (x + 6f) * u, 15f * u, x * u, 9f * u)
                    }
                drawPath(steam, c.accentText, style = Stroke(3.5f * u, cap = StrokeCap.Round))
            }
        }
    }
}

private const val CUP_UNITS = 96f
private const val CODE_MAX = 40
