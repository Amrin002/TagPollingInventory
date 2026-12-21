package co.id.lintasarta.tagpollinginventory.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.id.lintasarta.tagpollinginventory.data.model.PoleEntity
import co.id.lintasarta.tagpollinginventory.data.model.Segment
import co.id.lintasarta.tagpollinginventory.data.model.SegmentStatus
import co.id.lintasarta.tagpollinginventory.data.model.TagStatus
import co.id.lintasarta.tagpollinginventory.data.model.withCalculatedStatus
import co.id.lintasarta.tagpollinginventory.ui.components.NetworkStatusDot
import co.id.lintasarta.tagpollinginventory.ui.components.OfflineStatusCard
import co.id.lintasarta.tagpollinginventory.ui.components.StatCounterBox
import co.id.lintasarta.tagpollinginventory.ui.theme.*
import co.id.lintasarta.tagpollinginventory.ui.viewmodel.MainViewModel
import java.util.Locale

internal data class DashboardActiveSegmentItem(
    val segment: Segment,
    val totalPoles: Int,
    val completedPoles: Int,
    val conflictPoles: Int,
    val notTaggedPoles: Int,
    val pendingSyncPoles: Int,
    val isActivelyInProgress: Boolean
)

/**
 * Menyaring daftar segmen pada area aktif yang sedang memiliki progres atau aktivitas tagging.
 * Segmen yang masih berjalan / belum tuntas / memiliki data belum tersinkron diprioritaskan di atas.
 */
internal fun buildActiveTaggingSegments(
    segments: List<Segment>,
    poles: Collection<PoleEntity>
): List<DashboardActiveSegmentItem> {
    if (segments.isEmpty()) return emptyList()

    // Kelompokkan tiang berdasarkan kunci segmen ternormalisasi dalam satu lintasan O(P)
    val polesByKey = HashMap<String, MutableList<PoleEntity>>()
    for (pole in poles) {
        val rawSegId = pole.segmentId.trim()
        if (rawSegId.isEmpty()) continue
        val normKey = rawSegId.removePrefix("SEG-").lowercase(Locale.ROOT)
        polesByKey.getOrPut(normKey) { mutableListOf() }.add(pole)
        val rawLower = rawSegId.lowercase(Locale.ROOT)
        if (rawLower != normKey) {
            polesByKey.getOrPut(rawLower) { mutableListOf() }.add(pole)
        }
    }

    return segments.mapNotNull { segment ->
        val segNormId = segment.id.trim().removePrefix("SEG-").lowercase(Locale.ROOT)
        val segNameLower = segment.name.trim().lowercase(Locale.ROOT)
        val matchedPoles = (polesByKey[segNormId].orEmpty() + polesByKey[segNameLower].orEmpty())
            .distinctBy { it.id }

        val calculatedPoles = matchedPoles.map { it.withCalculatedStatus() }
        val completed = maxOf(segment.completedPoles, calculatedPoles.count { it.status == TagStatus.COMPLETED })
        val conflict = maxOf(segment.conflictPoles, calculatedPoles.count { it.status == TagStatus.CONFLICT })
        val notTagged = calculatedPoles.count { it.status == TagStatus.NOT_TAGGED }
        val total = maxOf(segment.totalPoles, calculatedPoles.size)
        val pendingSync = calculatedPoles.count {
            it.status != TagStatus.NOT_TAGGED && it.syncStatus != "SYNCED"
        }

        val hasActivity = calculatedPoles.isNotEmpty() ||
            total > 0 ||
            completed > 0 ||
            conflict > 0 ||
            segment.status == SegmentStatus.IN_PROGRESS

        if (!hasActivity) {
            null
        } else {
            val isActivelyInProgress = segment.status == SegmentStatus.IN_PROGRESS ||
                notTagged > 0 ||
                conflict > 0 ||
                pendingSync > 0 ||
                completed < total

            DashboardActiveSegmentItem(
                segment = segment,
                totalPoles = total,
                completedPoles = completed,
                conflictPoles = conflict,
                notTaggedPoles = notTagged,
                pendingSyncPoles = pendingSync,
                isActivelyInProgress = isActivelyInProgress
            )
        }
    }.sortedWith(
        compareByDescending<DashboardActiveSegmentItem> { it.isActivelyInProgress }
            .thenByDescending { it.pendingSyncPoles }
            .thenByDescending { it.segment.isPinned }
            .thenByDescending { it.totalPoles }
            .thenBy { it.segment.name }
    )
}

