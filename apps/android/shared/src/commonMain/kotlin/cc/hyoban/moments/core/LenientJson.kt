package cc.hyoban.moments.core

import kotlinx.serialization.json.Json

/** Reads what other services and older versions wrote, skipping the fields it doesn't know. */
val LenientJson: Json = Json { ignoreUnknownKeys = true }
