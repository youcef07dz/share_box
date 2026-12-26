package com.example.transfer.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream

/**
 * Handles Android game asset (OBB) validation, placement rules, and safe APK handoff.
 *
 * Honest Android version constraints:
 * - API 21–28: Direct write to `/sdcard/Android/obb/<package>/` worked with legacy storage permission.
 * - API 29 (Android 10): Scoped storage introduced; legacy flag could temporarily opt out.
 * - API 30–32 (Android 11–12): Third-party apps cannot directly write to `/Android/obb/<other.pkg>/`.
 *   Workaround: Ask the user to grant `ACTION_OPEN_DOCUMENT_TREE` targeting `Android/obb/<package>/`
 *   (or `Android/obb`), then copy the staged file via SAF.
 * - API 33–37 (Android 13–17): DocumentsUI blocks picking `Android/obb` directly on most builds.
 *   Share Box therefore stages received OBBs cleanly in app-controlled storage (`obb_staging/<pkg>/`)
 *   and offers an export/share flow so the user can place them via USB/PC or an OS-approved tool.
 */
object ObbTransferHelper {

    data class ObbDescriptor(
        val type: String, // "main" or "patch"
        val versionCode: Int,
        val packageName: String,
        val fileName: String,
    ) {
        val targetRelativeInstallPath: String
            get() = "Android/obb/$packageName/$fileName"
    }

    private val OBB_REGEX = Regex(
        pattern = "^(main|patch)\\.(\\d+)\\.([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)\\.obb$",
        option = RegexOption.IGNORE_CASE,
    )

    fun parseObbFileName(fileName: String): ObbDescriptor? {
        val match = OBB_REGEX.matchEntire(fileName.trim()) ?: return null
        val type = match.groupValues[1].lowercase()
        val versionCode = match.groupValues[2].toIntOrNull() ?: return null
        val packageName = match.groupValues[3]
        return ObbDescriptor(
            type = type,
            versionCode = versionCode,
            packageName = packageName,
            fileName = fileName.trim(),
        )
    }

    fun getStagingDir(context: Context, packageName: String?): File {
        val safePkg = (packageName ?: "unknown_package")
            .replace(Regex("[^a-zA-Z0-9._]"), "_")
        return File(File(context.filesDir, "obb_staging"), safePkg).apply { mkdirs() }
    }

    fun getObbPlacementGuidance(sdkInt: Int = Build.VERSION.SDK_INT): String = when {
        sdkInt >= Build.VERSION_CODES.TIRAMISU ->
            "Android 13+ blocks picking Android/obb directly via SAF. Received OBBs are safely staged in Share Box storage and can be exported or copied via USB."
        sdkInt >= Build.VERSION_CODES.R ->
            "Android 11–12 restricts direct writes to Android/obb. Use the SAF folder picker to grant Android/obb/<package> access so Share Box can copy the staged file."
        else ->
            "Android 10 and earlier allow placement into Android/obb/<package>/ once destination access is granted."
    }

    /**
     * Builds an ACTION_OPEN_DOCUMENT_TREE intent pre-hinted at `Android/obb/<pkg>` (API 26+).
     */
    fun createObbTreePickerIntent(packageName: String?): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val subPath = if (!packageName.isNullOrBlank()) "Android/obb/$packageName" else "Android/obb"
                val initialUri = DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents",
                    "primary:$subPath",
                )
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri)
            }
        }
    }

    /**
     * Copies a staged OBB file into a user-granted SAF destination tree directory using 256 KB buffered I/O.
     */
    fun copyStagedObbToTree(
        context: Context,
        stagedFile: File,
        destinationTreeUri: Uri,
        packageName: String,
    ): Result<Uri> = runCatching {
        val rootDoc = DocumentFile.fromTreeUri(context, destinationTreeUri)
            ?: error("Unable to open destination folder")

        // Ensure package subdirectory exists unless user already selected it directly.
        val pkgDir = if (rootDoc.name == packageName) {
            rootDoc
        } else {
            rootDoc.findFile(packageName)
                ?: rootDoc.createDirectory(packageName)
                ?: error("Cannot create $packageName directory inside selected folder")
        }

        val existing = pkgDir.findFile(stagedFile.name)
        existing?.delete()

        val targetDoc = pkgDir.createFile("application/octet-stream", stagedFile.name)
            ?: error("Failed to create ${stagedFile.name} in destination")

        val buffer = ByteArray(256 * 1024)
        FileInputStream(stagedFile).use { input ->
            context.contentResolver.openOutputStream(targetDoc.uri)?.use { output ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                }
                output.flush()
            } ?: error("Cannot open output stream for ${targetDoc.uri}")
        }
        targetDoc.uri
    }

    /**
     * Creates a safe `FileProvider` intent to hand off a received file or APK to Android's system handler.
     * Note: We intentionally do NOT request REQUEST_INSTALL_PACKAGES (Play Policy high-risk permission);
     * users can export/open the file using the system file handler.
     */
    fun createShareFileIntent(context: Context, file: File, mimeType: String): Intent {
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
