package cc.hyoban.moments.ui.picker

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.ui.components.DialogPane

/**
 * 选照片 (39) over the page that asked: the gallery and the paired camera in one, and, when the
 * gallery may not be read, the system's documents picker, which keeps where a photo or video was
 * taken. It stays here while the documents picker is open, so its answer has somewhere to come back to.
 */
@Composable
fun PhonePhotoPicker(container: AppContainer, limit: Int, onDismiss: () -> Unit, onPicked: (List<Uri>) -> Unit) {
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked -> onPicked(picked) }
    var browsing by remember { mutableStateOf(true) }
    if (browsing) Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        DialogPane {
            PhotoPickerScreen(
                container,
                limit = limit,
                onClose = onDismiss,
                onFallback = {
                    browsing = false
                    documents.launch(arrayOf("image/*", "video/*"))
                },
            ) { added -> onPicked(added) }
        }
    }
}
