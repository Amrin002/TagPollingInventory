package co.id.lintasarta.tagpollinginventory.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import co.id.lintasarta.tagpollinginventory.data.model.Pole
import co.id.lintasarta.tagpollinginventory.export.ExportEngine
import co.id.lintasarta.tagpollinginventory.export.SegmentJsonExportResult
import co.id.lintasarta.tagpollinginventory.export.SegmentJsonSyncSummary
import co.id.lintasarta.tagpollinginventory.export.SegmentSyncUiState
import co.id.lintasarta.tagpollinginventory.export.SharePointInspectionBatch
import co.id.lintasarta.tagpollinginventory.network.GDriveUploadResponse
import co.id.lintasarta.tagpollinginventory.ui.components.NetworkStatusDot
import co.id.lintasarta.tagpollinginventory.ui.theme.NeutralBackground
import co.id.lintasarta.tagpollinginventory.ui.theme.TelecomPrimary
import co.id.lintasarta.tagpollinginventory.ui.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewExportSyncScreen(
    viewModel: MainViewModel,
    onNavigateToTagging: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val project by viewModel.project.collectAsState()
    val polesMap by viewModel.poles.collectAsState()
    val networkStatus by viewModel.networkStatus.collectAsState()
    val currentUser by viewModel.currentUser.collectAsState()
    val activeRoute by viewModel.activeRoute.collectAsState()

    val exportEngine = remember { ExportEngine(context) }

    val allPoles = remember(polesMap) {
        polesMap.values.toList().sortedWith(
            compareByDescending<Pole> { it.capturedTimestamp }.thenBy { it.sequence }
        )
    }

    // Export & Upload States
    var isExportingKmz by remember { mutableStateOf(false) }
    var isExportingCsv by remember { mutableStateOf(false) }
    var exportedFileResult by remember { mutableStateOf<File?>(null) }

    val segmentSummaries by viewModel.segmentJsonSummaries.collectAsState()
    val isExportingJsonFolder by viewModel.isExportingJsonFolder.collectAsState()
    val jsonExportMessage by viewModel.jsonExportMessage.collectAsState()
    val sharePointRequestUrl by viewModel.sharePointRequestUrl.collectAsState()
    val isPreparingSharePointBatch by viewModel.isPreparingSharePointBatch.collectAsState()
    var sharePointBatch by remember { mutableStateOf<SharePointInspectionBatch?>(null) }

    fun openSharePoint() {
        try {
            val uri = Uri.parse(sharePointRequestUrl)
            require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank())
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
            Toast.makeText(context, "Periksa tautan HTTPS SharePoint dan browser perangkat.", Toast.LENGTH_LONG).show()
        }
    }

    var forceReexportPhotos by remember { mutableStateOf(false) }
    var jsonExportResultDialog by remember { mutableStateOf<SegmentJsonExportResult?>(null) }
    var jsonExportErrorDialog by remember { mutableStateOf<String?>(null) }
    var segmentToMarkUploaded by remember { mutableStateOf<SegmentJsonSyncSummary?>(null) }
    var showSharePointConfigDialog by remember { mutableStateOf(false) }

    val isUploadingGDrive by viewModel.isUploadingGDrive.collectAsState()
    val gdriveUploadMessage by viewModel.gdriveUploadMessage.collectAsState()
    var gdriveUploadResultDialog by remember { mutableStateOf<GDriveUploadResponse?>(null) }
    var gdriveUploadErrorDialog by remember { mutableStateOf<String?>(null) }
    var poleToDelete by remember { mutableStateOf<Pole?>(null) }

    val totalPolesCount = allPoles.size
    val totalP7Count = allPoles.count { it.assetClass == "pole_7" }
    val totalP9Count = allPoles.count { it.assetClass == "pole_9" || it.assetClass.isBlank() }
    val photosCount = allPoles.sumOf { pole ->
        (pole.photoPaths + listOfNotNull(pole.photoPath)).filter { it.isNotEmpty() }.distinct().size
    }
    val safetyDeferredCount = allPoles.count { it.isSafetyDeferred }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            Surface(
                color = TelecomPrimary,
                shadowElevation = 3.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Sync & Export",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Area ${currentUser.areaId} - ${currentUser.areaLabel} • $totalPolesCount Tiang Disurvei",
                            fontSize = 12.sp,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }

                    NetworkStatusDot(networkStatus = networkStatus, size = 10.dp)
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(NeutralBackground)
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. RINGKASAN STATISTIK
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "RINGKASAN SURVEI",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = TelecomPrimary
                            )
                            if (photosCount > 0) {
                                Text(
                                    text = "$photosCount Foto Terlampir",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF2E7D32)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatBox(
                                label = "Total Tiang",
                                value = "$totalPolesCount",
                                icon = Icons.Default.LocationOn,
                                color = TelecomPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            StatBox(
                                label = "Tiang 7M",
                                value = "$totalP7Count",
                                icon = Icons.Default.Height,
                                color = Color(0xFFE65100),
                                modifier = Modifier.weight(1f)
                            )
                            StatBox(
                                label = "Tiang 9M",
                                value = "$totalP9Count",
                                icon = Icons.Default.VerticalAlignTop,
                                color = Color(0xFF1565C0),
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (safetyDeferredCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xFFFFEBEE),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = Color(0xFFC62828),
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "$safetyDeferredCount tiang tercatat Safety Deferral",
                                        fontSize = 11.sp,
                                        color = Color(0xFFC62828),
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. AKSI EKSPOR JSON SEGMEN + FOTO ASLI (ONEDRIVE / SHAREPOINT)
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "JSON SEGMEN & FOTO TANPA KOMPRESI",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF00695C)
                            )
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = Color(0xFFE0F2F1)
                            ) {
                                Text(
                                    text = "ID HP: ${viewModel.deviceShortId}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF00695C),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Text(
                            text = "Output: Downloads/RNIMS/${currentUser.areaLabel.ifBlank { "MPO" }}/<Segmen>/ (${viewModel.buildSegmentJsonFileNamePreview()})",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF455A64)
                        )

                        // TOMBOL UTAMA: UPLOAD JSON + FOTO ASLI KE GOOGLE DRIVE
                        Button(
                            onClick = {
                                if (allPoles.isEmpty()) {
                                    Toast.makeText(context, "Belum ada tiang yang disurvei untuk dikirim.", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                viewModel.uploadAllSurveyedSegmentsToGoogleDrive(forceReexportPhotos) { success, resp, msg ->
                                    if (success && resp != null) {
                                        gdriveUploadResultDialog = resp
                                    } else {
                                        gdriveUploadErrorDialog = msg
                                    }
                                }
                            },
                            enabled = !isUploadingGDrive && !isExportingJsonFolder && !isExportingKmz && !isExportingCsv,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B5E20)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            if (isUploadingGDrive) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = gdriveUploadMessage ?: "Mengunggah JSON & foto...",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else {
                                Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Upload JSON + Foto ke Google Drive",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                        }

                        Button(
                            onClick = {
                                if (allPoles.isEmpty()) {
                                    Toast.makeText(context, "Belum ada tiang yang disurvei untuk diekspor.", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                viewModel.exportAllSurveyedSegmentsToJsonFolder(forceReexportPhotos) { _, _, msg ->
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }
                            },
                            enabled = !isUploadingGDrive && !isExportingJsonFolder && !isExportingKmz && !isExportingCsv,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00695C)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            if (isExportingJsonFolder) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = jsonExportMessage ?: "Menyiapkan JSON & foto...",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else {
                                Icon(Icons.Default.FolderCopy, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Ekspor Semua Segmen (JSON + Foto Asli)",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Checkbox(
                                checked = forceReexportPhotos,
                                onCheckedChange = { forceReexportPhotos = it }
                            )
                            Text(
                                text = "Paksa salin ulang semua foto (abaikan cache SHA-256)",
                                fontSize = 11.sp,
                                color = Color(0xFF455A64)
                            )
                        }

                        // FITUR SHAREPOINT SEMENTARA DISEMBUNYIKAN/DIMATIKAN
                        /*
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (sharePointRequestUrl.isBlank()) {
                                        showSharePointConfigDialog = true
                                    } else {
                                        viewModel.prepareSharePointBatch { result ->
                                            result.onSuccess { batch ->
                                                sharePointBatch = batch
                                                val folder = batch.relativeFolder.replaceFirst("Download/", "Downloads/")
                                                Toast.makeText(context, "Pilih semua file di $folder", Toast.LENGTH_LONG).show()
                                                openSharePoint()
                                            }.onFailure { error ->
                                                jsonExportErrorDialog = error.message ?: "Gagal menyiapkan batch SharePoint."
                                            }
                                        }
                                    }
                                },
                                enabled = !isPreparingSharePointBatch,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = when {
                                        isPreparingSharePointBatch -> "Menyiapkan batch…"
                                        sharePointRequestUrl.isBlank() -> "Atur Link SharePoint"
                                        else -> "Unggah Hasil Tagging"
                                    },
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (sharePointRequestUrl.isNotBlank()) {
                                OutlinedButton(
                                    onClick = { showSharePointConfigDialog = true },
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit Link SharePoint", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        */

                        HorizontalDivider(color = Color(0xFFEEEEEE))

                        Text(
                            text = "CADANGAN OFFLINE GOOGLE EARTH / EXCEL",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF607D8B)
                        )

                        // DUA TOMBOL EKSPOR LOKAL (KMZ & CSV)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Ekspor KMZ
                            Button(
                                onClick = {
                                    if (allPoles.isEmpty()) {
                                        Toast.makeText(context, "Belum ada tiang untuk diekspor.", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    isExportingKmz = true
                                    val surveyorInfo = "Di-tag oleh : ${currentUser.displayName.ifBlank { "Field Surveyor" }} (${viewModel.getDeviceModel()})"
                                    coroutineScope.launch {
                                        try {
                                            val kmzFile = withContext(Dispatchers.IO) {
                                                exportEngine.generateAlpacaMasterKmz(
                                                    poles = allPoles,
                                                    segmentName = project.name,
                                                    importedRoute = activeRoute,
                                                    surveyorInfo = surveyorInfo
                                                )
                                            }
                                            exportedFileResult = kmzFile
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "Gagal ekspor KMZ: ${e.message ?: "Error"}", Toast.LENGTH_LONG).show()
                                        } finally {
                                            isExportingKmz = false
                                        }
                                    }
                                },
                                enabled = !isExportingJsonFolder && !isUploadingGDrive && !isExportingKmz && !isExportingCsv,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1565C0)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                if (isExportingKmz) {
                                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Proses...", fontSize = 12.sp)
                                } else {
                                    Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Ekspor KMZ", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }

                            // Ekspor CSV
                            Button(
                                onClick = {
                                    if (allPoles.isEmpty()) {
                                        Toast.makeText(context, "Belum ada tiang untuk diekspor.", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    isExportingCsv = true
                                    val surveyorInfo = "Di-tag oleh : ${currentUser.displayName.ifBlank { "Field Surveyor" }} (${viewModel.getDeviceModel()})"
                                    coroutineScope.launch {
                                        try {
                                            val csvFile = withContext(Dispatchers.IO) {
                                                exportEngine.generateAlpacaMasterCsv(allPoles, surveyorInfo = surveyorInfo)
                                            }
                                            exportedFileResult = csvFile
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "Gagal ekspor CSV: ${e.message ?: "Error"}", Toast.LENGTH_LONG).show()
                                        } finally {
                                            isExportingCsv = false
                                        }
                                    }
                                },
                                enabled = !isExportingJsonFolder && !isUploadingGDrive && !isExportingKmz && !isExportingCsv,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                if (isExportingCsv) {
                                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Proses...", fontSize = 12.sp)
                                } else {
                                    Icon(Icons.Default.GridOn, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Ekspor CSV", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 2B. STATUS JSON & DELTA FOTO PER SEGMEN
            if (segmentSummaries.isNotEmpty()) {
                item {
                    Text(
                        text = "STATUS JSON PER SEGMEN (${segmentSummaries.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF455A64)
                    )
                }

                items(segmentSummaries, key = { it.segmentId }) { summary ->
                    SegmentJsonSyncCard(
                        summary = summary,
                        isBusy = isExportingJsonFolder || isUploadingGDrive,
                        onUploadGDrive = {
                            viewModel.uploadSegmentJsonToGoogleDrive(summary.segmentId, forceReexportPhotos) { success, resp, msg ->
                                if (success && resp != null) {
                                    gdriveUploadResultDialog = resp
                                } else {
                                    gdriveUploadErrorDialog = msg
                                }
                            }
                        },
                        onExportSegment = {
                            viewModel.exportSegmentJsonFolder(summary.segmentId, forceReexportPhotos) { res ->
                                res.onSuccess { jsonExportResultDialog = it }
                                    .onFailure { jsonExportErrorDialog = it.message ?: "Gagal ekspor segmen" }
                            }
                        },
                        onMarkUploaded = {
                            segmentToMarkUploaded = summary
                        }
                    )
                }
            }

            // 3. DAFTAR TIANG LAPANGAN
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Daftar Tiang ($totalPolesCount)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF455A64)
                    )
                }
            }

            if (allPoles.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Inbox,
                                contentDescription = null,
                                tint = Color.Gray,
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = "Belum Ada Tiang Disurvei",
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF37474F)
                            )
                            Text(
                                text = "Gunakan menu Tagging untuk mulai menandai tiang di lapangan.",
                                fontSize = 12.sp,
                                color = Color.Gray
                            )
                        }
                    }
                }
            } else {
                items(allPoles, key = { it.id }) { pole ->
                    PoleReviewItemCard(
                        pole = pole,
                        onDeleteClick = {
                            poleToDelete = pole
                        }
                    )
                }
            }
        }
    }

    // DIALOG KONFIRMASI TANDAI SUDAH DIUPLOAD (SHAREPOINT / ONEDRIVE)
    if (segmentToMarkUploaded != null) {
        val seg = segmentToMarkUploaded!!
        AlertDialog(
            onDismissRequest = { segmentToMarkUploaded = null },
            title = { Text("Tandai Sudah Diupload?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Pastikan seluruh file ${seg.jsonFileName} dan ${seg.totalPhotosCount} foto asli di ${seg.publicRelativeFolder} telah sukses diunggah di halaman SharePoint / OneDrive.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.markSegmentAsUploadedManual(seg.segmentId) {
                            Toast.makeText(context, "${seg.segmentId} ditandai sudah diupload", Toast.LENGTH_SHORT).show()
                        }
                        segmentToMarkUploaded = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32))
                ) {
                    Text("Ya, Sudah Diupload", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { segmentToMarkUploaded = null }) {
                    Text("Belum")
                }
            }
        )
    }

    // DIALOG ATUR LINK SHAREPOINT REQUEST FILES
    sharePointBatch?.let { batch ->
        AlertDialog(
            onDismissRequest = { sharePointBatch = null },
            title = { Text("Batch SharePoint") },
            text = {
                val counts = "${batch.inspectionCount} JSON dan ${batch.photoCount} foto asli"
                val folder = batch.relativeFolder.replaceFirst("Download/", "Downloads/")
                val missing = if (batch.missingPhotoInspectionCount > 0) {
                    "\n\n${batch.missingPhotoInspectionCount} inspeksi lain menunggu foto asli."
                } else ""
                val undated = if (batch.undatedInspectionCount > 0) {
                    "\n\n${batch.undatedInspectionCount} inspeksi lama belum memiliki waktu pengambilan."
                } else ""
                Text(
                    "$counts ada di $folder. Di SharePoint, ketuk Select files, pilih semua file dalam folder, " +
                        "lalu ketuk Upload. Konfirmasi di sini setelah SharePoint menampilkan pesan berhasil.$missing$undated"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.confirmSharePointBatch(batch.id) { sharePointBatch = null }
                }) { Text("Upload berhasil") }
            },
            dismissButton = {
                TextButton(onClick = { sharePointBatch = null }) { Text("Nanti") }
            }
        )
    }

    if (showSharePointConfigDialog) {
        var urlInput by remember(sharePointRequestUrl) { mutableStateOf(sharePointRequestUrl) }
        AlertDialog(
            onDismissRequest = { showSharePointConfigDialog = false },
            title = { Text("Link Request Files SharePoint", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Tempel tautan SharePoint Request Files dari atasan/admin. Dapat diubah kapan saja tanpa rebuild APK.",
                        fontSize = 12.sp,
                        color = Color(0xFF546E7A)
                    )
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("https://...sharepoint.com/...") },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.setSharePointRequestUrl(urlInput)
                        Toast.makeText(context, "Link SharePoint disimpan", Toast.LENGTH_SHORT).show()
                        showSharePointConfigDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = TelecomPrimary)
                ) {
                    Text("Simpan Link", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSharePointConfigDialog = false }) {
                    Text("Batal")
                }
            }
        )
    }

    // DIALOG HASIL EKSPOR JSON + FOTO TANPA KOMPRESI
    if (jsonExportResultDialog != null) {
        val result = jsonExportResultDialog!!
        AlertDialog(
            onDismissRequest = { jsonExportResultDialog = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF00695C),
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(text = "JSON & Foto Asli Siap", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Snapshot JSON segmen ${result.segmentId} diperbarui dengan ${result.polesCount} tiang.",
                        fontSize = 12.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFFE0F2F1),
                        border = BorderStroke(1.dp, Color(0xFFB2DFDB)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "JSON: ${result.jsonFileName}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF004D40)
                            )
                            Text(
                                text = "Folder: ${result.publicRelativeFolder}/",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF00695C)
                            )
                            Text(
                                text = "Foto baru disalin (asli): ${result.newPhotosExported} • Dilewati (SHA-256 sama): ${result.skippedUnchangedPhotos}",
                                fontSize = 11.sp,
                                color = Color(0xFF263238)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                if (sharePointRequestUrl.isNotBlank()) {
                    Button(
                        onClick = {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sharePointRequestUrl)))
                            } catch (_: Exception) {
                                Toast.makeText(context, "Tidak ada browser untuk membuka tautan", Toast.LENGTH_SHORT).show()
                            }
                            jsonExportResultDialog = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00695C))
                    ) {
                        Text("Buka SharePoint")
                    }
                } else {
                    Button(
                        onClick = { jsonExportResultDialog = null },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00695C))
                    ) {
                        Text("OK")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { jsonExportResultDialog = null }) {
                    Text("Tutup")
                }
            }
        )
    }

    if (jsonExportErrorDialog != null) {
        AlertDialog(
            onDismissRequest = { jsonExportErrorDialog = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = Color(0xFFC62828),
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(text = "Gagal Ekspor JSON Segmen", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            },
            text = {
                Text(text = jsonExportErrorDialog ?: "Terjadi kesalahan menulis file ke Downloads.", fontSize = 13.sp)
            },
            confirmButton = {
                Button(onClick = { jsonExportErrorDialog = null }) {
                    Text("OK")
                }
            }
        )
    }

    // DIALOG KONFIRMASI HAPUS TIANG
    if (poleToDelete != null) {
        val pole = poleToDelete!!
        AlertDialog(
            onDismissRequest = { poleToDelete = null },
            title = { Text("Hapus Tiang Survei?", fontWeight = FontWeight.Bold) },
            text = { Text("Data tiang ${pole.effectiveAssetUid} akan dihapus dari penyimpanan lokal HP. Lanjutkan?") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.repository.deletePole(pole.id)
                        Toast.makeText(context, "${pole.effectiveAssetUid} dihapus", Toast.LENGTH_SHORT).show()
                        poleToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828))
                ) {
                    Text("Hapus", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { poleToDelete = null }) {
                    Text("Batal")
                }
            }
        )
    }

    // DIALOG HASIL UPLOAD GOOGLE DRIVE
    if (gdriveUploadResultDialog != null) {
        val result = gdriveUploadResultDialog!!
        AlertDialog(
            onDismissRequest = { gdriveUploadResultDialog = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.CloudDone,
                    contentDescription = null,
                    tint = Color(0xFF1B5E20),
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(text = "Tersimpan di Google Drive", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = result.message.ifBlank {
                            "File JSON segmen dan foto asli tanpa kompresi berhasil dikirim ke Google Drive."
                        },
                        fontSize = 12.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFFE8F5E9),
                        border = BorderStroke(1.dp, Color(0xFFC8E6C9)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "Folder: ${result.folder_name ?: "Area_${currentUser.areaId}_${currentUser.areaLabel}"}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = Color(0xFF2E7D32)
                            )
                            Text(
                                text = "File: ${result.file_name ?: ""}",
                                fontSize = 11.sp,
                                color = Color(0xFF1B5E20)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                if (!result.file_url.isNullOrBlank()) {
                    Button(
                        onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(result.file_url))
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(context, "Tidak ada browser untuk membuka tautan", Toast.LENGTH_SHORT).show()
                            }
                            gdriveUploadResultDialog = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B5E20))
                    ) {
                        Text("Buka Link")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { gdriveUploadResultDialog = null }) {
                    Text("Tutup")
                }
            }
        )
    }

    if (gdriveUploadErrorDialog != null) {
        AlertDialog(
            onDismissRequest = { gdriveUploadErrorDialog = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = Color(0xFFC62828),
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(text = "Gagal Kirim ke Google Drive", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            },
            text = {
                Text(text = gdriveUploadErrorDialog ?: "Terjadi kendala koneksi internet.", fontSize = 13.sp)
            },
            confirmButton = {
                Button(onClick = { gdriveUploadErrorDialog = null }) {
                    Text("OK")
                }
            }
        )
    }

    // DIALOG HASIL EKSPOR FILE
    if (exportedFileResult != null) {
        val exported = exportedFileResult!!
        AlertDialog(
            onDismissRequest = { exportedFileResult = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF2E7D32),
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(text = "Ekspor Berhasil", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "File ${exported.name} berhasil dibuat.",
                        fontSize = 12.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0xFFF5F5F5),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Ukuran: ${exported.length() / 1024} KB\nPath: ${exported.absolutePath}",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color.DarkGray,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        try {
                            val uri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                exported
                            )
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = if (exported.name.endsWith(".csv")) "text/csv" else "application/vnd.google-earth.kmz"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Bagikan File Survei"))
                        } catch (e: Exception) {
                            Toast.makeText(context, "Gagal membagikan: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                        exportedFileResult = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = TelecomPrimary)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Bagikan")
                }
            },
            dismissButton = {
                TextButton(onClick = { exportedFileResult = null }) {
                    Text("Tutup")
                }
            }
        )
    }
}

