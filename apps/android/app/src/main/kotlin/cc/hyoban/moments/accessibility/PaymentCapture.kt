package cc.hyoban.moments.accessibility

import org.jetbrains.compose.resources.StringResource
import cc.hyoban.moments.res.*

/** What a side-key press's 记账 says: at once, or when the model finds no payment. */
internal enum class PaymentCapture(val message: StringResource) {
    /** The sheet is up and the model reading; nothing to toast. */
    READING(Res.string.payment_capture_reading),
    SHEET_OPEN(Res.string.payment_capture_sheet_open),
    DISCONNECTED(Res.string.payment_capture_disconnected),
    BUSY(Res.string.payment_capture_busy),
    LOCKED(Res.string.payment_capture_locked),
    NOT_FOUND(Res.string.payment_capture_not_found),
    NOT_PAID(Res.string.payment_capture_not_paid),
}

/** What a side-key press found in front: the app, and whether it is WeChat or Alipay, whose pages 记账 reads. */
internal data class SideKeyFront(val packageName: String?, val paymentPage: Boolean)
