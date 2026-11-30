package dev.ollamobile.core.api

import dev.ollamobile.core.engine.EngineLoadParams
import dev.ollamobile.core.engine.SamplingParams
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Converts Ollama `options` maps and `keep_alive` values into domain types.
 * Unknown option keys are ignored (matching Ollama's warning-not-error
 * behavior), malformed known keys produce [ApiValidationException].
 */
object OptionsParser {

    fun toSampling(options: Map<String, JsonElement>): SamplingParams {
        var temp = 0.8f
        var topK = 40
        var topP = 0.9f
        var minP = 0.05f
        var repeatPenalty = 1.0f
        var presence = 0.0f
        var frequency = 0.0f
        var repeatLastN = 64
        var seed = 0L
        var numPredict = -1
        val stop = mutableListOf<String>()

        for ((key, value) in options) {
            val p = value as? JsonPrimitive
            when (key) {
                "temperature" -> temp = p?.floatOrNull() ?: fail(key, "float")
                "top_k" -> topK = p?.intOrNull() ?: fail(key, "integer")
                "top_p" -> topP = p?.floatOrNull() ?: fail(key, "float")
                "min_p" -> minP = p?.floatOrNull() ?: fail(key, "float")
                "repeat_penalty" -> repeatPenalty = p?.floatOrNull() ?: fail(key, "float")
                "presence_penalty" -> presence = p?.floatOrNull() ?: fail(key, "float")
                "frequency_penalty" -> frequency = p?.floatOrNull() ?: fail(key, "float")
                "repeat_last_n" -> repeatLastN = p?.intOrNull() ?: fail(key, "integer")
                "seed" -> seed = p?.longOrNull() ?: fail(key, "integer")
                "num_predict" -> numPredict = p?.intOrNull() ?: fail(key, "integer")
                "stop" -> {
                    when (value) {
                        is JsonPrimitive -> stop += value.content
                        is JsonArray -> value.forEach {
                            stop += (it as? JsonPrimitive)?.content ?: fail("stop", "array of strings")
                        }
                        else -> fail("stop", "array of strings")
                    }
                }
                // runner-ish options are handled in toLoadParams; others ignored
            }
        }

        return SamplingParams(
            temperature = temp,
            topK = topK,
            topP = topP,
            minP = minP,
            repeatPenalty = repeatPenalty,
            presencePenalty = presence,
            frequencyPenalty = frequency,
            repeatLastN = repeatLastN,
            seed = seed,
            numPredict = numPredict,
            stop = stop,
        )
    }

    fun toLoadParams(options: Map<String, JsonElement>): EngineLoadParams {
        var ctx = 2048
        var batch = 512
        var threads = 0
        var useMmap = true
        for ((key, value) in options) {
            val p = value as? JsonPrimitive
            when (key) {
                "num_ctx" -> ctx = p?.intOrNull() ?: fail(key, "integer")
                "num_batch" -> batch = p?.intOrNull() ?: fail(key, "integer")
                "num_thread" -> threads = p?.intOrNull() ?: fail(key, "integer")
                "use_mmap" -> useMmap = p?.booleanOrNull() ?: fail(key, "boolean")
            }
        }
        return EngineLoadParams(
            contextLength = ctx,
            batchSize = batch,
            threads = threads,
            useMmap = useMmap,
        )
    }

    /**
     * Parses Ollama keep_alive: a number (seconds, float), a Go duration
     * string, or "-1" (= keep forever). Returns milliseconds; null = default
     * (runtime), -1 = forever.
     */
    fun keepAliveMs(raw: String?): Long? {
        if (raw == null) return null
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        // numeric seconds
        trimmed.toDoubleOrNull()?.let { seconds ->
            return if (seconds < 0) -1L else (seconds * 1000).toLong()
        }

        val m = Regex("^([0-9]+(?:\\.[0-9]+)?)(ms|s|m|h|d)$").matchEntire(trimmed)
            ?: throw ApiValidationException("invalid keep_alive: '$raw'")
        val amount = m.groupValues[1].toDouble()
        val unit = m.groupValues[2]
        val multiplier = when (unit) {
            "ms" -> 1.0
            "s" -> 1000.0
            "m" -> 60_000.0
            "h" -> 3_600_000.0
            "d" -> 86_400_000.0
            else -> 0.0
        }
        return (amount * multiplier).toLong()
    }

    private fun fail(key: String, expected: String): Nothing =
        throw ApiValidationException("option '$key' must be a $expected")
}

class ApiValidationException(message: String) : Exception(message)