@Composable
fun StatBox(
    label: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.08f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = value,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = color
            )
            Text(
                text = label,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFF546E7A)
            )
        }
    }
}

@Composable
fun PoleReviewItemCard(
    pole: Pole,
    onDeleteClick: () -> Unit = {}
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Baris 1: Urutan + Nama Tiang + Tipe (7M/9M)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color(0xFFE3F2FD)
                    ) {
                        Text(
                            text = "#${pole.sequence}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = TelecomPrimary,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }

                    Text(
                        text = pole.effectiveAssetUid,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF263238),
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val isP7 = pole.assetClass == "pole_7"
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (isP7) Color(0xFFFFF3E0) else Color(0xFFE3F2FD)
                ) {
                    Text(
                        text = if (isP7) "7M" else "9M",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isP7) Color(0xFFE65100) else TelecomPrimary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            // Baris 2: Koordinat, Akurasi, dan Foto Geotag
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = TelecomPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "${String.format(Locale.US, "%.5f", pole.latitude)}, ${String.format(Locale.US, "%.5f", pole.longitude)} (±${String.format(Locale.US, "%.1f", pole.accuracy)}m)",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF455A64)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val polePhotoCount = (pole.photoPaths + listOfNotNull(pole.photoPath))
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .size
                    if (polePhotoCount > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Icon(
                                imageVector = Icons.Default.CameraAlt,
                                contentDescription = "Foto Ada",
                                tint = Color(0xFF2E7D32),
                                modifier = Modifier.size(15.dp)
                            )
                            if (polePhotoCount > 1) {
                                Text(
                                    text = "$polePhotoCount",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF2E7D32)
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onDeleteClick,
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Hapus",
                            tint = Color(0xFFB0BEC5),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Safety Deferral Info jika ada
            if (pole.isSafetyDeferred) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color(0xFFFFEBEE),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = Color(0xFFC62828),
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Safety Deferral: ${pole.safetyDeferralReason ?: "Terhalang Medan"}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFC62828)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SegmentJsonSyncCard(
    summary: SegmentJsonSyncSummary,
    isBusy: Boolean,
    onUploadGDrive: () -> Unit,
    onExportSegment: () -> Unit,
    onMarkUploaded: () -> Unit
) {
    val (badgeLabel, badgeBg, badgeFg) = when (summary.uiState) {
        SegmentSyncUiState.NOT_EXPORTED -> Triple("BELUM DIEKSPOR", Color(0xFFFFF3E0), Color(0xFFE65100))
        SegmentSyncUiState.NEEDS_UPDATE -> Triple("PERLU UPDATE", Color(0xFFFFF8E1), Color(0xFFF57F17))
        SegmentSyncUiState.EXPORTED_READY -> Triple("SIAP UPLOAD", Color(0xFFE3F2FD), Color(0xFF1565C0))
        SegmentSyncUiState.UPLOADED_CONFIRMED -> Triple("SUDAH DIUPLOAD", Color(0xFFE8F5E9), Color(0xFF2E7D32))
    }

    val totalMbText = String.format(Locale.US, "%.1f MB", summary.totalPhotosSizeBytes / (1024.0 * 1024.0))

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = summary.segmentId,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = TelecomPrimary
                    )
                    Text(
                        text = summary.routeLabel,
                        fontSize = 11.sp,
                        color = Color(0xFF455A64),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(shape = RoundedCornerShape(6.dp), color = badgeBg) {
                    Text(
                        text = badgeLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color(0xFFF5F7F8),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = summary.jsonFileName,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF263238)
                    )
                    Text(
                        text = "${summary.polesCount} tiang • ${summary.totalPhotosCount} foto asli ($totalMbText) • ${summary.pendingPhotosCount} baru/belum disalin",
                        fontSize = 10.sp,
                        color = Color(0xFF546E7A)
                    )
                    if (!summary.lastExportedAtIso.isNullOrBlank()) {
                        Text(
                            text = "Terakhir ekspor: ${summary.lastExportedAtIso}",
                            fontSize = 10.sp,
                            color = Color(0xFF78909C)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = onUploadGDrive,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B5E20)),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "Upload GDrive",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Button(
                    onClick = onExportSegment,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00695C)),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = if (summary.lastExportedAtIso == null) "Ekspor Lokal" else "Update Lokal",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (summary.lastExportedAtIso != null && summary.uiState != SegmentSyncUiState.UPLOADED_CONFIRMED) {
                    OutlinedButton(
                        onClick = onMarkUploaded,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "Tandai",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF2E7D32)
                        )
                    }
                }
            }
        }
    }
}
