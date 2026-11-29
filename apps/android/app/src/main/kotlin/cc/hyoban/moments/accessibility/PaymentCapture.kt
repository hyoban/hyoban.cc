package cc.hyoban.moments.accessibility

import org.jetbrains.compose.resources.StringResource
import cc.hyoban.moments.ledger.AutoBill
import cc.hyoban.moments.res.*

/** What a side-key press's 记账 says: at once, or once the model has read the page. */
internal enum class PaymentCapture(val message: StringResource) {
    READING(Res.string.payment_capture_reading),
    READING_ALREADY(Res.string.payment_capture_reading_already),
    DISCONNECTED(Res.string.payment_capture_disconnected),
    BUSY(Res.string.payment_capture_busy),
    LOCKED(Res.string.payment_capture_locked),
    NOT_FOUND(Res.string.payment_capture_not_found),
    NOT_PAID(Res.string.payment_capture_not_paid),
    ALREADY_SAVED(Res.string.payment_capture_already_saved),
    NOT_SET_UP(Res.string.payment_capture_not_set_up),
    FAILED(Res.string.payment_capture_failed);

    companion object {
        /** The toast after the model answered; none when the form opened with what it read. */
        fun of(outcome: AutoBill.Outcome): PaymentCapture? = when (outcome) {
            AutoBill.Outcome.OPENED -> null
            AutoBill.Outcome.NOT_PAID -> NOT_PAID
            AutoBill.Outcome.ALREADY_SAVED -> ALREADY_SAVED
            AutoBill.Outcome.NOT_SET_UP -> NOT_SET_UP
            AutoBill.Outcome.FAILED -> FAILED
        }
    }
}

/** What a side-key press found in front: the app, and whether it is WeChat or Alipay, whose pages 记账 reads. */
internal data class SideKeyFront(val packageName: String?, val paymentPage: Boolean)
