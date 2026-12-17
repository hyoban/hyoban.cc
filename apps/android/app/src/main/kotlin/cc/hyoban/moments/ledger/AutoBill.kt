package cc.hyoban.moments.ledger

import cc.hyoban.moments.container
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import cc.hyoban.moments.MainActivity
import cc.hyoban.moments.core.rethrowIfCancellation
import cc.hyoban.moments.data.HttpException
import cc.hyoban.moments.data.ai.BillAssistant
import cc.hyoban.moments.data.ai.BillReading
import cc.hyoban.moments.plugins.ledger
import cc.hyoban.moments.ui.format.billFailure
import cc.hyoban.moments.ui.ledger.BillDraft
import cc.hyoban.moments.ui.ledger.parseAmount
import org.jetbrains.compose.resources.StringResource
import java.time.OffsetDateTime

/**
 * 自动记账: the page the side key read, in any app, given to the owner's model, for the sheet over
 * it (21 浮窗记一笔) to fill. Nothing is written until the sheet or the form is saved.
 */
object AutoBill {
    private const val TAG = "AutoBill"

    /** What the model made of a page read. */
    sealed interface Outcome {
        /** [existing] is the bill the ledger may already have for it, for the sheet to offer updating. */
        data class Paid(val payment: Payment, val existing: Txn?) : Outcome
        data object NotPaid : Outcome
        data object NotSetUp : Outcome
        /** [reason] is what the sheet says went wrong. */
        data class Failed(val reason: StringResource) : Outcome
    }

    /** The channels the notifications of 自动记账 used to come in, before it asked the model instead. */
    private val RETIRED_CHANNELS = listOf("ledger-payments-alert", "ledger-payments")

    /** Asks the model about [words], the page of the app called [app], read at [seenAt]. */
    suspend fun read(context: Context, app: String, words: List<String>, seenAt: Long): Outcome {
        val container = context.applicationContext.container
        val settings = container.settings
        if (!settings.aiReady) return Outcome.NotSetUp
        val ledger = container.ledger.ledger.value
        val reading = try {
            BillAssistant(settings.aiUrl.value, settings.aiKey.value, settings.billModel.value.ifBlank { settings.aiModel.value })
                .read(app, words, ledger, settings.billNotes.value) { usage ->
                    // How long it took and whether the model thought, never what it read.
                    Log.i(TAG, "model answered in ${usage.millis} ms: ${usage.promptTokens} prompt, ${usage.completionTokens} completion, " +
                        "${usage.reasoningTokens} reasoning tokens, ${usage.reasoningChars} reasoning chars, asked not to think: ${usage.thinkingOff}")
                }
        } catch (error: Exception) {
            error.rethrowIfCancellation()
            // What failed, and nothing of the page.
            val status = (error as? HttpException)?.let { " ${it.code}" }.orEmpty()
            Log.w(TAG, "payment page not read: ${error.javaClass.simpleName}$status")
            return Outcome.Failed(billFailure(error))
        }
        return when (reading) {
            BillReading.NotPaid -> Outcome.NotPaid.also { Log.i(TAG, "page read, not a payment") }
            is BillReading.Paid -> {
                val payment = reading.payment
                val existing = ledger.paymentLike(payment, payment.time ?: seenAt)
                Log.i(TAG, if (existing != null) "payment read, maybe in the ledger already" else "payment read")
                Outcome.Paid(payment, existing)
            }
        }
    }

    /** Removes the notification channels 自动记账 no longer posts in. */
    fun retireChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        RETIRED_CHANNELS.forEach(manager::deleteNotificationChannel)
    }

    /** 更多: the whole 记一笔 in Here, with what the sheet held. */
    fun openForm(context: Context, draft: BillDraft) {
        val time = runCatching { OffsetDateTime.parse(draft.time).toInstant().toEpochMilli() }.getOrElse { System.currentTimeMillis() }
        val link = Uri.Builder().scheme("moments").authority("payment")
            .appendQueryParameter("time", time.toString())
            .apply {
                parseAmount(draft.amount)?.takeIf { it > 0 }?.let { appendQueryParameter("amount", it.toString()) }
                draft.note.trim().takeIf { it.isNotEmpty() }?.let { appendQueryParameter("note", it) }
                draft.account?.let { appendQueryParameter("account", it) }
                draft.category?.let { appendQueryParameter("category", it) }
                draft.end?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }?.let { appendQueryParameter("end", it.toString()) }
            }.build()
        context.startActivity(Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(link)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
}
