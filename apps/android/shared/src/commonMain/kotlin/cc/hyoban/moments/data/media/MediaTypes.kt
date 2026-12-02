package cc.hyoban.moments.data.media

/** The media type of a photo or video file by its [extension], as the API, the NAS and the Mac name it; null for one none of them takes. */
fun mediaTypeOf(extension: String): String? = when (extension.lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "heic" -> "image/heic"
    "heif" -> "image/heif"
    "avif" -> "image/avif"
    "gif" -> "image/gif"
    "mp4" -> "video/mp4"
    "mov" -> "video/quicktime"
    "webm" -> "video/webm"
    else -> null
}
