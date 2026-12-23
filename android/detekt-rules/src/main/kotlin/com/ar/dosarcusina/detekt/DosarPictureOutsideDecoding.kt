package com.ar.dosarcusina.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression

/**
 * A picture becomes a bitmap only through `PictureDecoding` (app/media/PictureDecoding.kt), which
 * reads it at the size asked for, never whole when less is asked, turns it by the rotation mark the
 * camera wrote in it, and gives none instead of stopping the app when the phone runs out of memory, as
 * the iPhone reads every picture through `ImageScaling.decoded`. A call on `BitmapFactory` or
 * `ImageDecoder` anywhere else is refused, whatever it decodes.
 */
class DosarPictureOutsideDecoding(config: Config) : Rule(
    config,
    "Decode a picture only through PictureDecoding, which reads it upright at the size asked for.",
) {
    override fun visitDotQualifiedExpression(expression: KtDotQualifiedExpression) {
        super.visitDotQualifiedExpression(expression)
        if (expression.selectorExpression !is KtCallExpression) return
        val decoder = expression.receiverExpression.text.substringAfterLast('.')
        if (decoder !in DECODERS) return
        report(
            Finding(
                Entity.from(expression),
                "$decoder doesn't turn a photo by its rotation mark and stops the app when the phone runs out " +
                    "of memory: use PictureDecoding (upright, shown or jpeg, at the size the picture is used at).",
            ),
        )
    }

    private companion object {
        val DECODERS = setOf("BitmapFactory", "ImageDecoder")
    }
}
