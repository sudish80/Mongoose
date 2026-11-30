package dev.ollamobile.core.models

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Builds a minimal but valid GGUF header (metadata only). */
object TestGguf {

    fun bytes(
        name: String = "Test Model",
        arch: String = "llama",
        fileType: Long = 15, // Q4_K_M
        contextLength: Long = 4096,
        blockCount: Long = 32,
        embeddingLength: Long = 4096,
        headCount: Long = 32,
        withTemplate: Boolean = true,
    ): ByteArray {
        val entries = mutableListOf<Pair<String, Any>>()
        entries += "general.name" to name
        entries += "general.architecture" to arch
        entries += "general.file_type" to fileType
        entries += "$arch.context_length" to contextLength
        entries += "$arch.block_count" to blockCount
        entries += "$arch.embedding_length" to embeddingLength
        entries += "$arch.attention.head_count" to headCount
        if (withTemplate) {
            entries += "tokenizer.chat_template" to "{{ bos_token }}"
        }
        // also include an array value to exercise skipping
        entries += "test.dummy_array" to listOf(1L, 2L, 3L)

        var size = 4 + 4 + 8 + 8
        for ((k, v) in entries) {
            size += 8 + k.toByteArray().size // string key
            when (v) {
                is String -> size += 4 + 8 + v.toByteArray().size
                is Long -> size += 4 + 8
                is List<*> -> size += 4 + 8 + 4 + v.size * 8
            }
        }

        val buf = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x46554747) // GGUF
        buf.putInt(3) // version
        buf.putLong(0) // tensor_count
        buf.putLong(entries.size.toLong()) // metadata_kv_count

        fun putString(s: String) {
            val b = s.toByteArray()
            buf.putLong(b.size.toLong())
            buf.put(b)
        }

        for ((k, v) in entries) {
            putString(k)
            when (v) {
                is String -> {
                    buf.putInt(8) // T_STRING
                    putString(v)
                }
                is Long -> {
                    buf.putInt(10) // T_UINT64 (parse accepts any integer)
                    buf.putLong(v)
                }
                is List<*> -> {
                    buf.putInt(9) // T_ARRAY
                    buf.putLong(v.size.toLong())
                    buf.putInt(10) // element type u64
                    v.forEach { buf.putLong(it as Long) }
                }
            }
        }

        return buf.array()
    }
}
