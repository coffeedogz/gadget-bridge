package nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.services

import android.content.Context
import dev.ffmpegkit.whisper.Whisper
import dev.ffmpegkit.whisper.WhisperConfig
import dev.ffmpegkit.whisper.WhisperModel
import dev.ffmpegkit.whisper.WhisperResult
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.util.Locale
import kotlin.math.min

/**
 * Small blocking bridge around the suspend-based whisper-android API.
 * All calls must happen on the same background thread.
 */
class WhisperEngine(private val context: Context, private val modelPath: String) {
    private var model: WhisperModel? = null

    data class TokenConfidence(val text: String, val probability: Float, val id: Int)

    data class ConfidenceResult(
        val text: String,
        val annotatedText: String,
        val tokens: List<TokenConfidence>,
        val processingTimeMs: Long
    )

    private data class Word(val text: String, val probability: Float)

    fun load() {
        model = runBlocking { Whisper.loadModel(context, modelPath) }
    }

    fun isLoaded(): Boolean = model?.isValid == true

    fun transcribe(audioPath: String, language: String): WhisperResult {
        val current = model ?: error("Whisper model is not loaded")
        return runBlocking {
            Whisper.transcribe(
                current,
                audioPath,
                WhisperConfig(language = language, threads = 4)
            )
        }
    }

    /**
     * Runs whisper.cpp with the same model but asks the native side for the
     * probability of every emitted token. The probabilities are grouped into
     * words so the caller can annotate uncertain words.
     */
    fun transcribePcmWithConfidence(
        pcm: ByteArray,
        language: String,
        annotateAll: Boolean = true,
        highConfidence: Float = 0.85f,
        beamSize: Int = 1,
        initialPrompt: String = ""
    ): ConfidenceResult {
        val current = model ?: error("Whisper model is not loaded")
        val samples = ShortArray(pcm.size / 2)
        var byteIndex = 0
        for (i in samples.indices) {
            val lo = pcm[byteIndex].toInt() and 0xff
            val hi = pcm[byteIndex + 1].toInt() and 0xff
            samples[i] = ((hi shl 8) or lo).toShort()
            byteIndex += 2
        }

        val handle = nativeHandle(current)
        val started = System.currentTimeMillis()
        val json = nativeTranscribeConfidence(handle, samples, language, 4, beamSize, initialPrompt)
        val elapsed = System.currentTimeMillis() - started
        val root = JSONObject(json)
        if (root.has("error")) {
            error(root.optString("error", "native transcription failed"))
        }

        val text = root.optString("text", "").trim()
        val tokensArray = root.optJSONArray("tokens")
        val tokens = ArrayList<TokenConfidence>()
        if (tokensArray != null) {
            for (i in 0 until tokensArray.length()) {
                val token = tokensArray.optJSONObject(i) ?: continue
                val tokenText = token.optString("text", "")
                if (tokenText.isEmpty()) continue
                if ((tokenText.startsWith("<|") && tokenText.endsWith("|>")) ||
                    (tokenText.startsWith("[_") && tokenText.endsWith("]"))) continue
                val probability = token.optDouble("p", 0.0).toFloat().coerceIn(0f, 1f)
                val id = token.optInt("id", 0)
                tokens.add(TokenConfidence(tokenText, probability, id))
            }
        }

        val annotated = buildAnnotatedText(tokens, annotateAll, highConfidence)
        return ConfidenceResult(
            text = text,
            annotatedText = annotated.ifEmpty { text },
            tokens = tokens,
            processingTimeMs = elapsed
        )
    }

    private fun nativeHandle(model: WhisperModel): Long {
        val method = model.javaClass.getDeclaredMethod("getNativeHandle\$library_release")
        method.isAccessible = true
        return (method.invoke(model) as Number).toLong()
    }

    private fun buildAnnotatedText(
        tokens: List<TokenConfidence>,
        annotateAll: Boolean,
        highConfidence: Float
    ): String {
        val words = ArrayList<Word>()
        val current = StringBuilder()
        var currentProbability = 1f

        fun flush() {
            if (current.isNotEmpty()) {
                words.add(Word(current.toString(), currentProbability))
                current.setLength(0)
                currentProbability = 1f
            }
        }

        for (token in tokens) {
            val raw = token.text.replace('\n', ' ').replace('\r', ' ')
            if (raw.isEmpty()) continue
            val startsWord = raw.first().isWhitespace()
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            if (startsWord) {
                flush()
                current.append(trimmed)
                currentProbability = token.probability
            } else {
                current.append(trimmed)
                currentProbability = min(currentProbability, token.probability)
            }
        }
        flush()

        if (words.isEmpty()) return ""
        return words.joinToString(" ") { word ->
            if (!annotateAll && word.probability >= highConfidence) {
                word.text
            } else {
                String.format(Locale.US, "(%s:%.2f)", word.text, word.probability)
            }
        }
    }

    fun release() {
        model?.let { Whisper.releaseModel(it) }
        model = null
    }

    private external fun nativeTranscribeConfidence(
        handle: Long,
        pcm: ShortArray,
        language: String,
        threads: Int,
        beamSize: Int,
        initialPrompt: String
    ): String

    companion object {
        init {
            System.loadLibrary("whisper_probs")
        }
    }
}
