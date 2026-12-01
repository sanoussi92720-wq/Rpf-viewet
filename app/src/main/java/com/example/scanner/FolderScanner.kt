package com.example.scanner

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.rpf.SafFileSeekableSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File

data class ScanProgress(
    val currentLabel: String,
    val discoveredRpfCount: Int,
    val scannedRpfCount: Int,
    val vehiclesDetected: Int,
    val errorCount: Int,
    val isComplete: Boolean = false,
    val results: List<ScannedVehicleCandidate> = emptyList()
)

class FolderScanner(private val context: Context) {

    data class DiscoveredRpfUri(
        val uri: Uri,
        val fileName: String,
        val relativeFolderPath: String
    )

    fun scanFolderTree(treeUri: Uri, aesKey: ByteArray? = null): Flow<ScanProgress> = flow {
        emit(ScanProgress("Indexing folders...", 0, 0, 0, 0))
        val discovered = discoverRpfFilesInTree(treeUri)
        val total = discovered.size
        val allResults = mutableListOf<ScannedVehicleCandidate>()
        var errors = 0
        val tempDir = File(context.cacheDir, "rpf_scan_tmp").apply { mkdirs() }

        for ((idx, item) in discovered.withIndex()) {
            emit(
                ScanProgress(
                    currentLabel = "${item.relativeFolderPath}/${item.fileName}".trimStart('/'),
                    discoveredRpfCount = total,
                    scannedRpfCount = idx,
                    vehiclesDetected = allResults.size,
                    errorCount = errors
                )
            )

            val pfd = context.contentResolver.openFileDescriptor(item.uri, "r")
            if (pfd == null) {
                errors++
                allResults.add(
                    ScannedVehicleCandidate(
                        displayName = item.relativeFolderPath.ifBlank { item.fileName },
                        modelName = item.fileName.removeSuffix(".rpf"),
                        makeName = "",
                        vehicleClass = "I/O Error",
                        dlcFileName = item.fileName,
                        dlcFolderPath = item.relativeFolderPath,
                        dlcUriString = item.uri.toString(),
                        nestedRpfPath = null,
                        yftEntryPath = null,
                        yftHiEntryPath = null,
                        ytdEntryPath = null,
                        status = VehicleStatus.CORRUPTED_ARCHIVE,
                        errorMessage = "Unable to open SAF file descriptor for ${item.fileName}"
                    )
                )
                continue
            }

            val candidates = SafFileSeekableSource(pfd).use { src ->
                DlcPackageInspector.inspectDlc(
                    source = src,
                    dlcFileName = item.fileName,
                    dlcFolderPath = item.relativeFolderPath,
                    dlcUriString = item.uri.toString(),
                    tempCacheDir = tempDir,
                    aesKey = aesKey
                )
            }
            errors += candidates.count { !it.status.isPreviewAvailable }
            allResults.addAll(candidates)
        }

        tempDir.deleteRecursively()

        emit(
            ScanProgress(
                currentLabel = "Scan complete",
                discoveredRpfCount = total,
                scannedRpfCount = total,
                vehiclesDetected = allResults.size,
                errorCount = errors,
                isComplete = true,
                results = allResults
            )
        )
    }.flowOn(Dispatchers.IO)

    fun inspectSingleRpf(fileUri: Uri, displayName: String, aesKey: ByteArray? = null): List<ScannedVehicleCandidate> {
        val tempDir = File(context.cacheDir, "rpf_scan_tmp").apply { mkdirs() }
        return try {
            val pfd = context.contentResolver.openFileDescriptor(fileUri, "r") ?: return listOf(
                ScannedVehicleCandidate(
                    displayName = displayName,
                    modelName = displayName.removeSuffix(".rpf"),
                    makeName = "",
                    vehicleClass = "I/O Error",
                    dlcFileName = displayName,
                    dlcFolderPath = "",
                    dlcUriString = fileUri.toString(),
                    nestedRpfPath = null,
                    yftEntryPath = null,
                    yftHiEntryPath = null,
                    ytdEntryPath = null,
                    status = VehicleStatus.CORRUPTED_ARCHIVE,
                    errorMessage = "Cannot open file descriptor for $displayName"
                )
            )
            SafFileSeekableSource(pfd).use { src ->
                DlcPackageInspector.inspectDlc(
                    source = src,
                    dlcFileName = displayName,
                    dlcFolderPath = "",
                    dlcUriString = fileUri.toString(),
                    tempCacheDir = tempDir,
                    aesKey = aesKey
                )
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun discoverRpfFilesInTree(treeUri: Uri): List<DiscoveredRpfUri> {
        val results = mutableListOf<DiscoveredRpfUri>()
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val queue = ArrayDeque<Pair<String, String>>()
        queue.addLast(rootDocId to "")

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        while (queue.isNotEmpty()) {
            val (parentDocId, relPath) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)

                    while (cursor.moveToNext()) {
                        val docId = cursor.getString(idCol)
                        val name = cursor.getString(nameCol) ?: continue
                        val mime = cursor.getString(mimeCol) ?: ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            val nextPath = if (relPath.isEmpty()) name else "$relPath/$name"
                            queue.addLast(docId to nextPath)
                        } else if (name.lowercase().endsWith(".rpf")) {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            results.add(DiscoveredRpfUri(docUri, name, relPath))
                        }
                    }
                }
            }
        }
        return results.sortedBy { "${it.relativeFolderPath}/${it.fileName}".lowercase() }
    }
}
