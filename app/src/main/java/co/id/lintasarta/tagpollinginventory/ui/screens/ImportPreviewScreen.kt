package co.id.lintasarta.tagpollinginventory.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.id.lintasarta.tagpollinginventory.ui.components.TopBar
import co.id.lintasarta.tagpollinginventory.ui.theme.NeutralBackground
import co.id.lintasarta.tagpollinginventory.ui.theme.TelecomPrimary
import co.id.lintasarta.tagpollinginventory.ui.viewmodel.MainViewModel
import java.util.Locale

@Composable
fun ImportPreviewScreen(
    viewModel: MainViewModel,
    onBackClick: () -> Unit,
    onConfirmImportClick: () -> Unit
) {
    val previewData by viewModel.importPreviewData.collectAsState()
    val project by viewModel.project.collectAsState()
    val segmentId by viewModel.selectedSegmentId.collectAsState()
    val networkStatus by viewModel.networkStatus.collectAsState()

    val activeSegment = remember(project, segmentId) {
        project.segments.find { it.id == segmentId } ?: project.segments.firstOrNull()
    }

    var customProjectName by remember(previewData) {
        mutableStateOf(if (!previewData?.detectedProject.isNullOrEmpty()) previewData!!.detectedProject else project.name)
    }

    var customSegmentName by remember(previewData) {
        mutableStateOf(if (!previewData?.detectedSegment.isNullOrEmpty()) previewData!!.detectedSegment else activeSegment?.name ?: "")
    }

    var cityCode by remember { mutableStateOf("") }
    var locationCode by remember { mutableStateOf("") }
    var startingSequence by remember { mutableStateOf("") }

    val isValidRoute = (previewData?.coordinateCount ?: 0) > 0 || (previewData?.referencePoleCount ?: 0) > 0

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            TopBar(
                title = "Pratinjau Impor Rute",
                subtitle = previewData?.fileName ?: "Pratinjau File",
                onBackClick = onBackClick,
                networkStatus = networkStatus
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(NeutralBackground)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (isValidRoute) {
                // Route Details Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "METADATA RUTE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = TelecomPrimary
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Nama File", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                            Text(previewData?.fileName ?: "", fontWeight = FontWeight.Bold)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Format", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                            Text(previewData?.fileType ?: "KML", fontWeight = FontWeight.Bold, color = TelecomPrimary)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Nama Rute", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                            Text(previewData?.routeName ?: "", fontWeight = FontWeight.Bold)
                        }

                        HorizontalDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text("Titik LineString", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                Text("${previewData?.coordinateCount ?: 0} koordinat", fontWeight = FontWeight.Bold)
                            }
                            Column {
                                Text("Tiang Referensi", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                Text("${previewData?.referencePoleCount ?: 0} tiang", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Project & Segment Assignment Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "TUGASKAN KE PROYEK / SEGMENT",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = TelecomPrimary
                        )

                        OutlinedTextField(
                            value = customProjectName,
                            onValueChange = { customProjectName = it },
                            label = { Text("Nama Proyek") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(8.dp)
                        )

                        OutlinedTextField(
                            value = customSegmentName,
                            onValueChange = { customSegmentName = it },
                            label = { Text("Nama Segment") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(8.dp)
                        )
                        
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Konfigurasi Penamaan Tiang (Otomatis)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = TelecomPrimary
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        val (autoCity, autoLoc) = remember(customSegmentName) { deriveCodesFromSegmentName(customSegmentName) }
                        var userEditedCityCode by remember { mutableStateOf(false) }
                        var userEditedLocCode by remember { mutableStateOf(false) }

                        val effectiveCityCode = if (userEditedCityCode) cityCode else autoCity
                        val effectiveLocCode = if (userEditedLocCode) locationCode else autoLoc
                        val previewSeq = startingSequence.toIntOrNull() ?: 1
                        val previewPoleCode = "PL-${effectiveCityCode.ifEmpty { "MPO" }}-${effectiveLocCode.ifEmpty { "SEG" }}-${String.format(
                            Locale.US, "%04d", previewSeq)}"
                        
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = if (userEditedCityCode) cityCode else autoCity,
                                onValueChange = {
                                    cityCode = it.take(3).uppercase()
                                    userEditedCityCode = true
                                },
                                label = { Text("Kode Kota (Otomatis/3 Karakter)") },
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = if (userEditedLocCode) locationCode else autoLoc,
                                onValueChange = {
                                    locationCode = it.take(3).uppercase()
                                    userEditedLocCode = true
                                },
                                label = { Text("Kode Lokasi (Otomatis/3 Karakter)") },
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = startingSequence,
                            onValueChange = { if (it.all { char -> char.isDigit() }) startingSequence = it },
                            label = { Text("Nomor Urut Awal (Cth. 1)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )

                        // Live Architecture-Compliant Pole Code Preview
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFFE3F2FD),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "Format Kode Tiang Otomatis (Architecture Sec. 9):",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TelecomPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = previewPoleCode,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TelecomPrimary,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                // Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            viewModel.clearImportPreview()
                            onBackClick()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Batal")
                    }

                    Button(
                        onClick = {
                            val seqInt = startingSequence.toIntOrNull() ?: 0
                            viewModel.confirmRouteImport(customProjectName, customSegmentName, cityCode, locationCode, seqInt)
                            onConfirmImportClick()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = TelecomPrimary),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Konfirmasi Impor", fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                // Invalid File Error Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = Color(0xFFC62828),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Tidak dapat mengimpor rute",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFC62828)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "File KML/KMZ yang dipilih tidak mengandung geometri LineString atau Point yang didukung.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF37474F)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = onBackClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TelecomPrimary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Coba File Lain", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
