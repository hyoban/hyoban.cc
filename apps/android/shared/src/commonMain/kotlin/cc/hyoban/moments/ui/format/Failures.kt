package cc.hyoban.moments.ui.format

import cc.hyoban.moments.res.*
import cc.hyoban.moments.data.HttpException
import cc.hyoban.moments.data.api.NoTokenException
import kotlinx.serialization.SerializationException
import org.jetbrains.compose.resources.StringResource
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import cc.hyoban.moments.data.ai.BillAnswerException
import cc.hyoban.moments.data.ai.ChatAnswerException
import cc.hyoban.moments.data.ai.RideAnswerException

// Why something failed, in words a reader can act on rather than the exception's own,
// which is English and names requests and status codes.

/** What went wrong with [error], to follow "Couldn't …:" in a message. */
fun failureReason(error: Throwable): String = textOf(
    when (error) {
        is NoTokenException -> Res.string.reason_no_token
        is ChatAnswerException, is RideAnswerException -> Res.string.reason_no_answer
        is HttpException -> when (error.code) {
            401, 403 -> Res.string.reason_token
            404 -> Res.string.reason_not_found
            402 -> Res.string.reason_payment
            429 -> Res.string.reason_busy
            in 500..599 -> Res.string.reason_server
            else -> Res.string.reason_rejected
        }
        is SocketTimeoutException -> Res.string.reason_timeout
        is UnknownHostException, is ConnectException, is SSLException -> Res.string.reason_unreachable
        is SerializationException -> Res.string.reason_unreadable
        else -> Res.string.reason_unknown
    },
)

/** Why 自动记账's model couldn't fill the sheet, as the sheet says it: of the AI service, not the site. */
fun billFailure(error: Throwable): StringResource = when (error) {
    is BillAnswerException, is ChatAnswerException -> Res.string.payment_capture_unreadable
    is HttpException -> when (error.code) {
        401, 403 -> Res.string.payment_capture_key
        402 -> Res.string.payment_capture_credit
        404 -> Res.string.payment_capture_address
        429 -> Res.string.payment_capture_limited
        in 500..599 -> Res.string.payment_capture_server
        else -> Res.string.payment_capture_rejected
    }
    is SocketTimeoutException -> Res.string.payment_capture_timeout
    // What is left of the network's: no address, no connection, or one cut off midway.
    is IOException -> Res.string.payment_capture_unreachable
    else -> Res.string.payment_capture_failed
}