@Composable
fun DashboardScreen(
    viewModel: MainViewModel,
    onContinueFieldWork: () -> Unit = {},
    onViewProject: () -> Unit,
    onCreateSegmentClick: () -> Unit = {},
    onQuickTaggingClick: () -> Unit = { viewModel.startQuickTaggingFlow() },
    onSegmentClick: (String) -> Unit = { segId -> viewModel.selectSegment(segId, navigateToDetail = true) },
    onResumeTaggingClick: (String) -> Unit = { segId -> viewModel.startQuickTaggingForSegment(segId) }
) {
    val project by viewModel.project.collectAsState()
    val polesMap by viewModel.poles.collectAsState()
    val networkStatus by viewModel.networkStatus.collectAsState()
    val activeTaggingSegments = remember(project.segments, polesMap) {
        buildActiveTaggingSegments(project.segments, polesMap.values)
    }
    var showAllActiveSegments by remember(project.name, project.location) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NeutralBackground)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // App Title & Header
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = TelecomPrimary,
            shadowElevation = 2.dp
        ) {
            Column(
                modifier = Modifier.padding(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tag Polling Inventory",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Survei Lapangan Fiber Optic",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        NetworkStatusDot(networkStatus = networkStatus, size = 12.dp)
                        Icon(
                            imageVector = Icons.Default.CellTower,
                            contentDescription = "Telekomunikasi",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                HorizontalDivider(color = Color.White.copy(alpha = 0.2f))

                Spacer(modifier = Modifier.height(16.dp))

                // Current Project Box
                val displayProjectName = remember(project.name) {
                    project.name
                        .replace("Alpaca PRA - ", "", ignoreCase = true)
                        .replace("Alpaca PRA", "", ignoreCase = true)
                        .trim()
                        .ifEmpty { "Regional Fiber Optic Survey" }
                }
                Text(
                    text = "PROYEK SAAT INI",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.75f),
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = displayProjectName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                )
                Text(
                    text = project.location,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.85f)
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Progress Bar
                val progressFraction = if (project.totalPoles > 0) project.completedPoles.toFloat() / project.totalPoles else 0f
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Progres",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "${project.completedPoles} / ${project.totalPoles} Tiang",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp),
                    color = Color(0xFF4CAF50),
                    trackColor = Color.White.copy(alpha = 0.3f),
                )
            }
        }

        // Statistics Grid
        Text(
            text = "STATISTIK LAPANGAN",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF546E7A)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            StatCounterBox(
                title = "BELUM",
                count = project.uncompletedPoles,
                color = StatusNotTagged,
                bgColor = StatusNotTaggedContainer,
                modifier = Modifier.weight(1f)
            )
            StatCounterBox(
                title = "SELESAI",
                count = project.completedPoles,
                color = StatusCompleted,
                bgColor = StatusCompletedContainer,
                modifier = Modifier.weight(1f)
            )
            StatCounterBox(
                title = "KONFLIK",
                count = project.conflictPoles,
                color = StatusConflict,
                bgColor = StatusConflictContainer,
                modifier = Modifier.weight(1f)
            )
            StatCounterBox(
                title = "DATA LOKAL",
                count = project.completedPoles + project.conflictPoles,
                color = TelecomPrimary,
                bgColor = TelecomPrimaryContainer,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Tombol Utama: Mulai Tag Tiang
        Button(
            onClick = onQuickTaggingClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00897B)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Bolt,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Mulai Tag Tiang",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }

        // Tombol Sekunder: Lihat Segmen / Proyek
        OutlinedButton(
            onClick = onViewProject,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = TelecomPrimary)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ListAlt,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Lihat Daftar Segmen",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Daftar Segmen yang Sedang / Telah Ditagging di Area Aktif
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "SEGMEN SEDANG DITAGGING",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF546E7A)
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (activeTaggingSegments.isNotEmpty()) Color(0xFFE3F2FD) else Color(0xFFECEFF1)
            ) {
                Text(
                    text = "${activeTaggingSegments.size} Segmen",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (activeTaggingSegments.isNotEmpty()) TelecomPrimary else Color(0xFF607D8B)
                )
            }
        }

        if (activeTaggingSegments.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Color(0xFFE0E6ED))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Route,
                        contentDescription = null,
                        tint = Color(0xFF90A4AE),
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = "Belum ada segmen yang sedang ditagging di wilayah ini. Tekan \"Mulai Tag Tiang\" untuk memilih rute.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF607D8B)
                    )
                }
            }
        } else {
            val visibleItems = if (showAllActiveSegments || activeTaggingSegments.size <= 5) {
                activeTaggingSegments
            } else {
                activeTaggingSegments.take(5)
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                visibleItems.forEach { item ->
                    DashboardActiveSegmentCard(
                        item = item,
                        onOpenDetail = { onSegmentClick(item.segment.id) },
                        onResumeTagging = { onResumeTaggingClick(item.segment.id) }
                    )
                }
            }

            if (activeTaggingSegments.size > 5) {
                TextButton(
                    onClick = { showAllActiveSegments = !showAllActiveSegments },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        text = if (showAllActiveSegments) {
                            "Tampilkan lebih ringkas"
                        } else {
                            "Lihat semua (${activeTaggingSegments.size} segmen)"
                        },
                        fontWeight = FontWeight.Bold,
                        color = TelecomPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun DashboardActiveSegmentCard(
    item: DashboardActiveSegmentItem,
    onOpenDetail: () -> Unit,
    onResumeTagging: () -> Unit
) {
    val segment = item.segment
    val routeSummary = remember(segment) {
        val routeText = when {
            segment.orgSite.isNotBlank() && segment.dstSite.isNotBlank() -> "${segment.orgSite} -> ${segment.dstSite}"
            segment.route.isNotBlank() && segment.route != "T/A" && segment.route != "N/A" -> segment.route
            else -> ""
        }
        val cityText = segment.orgCity.ifBlank { segment.cityFilterKey }
        val kmText = if (segment.lengthMeters > 0) String.format(Locale.US, "%.1f km", segment.lengthMeters / 1000.0) else ""
        listOf(routeText, cityText, kmText).filter { it.isNotBlank() }.joinToString(" • ")
    }

    val (statusLabel, statusColor, statusBg) = if (item.isActivelyInProgress) {
        Triple("Sedang Berjalan", Color(0xFFE65100), Color(0xFFFFF3E0))
    } else {
        Triple("Selesai", Color(0xFF2E7D32), Color(0xFFE8F5E9))
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenDetail),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, if (item.isActivelyInProgress) Color(0xFFFFCC80) else Color(0xFFE0E6ED)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (segment.isPinned) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = "Disematkan",
                            tint = Color(0xFFF57C00),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = segment.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF1E293B),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusBg
                ) {
                    Text(
                        text = statusLabel,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = statusColor,
                        maxLines = 1
                    )
                }
            }

            if (routeSummary.isNotBlank()) {
                Text(
                    text = routeSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF64748B),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0xFFE8F5E9)
                    ) {
                        Text(
                            text = "${item.completedPoles}/${item.totalPoles} Tiang",
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF2E7D32),
                            maxLines = 1
                        )
                    }

                    if (item.conflictPoles > 0) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFFFFEBEE)
                        ) {
                            Text(
                                text = "${item.conflictPoles} Konflik",
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFC62828),
                                maxLines = 1
                            )
                        }
                    }

                    if (item.pendingSyncPoles > 0) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFFFFF8E1)
                        ) {
                            Text(
                                text = "${item.pendingSyncPoles} Pending",
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFF57F17),
                                maxLines = 1
                            )
                        }
                    }
                }

                FilledTonalButton(
                    onClick = onResumeTagging,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(30.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color(0xFFE0F2F1),
                        contentColor = Color(0xFF00695C)
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = "Lanjut Tag",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
