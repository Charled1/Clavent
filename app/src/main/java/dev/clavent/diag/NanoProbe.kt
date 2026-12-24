package dev.clavent.diag

import android.os.SystemClock
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest

/**
 * Measures on-device Gemini Nano through AICore (ML Kit GenAI Prompt API): availability, model name, load time and
 * generation speed. Diagnostics only; AICore allows inference only while our app is in the foreground.
 */
object NanoProbe {
    private val model by lazy { Generation.getClient() }

    suspend fun status(): String =
        runCatching {
            val name = runCatching { model.getBaseModelName().toString() }.getOrElse { "?" }
            when (model.checkStatus()) {
                FeatureStatus.AVAILABLE -> "Hazır (model: $name)"
                FeatureStatus.DOWNLOADABLE -> "İndirilebilir: model telefonda değil"
                FeatureStatus.DOWNLOADING -> "İndiriliyor…"
                FeatureStatus.UNAVAILABLE -> "Bu telefonda kullanılamıyor (ya da AICore ayarları henüz gelmedi)"
                else -> "Bilinmeyen durum"
            }
        }.getOrElse { "Hata: ${it.message}" }

    /** Downloads the model; [onProgress] gets human-readable lines. */
    suspend fun download(onProgress: (String) -> Unit) {
        runCatching {
            model.download().collect { s ->
                when (s) {
                    is DownloadStatus.DownloadStarted -> onProgress("İndirme başladı")
                    is DownloadStatus.DownloadProgress -> onProgress("İndirilen: ${s.totalBytesDownloaded / 1_048_576} MB")
                    DownloadStatus.DownloadCompleted -> onProgress("İndirme tamamlandı")
                    is DownloadStatus.DownloadFailed -> onProgress("İndirme başarısız: ${s.e.message}")
                }
            }
        }.onFailure { onProgress("Hata: ${it.message}") }
    }

    /**
     * Warm-up time, then two prompts typical for the work we would hand to Nano (classify a notification, mask
     * secrets): time to first chunk and characters per second. Token counts are estimated (~4 chars per token).
     */
    suspend fun benchmark(onLine: (String) -> Unit) {
        runCatching {
            val t0 = SystemClock.elapsedRealtime()
            model.warmup()
            onLine("Belleğe yükleme: ${SystemClock.elapsedRealtime() - t0} ms")
            PROMPTS.forEach { (label, prompt) ->
                val start = SystemClock.elapsedRealtime()
                var first = -1L
                val out = StringBuilder()
                model.generateContentStream(generateContentRequest(TextPart(prompt)) { temperature = 0.1f }).collect { chunk ->
                    if (first < 0) first = SystemClock.elapsedRealtime() - start
                    out.append(chunk.candidates.firstOrNull()?.text.orEmpty())
                }
                val total = SystemClock.elapsedRealtime() - start
                val genMs = (total - first).coerceAtLeast(1)
                val tokens = out.length / 4
                onLine(
                    "$label: girdi ~${prompt.length / 4} token, ilk parça $first ms, toplam $total ms, " +
                        "~$tokens token çıktı (~${"%.1f".format(tokens * 1000.0 / genMs)} token/sn)\n  " +
                        "→ ${out.toString().trim().take(300)}",
                )
            }
        }.onFailure { onLine("Hata: ${it.javaClass.simpleName}: ${it.message}") }
    }

    private val PROMPTS =
        listOf(
            "Bildirim sınıflama" to
                """
                Aşağıdaki bildirimi sınıflandır. Sadece JSON yaz: {"onem": "yuksek|orta|dusuk", "tur": "mesaj|odeme|reklam|sistem|diger", "cevap_gerekli": true|false}
                Bildirim: WhatsApp — Büşra: Akşam 8'de buluşuyoruz değil mi? Bilet aldım, haber ver.
                """.trimIndent(),
            "Gizli bilgi maskeleme" to
                """
                Aşağıdaki metindeki IBAN, kart numarası, şifre ve telefon numaralarını [GİZLİ] ile değiştir, metnin geri kalanını aynen yaz.
                Metin: Selam, kira için TR00 0000 0000 0000 0000 0000 00 hesabına at. Wi-fi şifresi ornek123!, beni 0500 000 00 00'dan ara.
                """.trimIndent(),
        )
}
