package cc.hyoban.moments.ui.picker

import android.Manifest
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.openAppSettings
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.plugins.PhoneNeed

/** The gallery's photos and videos, with where they were taken. */
object GalleryNeeds {
    val photos = PhoneNeed(
        "gallery_photos", AppIcons.Photos, Res.string.permission_gallery_title, Res.string.permission_gallery_body,
        asked = { (LocalMedia.permissions + Manifest.permission.ACCESS_MEDIA_LOCATION).toList() },
        check = { LocalMedia.access(it) != GalleryAccess.NONE },
        opens = { it.openAppSettings() },
    )

    val all = listOf(photos)
}
