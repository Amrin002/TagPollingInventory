package co.id.lintasarta.tagpollinginventory.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.outlined.AltRoute
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.id.lintasarta.tagpollinginventory.ui.screens.*
import co.id.lintasarta.tagpollinginventory.ui.theme.TelecomPrimary
import co.id.lintasarta.tagpollinginventory.ui.viewmodel.AppTab
import co.id.lintasarta.tagpollinginventory.ui.viewmodel.MainViewModel
import co.id.lintasarta.tagpollinginventory.ui.viewmodel.ScreenFlow

data class NavTabItem(
    val tab: AppTab,
    val label: String,
    val compactLabel: String = label,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector
)

@Composable
fun MainNavigationScreen(viewModel: MainViewModel) {
    val currentTab by viewModel.currentTab.collectAsState()
    val currentScreen by viewModel.currentScreen.collectAsState()

    val isSurveyorConfigured = remember { viewModel.isSurveyorNameConfigured() }
    var showSurveyorDialog by remember { mutableStateOf(!isSurveyorConfigured) }
    var surveyorInputName by remember { mutableStateOf("") }

    if (showSurveyorDialog) {
        val deviceModel = remember { viewModel.getDeviceModel() }
        AlertDialog(
            onDismissRequest = {
                showSurveyorDialog = false
            },
            icon = {
                Icon(
                    imageVector = Icons.Default.Badge,
                    contentDescription = null,
                    tint = TelecomPrimary,
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(
                    text = "Identitas Surveyor Lapangan",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Aplikasi ini berjalan mandiri tanpa login. Masukkan nama Anda agar tercatat resmi di Google Earth & file survei KMZ.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF455A64)
                    )
                    OutlinedTextField(
                        value = surveyorInputName,
                        onValueChange = { surveyorInputName = it },
                        label = { Text("Nama Lengkap Anda") },
                        placeholder = { Text("Contoh: Amrin Alamsyah") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFFF1F8E9),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFC8E6C9))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Smartphone, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Tipe Perangkat: $deviceModel",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF1B5E20)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (surveyorInputName.isNotBlank()) {
                            viewModel.updateSurveyorName(surveyorInputName)
                        }
                        showSurveyorDialog = false
                    },
                    enabled = surveyorInputName.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = TelecomPrimary)
                ) {
                    Text("Simpan & Mulai Survei")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSurveyorDialog = false }) {
                    Text("Lewati Dulu")
                }
            }
        )
    }

    val showBottomBar = currentScreen == ScreenFlow.TAB_ROOT
    val canGoBack = (currentScreen != ScreenFlow.TAB_ROOT && !(currentScreen == ScreenFlow.LOGIN && !viewModel.userSessionManager.hasActiveSession())) || (currentScreen == ScreenFlow.TAB_ROOT && currentTab != AppTab.DASHBOARD)

    // Intercept system/hardware back button or gesture to navigate back properly!
    BackHandler(enabled = canGoBack) {
        viewModel.navigateBack()
    }

    val navTabItems = remember {
        listOf(
            NavTabItem(
                tab = AppTab.DASHBOARD,
                label = "Dashboard",
                compactLabel = "Beranda",
                activeIcon = Icons.Filled.SpaceDashboard,
                inactiveIcon = Icons.Outlined.SpaceDashboard
            ),
            NavTabItem(
                tab = AppTab.SEGMENTS,
                label = "Segmen",
                activeIcon = Icons.AutoMirrored.Filled.AltRoute,
                inactiveIcon = Icons.AutoMirrored.Outlined.AltRoute
            ),
            NavTabItem(
                tab = AppTab.MAP,
                label = "Peta",
                activeIcon = Icons.Filled.Map,
                inactiveIcon = Icons.Outlined.Map
            ),
            NavTabItem(
                tab = AppTab.EXPORT,
                label = "Sync",
                activeIcon = Icons.Filled.CloudSync,
                inactiveIcon = Icons.Outlined.CloudSync
            ),
            NavTabItem(
                tab = AppTab.SETTINGS,
                label = "Pengaturan",
                compactLabel = "Setelan",
                activeIcon = Icons.Filled.Tune,
                inactiveIcon = Icons.Outlined.Tune
            )
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompactWidth = maxWidth < 360.dp
        val useNavRail = maxWidth >= 840.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (showBottomBar && useNavRail) {
                NavigationRail(
                    containerColor = Color.White,
                    contentColor = TelecomPrimary,
                    windowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                ) {
                    Spacer(modifier = Modifier.weight(1f))
                    navTabItems.forEach { item ->
                        val isSelected = currentTab == item.tab
                        val iconColor by animateColorAsState(
                            targetValue = if (isSelected) TelecomPrimary else Color(0xFF78909C),
                            animationSpec = tween(durationMillis = 200),
                            label = "railIconColor"
                        )
                        NavigationRailItem(
                            selected = isSelected,
                            onClick = { viewModel.switchTab(item.tab) },
                            icon = {
                                Icon(
                                    imageVector = if (isSelected) item.activeIcon else item.inactiveIcon,
                                    contentDescription = item.label,
                                    tint = iconColor,
                                    modifier = Modifier.size(24.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = item.label,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                                    color = if (isSelected) TelecomPrimary else Color(0xFF78909C)
                                )
                            },
                            colors = NavigationRailItemDefaults.colors(
                                indicatorColor = Color(0xFFE3F2FD),
                                selectedIconColor = TelecomPrimary,
                                unselectedIconColor = Color(0xFF78909C),
                                selectedTextColor = TelecomPrimary,
                                unselectedTextColor = Color(0xFF78909C)
                            )
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
                bottomBar = {
                    if (showBottomBar && !useNavRail) {
                        Surface(
                            shadowElevation = 12.dp,
                            color = Color.White,
                            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                        ) {
                            NavigationBar(
                                containerColor = Color.White,
                                contentColor = TelecomPrimary,
                                tonalElevation = 0.dp,
                                windowInsets = WindowInsets.navigationBars.union(
                                    WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
                                )
                            ) {
                                navTabItems.forEach { item ->
                                    val isSelected = currentTab == item.tab

                                    val scaleAnim by animateFloatAsState(
                                        targetValue = if (isSelected) (if (isCompactWidth) 1.08f else 1.15f) else 1.0f,
                                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                                        label = "iconScale"
                                    )

                                    val iconColor by animateColorAsState(
                                        targetValue = if (isSelected) TelecomPrimary else Color(0xFF78909C),
                                        animationSpec = tween(durationMillis = 200),
                                        label = "iconColor"
                                    )

                                    NavigationBarItem(
                                        selected = isSelected,
                                        onClick = { viewModel.switchTab(item.tab) },
                                        icon = {
                                            Icon(
                                                imageVector = if (isSelected) item.activeIcon else item.inactiveIcon,
                                                contentDescription = item.label,
                                                tint = iconColor,
                                                modifier = Modifier
                                                    .size(if (isCompactWidth) 22.dp else 24.dp)
                                                    .scale(scaleAnim)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = if (isCompactWidth) item.compactLabel else item.label,
                                                fontSize = if (isCompactWidth) 10.sp else 11.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                                                color = if (isSelected) TelecomPrimary else Color(0xFF78909C)
                                            )
                                        },
                                        colors = NavigationBarItemDefaults.colors(
                                            indicatorColor = Color(0xFFE3F2FD),
                                            selectedIconColor = TelecomPrimary,
                                            unselectedIconColor = Color(0xFF78909C),
                                            selectedTextColor = TelecomPrimary,
                                            unselectedTextColor = Color(0xFF78909C)
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .imePadding()
                ) {
            when (currentScreen) {
                ScreenFlow.TAB_ROOT -> {
                    when (currentTab) {
                        AppTab.DASHBOARD -> DashboardScreen(
                            viewModel = viewModel,
                            onContinueFieldWork = { viewModel.switchTab(AppTab.SEGMENTS) },
                            onViewProject = { viewModel.switchTab(AppTab.SEGMENTS) },
                            onCreateSegmentClick = { viewModel.switchTab(AppTab.SEGMENTS) },
                            onQuickTaggingClick = { viewModel.switchTab(AppTab.SEGMENTS) },
                            onSegmentClick = { segId -> viewModel.selectSegment(segId, navigateToDetail = true) },
                            onResumeTaggingClick = { segId -> viewModel.startQuickTaggingForSegment(segId) }
                        )
                        AppTab.SEGMENTS -> SegmentExplorerScreen(
                            viewModel = viewModel,
                            onSegmentSelected = { segId -> viewModel.selectSegment(segId, navigateToDetail = true) }
                        )
                        AppTab.MAP -> AreaOverviewMapScreen(
                            viewModel = viewModel,
                            onNavigateToSurvey = { segId -> viewModel.startQuickTaggingForSegment(segId) },
                            onNavigateToDetail = { segId -> viewModel.selectSegment(segId, navigateToDetail = true) }
                        )
                        AppTab.EXPORT -> ReviewExportSyncScreen(
                            viewModel = viewModel,
                            onNavigateToTagging = { segId -> viewModel.startQuickTaggingForSegment(segId) }
                        )
                        AppTab.SETTINGS -> SettingsScreen(
                            viewModel = viewModel,
                            onNavigateToCameraSettings = { viewModel.navigateTo(ScreenFlow.GEOTAG_CAMERA_SETTINGS) },
                            onNavigateToLogin = { viewModel.navigateTo(ScreenFlow.LOGIN) }
                        )
                    }
                }

                ScreenFlow.LOGIN -> LoginScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() }
                )

                ScreenFlow.CREATE_SEGMENT -> CreateSegmentScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() }
                )

                ScreenFlow.IMPORT_ROUTE, ScreenFlow.IMPORT_PREVIEW -> {
                    // Deprecated: Route import sudah tidak diperlukan karena 143 segmen MPO sudah preloaded
                    SegmentListScreen(
                        viewModel = viewModel,
                        onSegmentClick = { segmentId -> viewModel.selectSegment(segmentId) }
                    )
                }

                ScreenFlow.SEGMENT_DETAIL -> SegmentDetailScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() },
                    onStartTagging = { poleId -> viewModel.startTaggingPole(poleId) }
                )

                ScreenFlow.POLE_DETAIL -> PoleDetailScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() },
                    onRetagQuickTagging = { poleId -> viewModel.startQuickTaggingForTargetPole(poleId) },
                    onRetagPmSurvey = { poleId -> viewModel.startTaggingPole(poleId) },
                    onOpenInFieldMap = { poleId -> viewModel.startTaggingPole(poleId) }
                )

                ScreenFlow.FIELD_MAP -> FieldMapScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() },
                    onQuickTagClick = { poleId -> viewModel.startQuickTaggingForTargetPole(poleId) },
                    onTagThisPoleClick = { viewModel.proceedToGpsCapture() }
                )

                ScreenFlow.GPS_CAPTURE -> GpsCaptureScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() },
                    onContinueClick = { viewModel.navigateTo(ScreenFlow.POLE_INFO) }
                )

                ScreenFlow.POLE_INFO -> PoleInformationScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() },
                    onContinueClick = { viewModel.navigateTo(ScreenFlow.PHOTO_CAPTURE) }
                )

                ScreenFlow.PHOTO_CAPTURE -> PhotoCaptureScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() },
                    onSaveAndReview = { viewModel.navigateTo(ScreenFlow.REVIEW_POLE) }
                )

                ScreenFlow.REVIEW_POLE -> ReviewPoleScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() },
                    onSaveSuccess = { viewModel.navigateTo(ScreenFlow.SAVE_SUCCESS) }
                )

                ScreenFlow.SAVE_SUCCESS -> SaveSuccessScreen(
                    viewModel = viewModel,
                    onTagNextPole = { viewModel.prepareNextPoleTagging() },
                    onViewPole = { viewModel.navigateTo(ScreenFlow.INVENTORY_LIST, clearStack = true) },
                    onBackToSegment = { viewModel.navigateTo(ScreenFlow.SEGMENT_DETAIL, clearStack = true) }
                )

                ScreenFlow.INVENTORY_LIST -> PoleInventoryListScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() },
                    onPoleClick = { poleId -> viewModel.openPoleDetail(poleId) }
                )

                ScreenFlow.EXPORT_OPTIONS -> ExportCenterScreen(
                    viewModel = viewModel,
                    onViewHistoryClick = { viewModel.navigateTo(ScreenFlow.FILE_MANAGEMENT) }
                )

                ScreenFlow.EXPORT_PROGRESS -> ExportProgressScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() },
                    onOpenFolderClick = { viewModel.navigateTo(ScreenFlow.FILE_MANAGEMENT) }
                )

                ScreenFlow.FILE_MANAGEMENT -> FileManagementScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() }
                )

                ScreenFlow.GEOTAG_CAMERA_SETTINGS -> GeotagCameraSettingsScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.navigateBack() }
                )

                ScreenFlow.QUICK_TAGGING_SESSION -> QuickTaggingSessionScreen(
                    viewModel = viewModel,
                    onBackClick = { viewModel.exitQuickTagging() }
                )
            }
        }
            }
        }
    }
}
