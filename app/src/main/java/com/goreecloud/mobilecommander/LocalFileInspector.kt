package com.goreecloud.mobilecommander

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns

/** Inspect metadata only, for the one URI returned by Android's user-facing picker. */
internal class LocalFileInspector(private val resolver: ContentResolver) {
    fun inspect(uri: Uri, cancellation: CancellationSignal): LocalFileDetails? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        return try {
            cancellation.throwIfCanceled()
            val mime = safeFileLabel(resolver.getType(uri))
            cancellation.throwIfCanceled()
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null, cancellation)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0 && !cursor.isNull(nameIndex))
                    safeFileLabel(cursor.getString(nameIndex)) else null
                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex))
                    cursor.getLong(sizeIndex).takeIf { it >= 0 } else null
                cancellation.throwIfCanceled()
                LocalFileDetails(name, size, mime)
            }
        } catch (_: RuntimeException) {
            null
        }
    }
}
