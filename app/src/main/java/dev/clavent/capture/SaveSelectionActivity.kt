package dev.clavent.capture

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.checklist.Checklist
import dev.clavent.memory.MemoryKind
import dev.clavent.memory.MemoryProvenance
import dev.clavent.memory.MemorySaveResult
import dev.clavent.quick.QuickChatActivity
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Save to Clavent" (D.15) from the text selection menu or the share sheet: the user picks where the text goes —
 * memory, a list, or a question in the quick chat. Nothing is saved until a button is pressed; the text itself is
 * never logged (the audit line names only the target).
 */
class SaveSelectionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ClaventApp
        val incoming =
            intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (incoming.isNullOrBlank()) {
            finish()
            return
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            val theme by app.settings.theme.collectAsState()
            ClaventTheme(theme) {
                var text by rememberSaveable { mutableStateOf(incoming) }
                var problem by remember { mutableStateOf<String?>(null) }
                var lists by remember { mutableStateOf<List<Checklist>?>(null) }
                val scope = rememberCoroutineScope()

                fun done(message: String) {
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                    finish()
                }

                fun saveMemory() =
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { app.userMemory.save(MemoryKind.FACT, text, provenance = MemoryProvenance.USER) }
                        when (r) {
                            is MemorySaveResult.Saved -> {
                                app.audit.write("capture: selection saved to memory")
                                done(getString(R.string.capture_saved_memory))
                            }
                            is MemorySaveResult.Rejected -> problem = getString(Capture.memoryProblem(r.reason))
                        }
                    }

                fun openLists() =
                    scope.launch {
                        val all = withContext(Dispatchers.IO) { runCatching { app.checklists.all() }.getOrNull() }
                        if (all == null) problem = getString(R.string.capture_err_list) else lists = all
                    }

                fun addTo(target: Checklist?) =
                    scope.launch {
                        val lines = Capture.toChecklistLines(text)
                        if (lines.isEmpty()) {
                            problem = getString(R.string.capture_err_empty)
                            return@launch
                        }
                        val saved =
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    if (target == null) {
                                        app.checklists.upsert(Capture.newListTitle(lines), Capture.appendToList("", lines), source = SOURCE)
                                    } else {
                                        app.checklists.upsert(
                                            target.title,
                                            Capture.appendToList(target.content, lines),
                                            existingId = target.id,
                                            source = SOURCE,
                                            expectedUpdatedAt = target.updatedAt,
                                        )
                                    }
                                }.getOrNull()
                            }
                        if (saved == null) {
                            problem = getString(R.string.capture_err_list)
                        } else {
                            app.audit.write("capture: selection saved to list")
                            done(getString(R.string.capture_saved_list, saved.title))
                        }
                    }

                fun ask() {
                    startActivity(
                        Intent(this, QuickChatActivity::class.java)
                            .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    finish()
                }

                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))
                        .clickable(remember { MutableInteractionSource() }, null) { finish() },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Surface(
                        Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) {}
                            .imePadding().navigationBarsPadding(),
                        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                        tonalElevation = 6.dp,
                    ) {
                        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            Text(stringResource(R.string.capture_title), style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(
                                text,
                                {
                                    text = it
                                    problem = null
                                },
                                Modifier.fillMaxWidth().heightIn(max = 220.dp),
                                maxLines = 8,
                            )
                            problem?.let { Text(it, color = Cp.colors.error, style = MaterialTheme.typography.bodySmall) }
                            val picking = lists
                            if (picking == null) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                                    CpButton(stringResource(R.string.capture_memory), ::saveMemory, Modifier.weight(1f))
                                    CpButton(stringResource(R.string.capture_list), ::openLists, Modifier.weight(1f), primary = false)
                                }
                                CpButton(stringResource(R.string.capture_ask), ::ask, Modifier.fillMaxWidth(), primary = false)
                            } else {
                                Column(
                                    Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(Space.xs),
                                ) {
                                    CpButton(stringResource(R.string.capture_new_list), { addTo(null) }, Modifier.fillMaxWidth())
                                    picking.forEach { l ->
                                        CpButton(l.title, { addTo(l) }, Modifier.fillMaxWidth(), primary = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val SOURCE = "share"
    }
}
