package com.ar.dosarcusina.store.capture

import com.ar.dosarcusina.core.capture.CaptureNotice
import com.ar.dosarcusina.core.subscriptions.SubscriptionMatcher

/**
 * Advisory notices shown on the capture review screen, ordered by importance,
 * matching iOS `ReviewNotice`.
 */
sealed interface ReviewNotice {
    data object UnreadableScan : ReviewNotice
    data object LittleText : ReviewNotice
    data object ValueNeedsCheck : ReviewNotice
    data object MachineReadableZoneUnverified : ReviewNotice
    data object IdentityBackMissing : ReviewNotice
    data class PagesTruncated(val readPages: Int, val totalPages: Int) : ReviewNotice
    data object OnDeviceModelUnavailable : ReviewNotice
    data object CloudModelFailed : ReviewNotice
    data object ReadOnPhoneOnly : ReviewNotice
    data class DirectDebitPaused(val provider: String?) : ReviewNotice
    data class PlaceCheck(val check: SubscriptionMatcher.HouseCheck) : ReviewNotice

    val id: String
        get() = when (this) {
            UnreadableScan -> "unreadableScan"
            LittleText -> "littleText"
            ValueNeedsCheck -> "valueNeedsCheck"
            MachineReadableZoneUnverified -> "machineReadableZoneUnverified"
            IdentityBackMissing -> "identityBackMissing"
            is PagesTruncated -> "pagesTruncated"
            OnDeviceModelUnavailable -> "onDeviceModelUnavailable"
            CloudModelFailed -> "cloudModelFailed"
            ReadOnPhoneOnly -> "readOnPhoneOnly"
            is DirectDebitPaused -> "directDebitPaused"
            is PlaceCheck -> "placeCheck.${check.name}"
        }

    val importance: Int
        get() = when (this) {
            UnreadableScan -> PRIORITY_CRITICAL
            MachineReadableZoneUnverified -> PRIORITY_CRITICAL - 1
            ValueNeedsCheck -> PRIORITY_HIGH
            is PlaceCheck -> PRIORITY_HIGH - 1
            IdentityBackMissing -> PRIORITY_MEDIUM
            LittleText -> PRIORITY_MEDIUM - 1
            is PagesTruncated -> PRIORITY_LOW + 2
            is DirectDebitPaused -> PRIORITY_LOW + 1
            CloudModelFailed -> PRIORITY_LOW
            OnDeviceModelUnavailable -> PRIORITY_INFO + 1
            ReadOnPhoneOnly -> PRIORITY_INFO
        }

    companion object {
        private const val PRIORITY_CRITICAL = 100
        private const val PRIORITY_HIGH = 80
        private const val PRIORITY_MEDIUM = 60
        private const val PRIORITY_LOW = 40
        private const val PRIORITY_INFO = 20

        fun byImportance(notices: Iterable<ReviewNotice>): List<ReviewNotice> =
            notices.distinctBy { it.id }.sortedByDescending { it.importance }

        fun fromCapture(
            notices: List<CaptureNotice>,
            hasAnyValue: Boolean,
            placeCheck: SubscriptionMatcher.HouseCheck? = null,
            directDebitProvider: String? = null,
        ): List<ReviewNotice> {
            val out = mutableListOf<ReviewNotice>()
            for (notice in notices) {
                when (notice) {
                    CaptureNotice.LittleTextRecognized ->
                        out += if (!hasAnyValue) UnreadableScan else LittleText
                    CaptureNotice.MachineReadableZoneUnverified ->
                        out += MachineReadableZoneUnverified
                    CaptureNotice.ValueFailedCheck ->
                        out += ValueNeedsCheck
                    CaptureNotice.IdentityBackMissing ->
                        out += IdentityBackMissing
                    is CaptureNotice.PagesTruncated ->
                        out += PagesTruncated(notice.readPages, notice.totalPages)
                    is CaptureNotice.OnDeviceModelUnavailable ->
                        out += OnDeviceModelUnavailable
                    CaptureNotice.OnDeviceModelFailed ->
                        out += OnDeviceModelUnavailable
                    is CaptureNotice.CloudModelFailed ->
                        out += CloudModelFailed
                    CaptureNotice.ReadOnPhoneOnly ->
                        out += ReadOnPhoneOnly
                }
            }
            if (placeCheck != null) out += PlaceCheck(placeCheck)
            if (directDebitProvider != null) out += DirectDebitPaused(directDebitProvider)
            return byImportance(out)
        }
    }
}
