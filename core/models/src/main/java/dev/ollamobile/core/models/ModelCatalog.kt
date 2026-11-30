package dev.ollamobile.core.models

/**
 * Curated catalog of small, phone-friendly GGUF models (0.5B–3B, Q4).
 *
 * SHA-256 digests are null until verified upstream; when present they are
 * enforced by the downloader. Sizes are approximate (the downloader uses the
 * server-provided content-length as the source of truth).
 */
data class CatalogEntry(
    /** Ollama-style id, e.g. "qwen2.5:0.5b-q4-k-m". */
    val name: String,
    val displayName: String,
    val url: String,
    val sizeBytesApprox: Long,
    val sha256: String? = null,
    val notes: String = "",
)

object ModelCatalog {

    val entries: List<CatalogEntry> = listOf(
        CatalogEntry(
            name = "qwen2.5:0.5b-q4-k-m",
            displayName = "Qwen 2.5 0.5B Instruct (Q4_K_M)",
            url = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            sizeBytesApprox = 397_000_000,
            notes = "Smallest recommended starter model (~0.5B).",
        ),
        CatalogEntry(
            name = "qwen2.5:1.5b-q4-k-m",
            displayName = "Qwen 2.5 1.5B Instruct (Q4_K_M)",
            url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            sizeBytesApprox = 987_000_000,
        ),
        CatalogEntry(
            name = "llama3.2:1b-q4-k-m",
            displayName = "Llama 3.2 1B Instruct (Q4_K_M)",
            url = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            sizeBytesApprox = 807_000_000,
        ),
        CatalogEntry(
            name = "gemma2:2b-q4-k-m",
            displayName = "Gemma 2 2B IT (Q4_K_M)",
            url = "https://huggingface.co/google/gemma-2-2b-it-GGUF/resolve/main/gemma-2-2b-it-Q4_K_M.gguf",
            sizeBytesApprox = 1_600_000_000,
        ),
        CatalogEntry(
            name = "smollm2:360m-q4-k-m",
            displayName = "SmolLM2 360M Instruct (Q4_K_M)",
            url = "https://huggingface.co/cognitivecomputations/SmolLM2-360M-Instruct-GGUF/resolve/main/SmolLM2-360M-Instruct-Q4_K_M.gguf",
            sizeBytesApprox = 250_000_000,
            notes = "Tiny model for very low-end devices.",
        ),
        CatalogEntry(
            name = "phi3.5:mini-q4-k-m",
            displayName = "Phi-3.5 mini Instruct (Q4_K_M)",
            url = "https://huggingface.co/microsoft/Phi-3.5-mini-instruct-GGUF/resolve/main/Phi-3.5-mini-instruct-q4_k_m.gguf",
            sizeBytesApprox = 2_300_000_000,
            notes = "3.8B — only on phones with at least 6 GB RAM.",
        ),
    )

    private val byName = entries.associateBy { it.name }

    /** Resolves a model id against the catalog. Also accepts a bare family name. */
    fun resolve(name: String): CatalogEntry? {
        byName[name]?.let { return it }
        val bare = if (':' in name) name.substringBefore(':') else name
        return entries.firstOrNull { it.name.substringBefore(':') == bare }
    }

    fun contains(name: String) = resolve(name) != null
}
