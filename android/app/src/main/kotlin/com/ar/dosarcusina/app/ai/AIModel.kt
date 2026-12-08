package com.ar.dosarcusina.app.ai

/** A model a provider offers to a key, for the model picker in Settings. */
data class AIModel(
    val id: String,
    val displayName: String? = null,
    val createdEpochSeconds: Long? = null,
) {
    companion object {
        /**
         * Words in a model's id that mean it can't read a page: speech, embeddings,
         * moderation, and image, video or music generation. One list for every provider.
         */
        private val NOT_FOR_READING = listOf(
            "embed", "tts", "whisper", "transcribe", "audio", "speech", "realtime", "moderation",
            "dall-e", "imagen", "veo", "lyria", "image-generation", "aqa", "search",
        )

        /** The models that can read a document, newest first, then by name; each once. */
        fun forReading(models: List<AIModel>): List<AIModel> {
            val seen = HashSet<String>()
            return models
                .filter { model ->
                    val lowered = model.id.lowercase()
                    NOT_FOR_READING.none { lowered.contains(it) } && seen.add(model.id)
                }
                .sortedWith(
                    Comparator { lhs, rhs ->
                        val leftCreated = lhs.createdEpochSeconds
                        val rightCreated = rhs.createdEpochSeconds
                        when {
                            leftCreated != null && rightCreated != null && leftCreated != rightCreated ->
                                rightCreated.compareTo(leftCreated)
                            leftCreated != null && rightCreated == null -> -1
                            leftCreated == null && rightCreated != null -> 1
                            else -> rhs.id.compareTo(lhs.id, ignoreCase = true)
                        }
                    },
                )
        }
    }
}
