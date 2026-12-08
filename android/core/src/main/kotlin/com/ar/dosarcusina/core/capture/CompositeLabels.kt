package com.ar.dosarcusina.core.capture

/** Label tables for values printed in parts (`CompositeValue`), backed by `CaptureCatalog`. */
object CompositeLabels {
    enum class Key { VALUE, OTHER }

    val partWords: List<String> get() = CaptureCatalog.builtIn.partWords
    val otherFields: List<LabelWording> get() = CaptureCatalog.builtIn.otherCompositeFields
    val greenCardNumber: List<LabelWording> get() = CaptureCatalog.builtIn.greenCardNumberLabels

    fun table(forWordings: List<LabelWording>): List<Pair<Key, List<LabelWording>>> =
        listOf(
            Key.VALUE to forWordings,
            Key.OTHER to otherFields.filter { it !in forWordings },
        )

    fun tableForLabels(labels: List<String>): List<Pair<Key, List<LabelWording>>> =
        table(labels.map { LabelWording.Words(it) })

    fun policy(labels: List<String>, besides: List<String> = emptyList()): List<Pair<Key, List<LabelWording>>> =
        table(labels.map { LabelWording.Words(it) } + greenCardNumber) +
            listOf(Key.OTHER to besides.map { LabelWording.Words(it) })

    fun read(
        shape: CompositeValue,
        labels: List<Pair<Key, List<LabelWording>>>,
        text: CaptureText,
    ): CompositeValue.Found? = LabelledLayout(text, labels).composite(shape, Key.VALUE)
}
