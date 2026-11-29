package cc.hyoban.moments.ledger

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import cc.hyoban.moments.MainActivity
import cc.hyoban.moments.MomentsApplication
import cc.hyoban.moments.data.ai.BillAssistant
import cc.hyoban.moments.data.ai.BillReading
import cc.hyoban.moments.plugins.ledger

/**
 * 自动记账: the page the side key read, given to the owner's model, and the bill's form opened
 * with what it made of it. Nothing is written until the form is saved.
 */
object AutoBill {
    private const val TAG = "AutoBill"

    /** What became of a page read. */
    enum class Outcome { OPENED, NOT_PAID, ALREADY_SAVED, NOT_SET_UP, FAILED }

    /** The channels the notifications of 自动记账 used to come in, before it asked the model instead. */
    private val RETIRED_CHANNELS = listOf("ledger-payments-alert", "ledger-payments")

    /**
     * Asks the model about [words], [app]'s page, and opens the bill's form with what it read;
     * when the model isn't set up or fails, the form opens at [seenAt] for the owner to fill.
     */
    suspend fun read(context: Context, app: PaymentApp, words: List<String>, seenAt: Long): Outcome {
        val container = (context.applicationContext as MomentsApplication).container
        val settings = container.settings
        val ledger = container.ledger.ledger.value
        if (!settings.aiReady) {
            openForm(context, Payment(app, 0, time = seenAt), seenAt)
            return Outcome.NOT_SET_UP
        }
        val reading = try {
            BillAssistant(settings.aiUrl.value, settings.aiKey.value, settings.aiModel.value)
                .read(app, words, ledger, settings.billNotes.value)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            // What failed, and nothing of the page.
            Log.w(TAG, "payment page not read: ${error.javaClass.simpleName}")
            openForm(context, Payment(app, 0, time = seenAt), seenAt)
            return Outcome.FAILED
        }
        val payment = when (reading) {
            BillReading.NotPaid -> {
                Log.i(TAG, "page read, not a payment")
                return Outcome.NOT_PAID
            }
            is BillReading.Paid -> reading.payment
        }
        val time = payment.time ?: seenAt
        if (ledger.hasPayment(payment, time)) {
            Log.i(TAG, "payment read, already in the ledger")
            return Outcome.ALREADY_SAVED
        }
        openForm(context, payment, time)
        Log.i(TAG, "payment read, opened for confirmation")
        return Outcome.OPENED
    }

    /** Removes the notification channels 自动记账 no longer posts in. */
    fun retireChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        RETIRED_CHANNELS.forEach(manager::deleteNotificationChannel)
    }

    private fun openForm(context: Context, payment: Payment, time: Long) {
        context.startActivity(Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(paymentLink(payment, time))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    private fun paymentLink(payment: Payment, time: Long): Uri = Uri.Builder().scheme("moments").authority("payment")
        .appendQueryParameter("time", time.toString())
        .apply {
            if (payment.amount > 0) appendQueryParameter("amount", payment.amount.toString())
            payment.note?.let { appendQueryParameter("note", it) }
            payment.account?.let { appendQueryParameter("account", it) }
            payment.category?.let { appendQueryParameter("category", it) }
        }.build()
}
