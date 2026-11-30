package dev.ollamobile.core.models

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

/**
 * Minimal GGUF header parser (mirrors the subset of Ollama's `fs/gguf`
 * behavior we need at import time). Only metadata key/value pairs are read —
 * tensor data is never touched.
 *
 * GGUF layout:
 *   magic (u32 "GGUF"), version (u32), tensor_count (u64),
 *   metadata_kv_count (u64), then key/value pairs.
 */
data class GgufMetadata(
    val name: String = "",
    val architecture: String = "",
    val fileType: Int? = null,
    val contextLength: Int? = null,
    val blockCount: Int? = null,
    val embeddingLength: Int? = null,
    val headCount: Int? = null,
    val hasChatTemplate: Boolean = false,
    val version: Int = 1,
) {
    val quantizationLabel: String
        get() = fileType?.let { quantizationName(it) } ?: "unknown"

    companion object {
        /** GGUF file_type -> friendly quantization name (same table as the native engine). */
        fun quantizationName(ftype: Int): String = when (ftype) {
            0 -> "F32"
            1 -> "F16"
            2 -> "Q4_0"
            3 -> "Q4_1"
            7 -> "Q8_0"
            8 -> "Q5_0"
            9 -> "Q5_1"
            10 -> "Q2_K"
            11 -> "Q3_K_S"
            12 -> "Q3_K_M"
            13 -> "Q3_K_L"
            14 -> "Q4_K_S"
            15 -> "Q4_K_M"
            16 -> "Q5_K_S"
            17 -> "Q5_K_M"
            18 -> "Q6_K"
            19 -> "IQ2_XXS"
            20 -> "IQ2_XS"
            21 -> "Q2_K_S"
            22 -> "IQ3_XS"
            23 -> "IQ3_XXS"
            24 -> "IQ1_S"
            25 -> "IQ4_NL"
            26 -> "IQ3_S"
            27 -> "IQ3_M"
            28 -> "IQ2_S"
            29 -> "IQ2_M"
            30 -> "IQ4_XS"
            31 -> "IQ1_M"
            32 -> "BF16"
            36 -> "TQ1_0"
            37 -> "TQ2_0"
            else -> "unknown($ftype)"
        }
    }
}

object GGUFParser {

    private const val MAGIC = 0x46554747 // "GGUF"
    private const val MAX_METADATA_BYTES = 4L * 1024 * 1024

    // GGUF value types
    private const val T_UINT8 = 0
    private const val T_INT8 = 1
    private const val T_UINT16 = 2
    private const val T_INT16 = 3
    private const val T_UINT32 = 4
    private const val T_INT32 = 5
    private const val T_FLOAT32 = 6
    private const val T_BOOL = 7
    private const val T_STRING = 8
    private const val T_ARRAY = 9
    private const val T_UINT64 = 10
    private const val T_INT64 = 11
    private const val T_FLOAT64 = 12

    class GgufParseException(message: String) : Exception(message)

    fun parse(input: InputStream): GgufMetadata {
        val din = DataInputStream(BufferedInputStream(input))
        var consumed = 0L

        fun count(n: Long) {
            consumed += n
            if (consumed > MAX_METADATA_BYTES) {
                throw GgufParseException("metadata exceeds safety limit")
            }
        }

        fun readString(): String {
            val len = din.readLong().also { count(8) }
            if (len < 0 || len > MAX_METADATA_BYTES) throw GgufParseException("bad string length")
            val bytes = ByteArray(len.toInt())
            din.readFully(bytes)
            count(len)
            return String(bytes, Charsets.UTF_8)
        }

        fun readArray() {
            val len = din.readLong().also { count(8) }
            val elemType = din.readInt().also { count(4) }
            if (len > 10_000_000) throw GgufParseException("array too large")
            repeat(len.toInt()) { readValue(elemType) }
        }

        fun readValue(type: Int): Any? = when (type) {
            T_UINT8 -> din.readUnsignedByte().also { count(1) }
            T_INT8 -> din.readByte().also { count(1) }
            T_UINT16 -> din.readUnsignedShort().also { count(2) }
            T_INT16 -> din.readShort().also { count(2) }
            T_UINT32 -> (din.readInt().toLong() and 0xFFFFFFFFL).also { count(4) }
            T_INT32 -> din.readInt().also { count(4) }
            T_FLOAT32 -> din.readFloat().also { count(4) }
            T_BOOL -> din.readBoolean().also { count(1) }
            T_STRING -> readString()
            T_ARRAY -> { readArray(); Unit }
            T_UINT64 -> din.readLong().also { count(8) }
            T_INT64 -> din.readLong().also { count(8) }
            T_FLOAT64 -> din.readDouble().also { count(8) }
            else -> throw GgufParseException("unknown GGUF value type $type")
        }

        val magic = din.readInt().also { count(4) }
        if (magic != MAGIC) {
            throw GgufParseException("not a GGUF file (bad magic)")
        }
        val version = din.readInt().also { count(4) }
        val tensorCount = din.readLong().also { count(8) }
        val kvCount = din.readLong().also { count(8) }
        if (tensorCount < 0 || kvCount < 0 || kvCount > 10_000_000) {
            throw GgufParseException("implausible GGUF counts")
        }

        var name = ""
        var architecture = ""
        var fileType: Int? = null
        var contextLength: Int? = null
        var blockCount: Int? = null
        var embeddingLength: Int? = null
        var headCount: Int? = null
        var hasChatTemplate = false

        var archKeyPrefix: String? = null

        repeat(kvCount.toInt()) {
            val key = readString()
            val type = din.readInt().also { count(4) }
            val value = readValue(type)

            when (key) {
                "general.name" -> if (value is String) name = value
                "general.architecture" -> {
                    if (value is String) {
                        architecture = value
                        archKeyPrefix = value
                    }
                }
                "general.file_type" -> fileType = (value as? Long)?.toInt() ?: (value as? Int)
                "tokenizer.chat_template" -> hasChatTemplate = value is String && value.isNotEmpty()
            }

            val prefix = archKeyPrefix
            if (prefix != null) {
                when (key) {
                    "$prefix.context_length" -> contextLength = (value as? Long)?.toInt() ?: (value as? Int)
                    "$prefix.block_count" -> blockCount = (value as? Long)?.toInt() ?: (value as? Int)
                    "$prefix.embedding_length" -> embeddingLength = (value as? Long)?.toInt() ?: (value as? Int)
                    "$prefix.attention.head_count" -> headCount = (value as? Long)?.toInt() ?: (value as? Int)
                }
            }
        }

        return GgufMetadata(
            name = name,
            architecture = architecture,
            fileType = fileType,
            contextLength = contextLength,
            blockCount = blockCount,
            embeddingLength = embeddingLength,
            headCount = headCount,
            hasChatTemplate = hasChatTemplate,
            version = version,
        )
    }

    /** Quick validity check: does the file start with the GGUF magic? */
    fun sniff(input: InputStream): Boolean {
        try {
            val din = DataInputStream(BufferedInputStream(input))
            return din.readInt() == MAGIC
        } catch (e: EOFException) {
            return false
        }
    }
}
