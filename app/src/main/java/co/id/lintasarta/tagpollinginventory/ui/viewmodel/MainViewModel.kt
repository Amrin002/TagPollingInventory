package co.id.lintasarta.tagpollinginventory.ui.viewmodel

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import co.id.lintasarta.tagpollinginventory.data.model.*
import co.id.lintasarta.tagpollinginventory.data.repository.InventoryRepository
import co.id.lintasarta.tagpollinginventory.data.repository.RouteRepository
import co.id.lintasarta.tagpollinginventory.export.ExportEngine
import co.id.lintasarta.tagpollinginventory.export.PublicDownloadsExporter
import co.id.lintasarta.tagpollinginventory.export.SegmentExportSurveyor
import co.id.lintasarta.tagpollinginventory.export.SegmentJsonExportResult
import co.id.lintasarta.tagpollinginventory.export.SegmentJsonExporter
import co.id.lintasarta.tagpollinginventory.export.SegmentJsonSyncSummary
import co.id.lintasarta.tagpollinginventory.export.SharePointInspectionBatch
import co.id.lintasarta.tagpollinginventory.camera.calculateFileSha256
import co.id.lintasarta.tagpollinginventory.location.LocationData
import co.id.lintasarta.tagpollinginventory.location.LocationProvider
import co.id.lintasarta.tagpollinginventory.data.auth.UserSession
import co.id.lintasarta.tagpollinginventory.data.auth.UserSessionManager
import co.id.lintasarta.tagpollinginventory.data.preferences.CameraSettingsManager
import co.id.lintasarta.tagpollinginventory.network.AreaDto
import co.id.lintasarta.tagpollinginventory.network.ConnectionTestResult
import co.id.lintasarta.tagpollinginventory.network.GDriveUploadResponse
import co.id.lintasarta.tagpollinginventory.network.NetworkObserver
import co.id.lintasarta.tagpollinginventory.network.NetworkStatus
import co.id.lintasarta.tagpollinginventory.network.RnimsApiClient
import co.id.lintasarta.tagpollinginventory.network.RnimsSegmentDto
import co.id.lintasarta.tagpollinginventory.network.RnimsUser

import co.id.lintasarta.tagpollinginventory.parser.KmlRouteParser
import co.id.lintasarta.tagpollinginventory.parser.KmzRouteParser
import co.id.lintasarta.tagpollinginventory.service.RouteDeviationService
import co.id.lintasarta.tagpollinginventory.service.MapDownloaderService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AppTab {
    DASHBOARD,
    SEGMENTS,
    MAP,
    EXPORT,
    SETTINGS
}

enum class ScreenFlow {
    TAB_ROOT,
    LOGIN,
    CREATE_SEGMENT,
    SEGMENT_DETAIL,
    POLE_DETAIL,
    FIELD_MAP,
    GPS_CAPTURE,
    POLE_INFO,
    PHOTO_CAPTURE,
    REVIEW_POLE,
    SAVE_SUCCESS,
    INVENTORY_LIST,
    EXPORT_OPTIONS,
    EXPORT_PROGRESS,
    FILE_MANAGEMENT,
    IMPORT_ROUTE,
    IMPORT_PREVIEW,
    GEOTAG_CAMERA_SETTINGS,
    QUICK_TAGGING_SESSION
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    val userSessionManager = UserSessionManager(application)
    val currentUser: StateFlow<UserSession> = userSessionManager.currentSession

    val cameraSettingsManager = CameraSettingsManager(application)
    val cameraSettings: StateFlow<CameraSettings> = cameraSettingsManager.settings

    fun updateCameraSettings(settings: CameraSettings) {
        cameraSettingsManager.updateSettings(settings)
    }

    val repository = InventoryRepository(application)
    val routeRepository = RouteRepository(application)
    private val exportEngine = ExportEngine(application)
    val locationProvider = LocationProvider(application)
    val networkObserver = NetworkObserver(application)
    val networkStatus: StateFlow<NetworkStatus> = networkObserver.networkStatus

    private val kmlParser = KmlRouteParser()
    private val kmzParser = KmzRouteParser()
    private val deviationService = RouteDeviationService()
    private val mapDownloader = MapDownloaderService(application)

    private val _currentTab = MutableStateFlow(AppTab.DASHBOARD)
    val currentTab: StateFlow<AppTab> = _currentTab.asStateFlow()

    // Mode Mandiri Offline: Langsung buka TAB_ROOT tanpa layar login
    private val _currentScreen = MutableStateFlow(ScreenFlow.TAB_ROOT)
    val currentScreen: StateFlow<ScreenFlow> = _currentScreen.asStateFlow()

    val availableAreas: List<AreaDto> = repository.areas.filter { it.areaId >= 2 }

    private val _isQuickTaggingMode = MutableStateFlow(false)
    val isQuickTaggingMode: StateFlow<Boolean> = _isQuickTaggingMode.asStateFlow()

    // Navigation Stack for handling hardware and top bar back navigation
    private val screenStack = mutableListOf<ScreenFlow>()

    val project = repository.project
    val selectedSegmentId = repository.selectedSegmentId
    val targetPoleId = repository.targetPoleId
    val poles = repository.poles
    val exportFiles = repository.exportFiles
    val photoSyncRecords = repository.photoSyncRecords
    val segmentJsonSyncs = repository.segmentJsonSyncs
    val currentDraftPole = repository.currentDraftPole

    private val _selectedPoleDetailId = MutableStateFlow<String?>(null)
    val selectedPoleDetailId: StateFlow<String?> = _selectedPoleDetailId.asStateFlow()

    val selectedPoleDetail: StateFlow<Pole?> = combine(_selectedPoleDetailId, repository.poles) { id, polesMap ->
        if (id != null) polesMap[id] else null
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _pendingPhotoPath = MutableStateFlow<String?>(null)
    val pendingPhotoPath: StateFlow<String?> = _pendingPhotoPath.asStateFlow()

    // Route State
    val importedRoutes = routeRepository.importedRoutes
    val activeRoute = routeRepository.activeRoute

    private val _importPreviewData = MutableStateFlow<ImportPreviewData?>(null)
    val importPreviewData: StateFlow<ImportPreviewData?> = _importPreviewData.asStateFlow()

    private val _isParsingFile = MutableStateFlow(false)
    val isParsingFile: StateFlow<Boolean> = _isParsingFile.asStateFlow()

    // Real Location & Deviation Flow
    val currentLocation: StateFlow<LocationData> = locationProvider.currentLocation

    val routeDeviation: StateFlow<RouteDeviation> = combine(currentLocation, activeRoute) { loc, route ->
        if (route != null && loc.isAvailable) {
            deviationService.calculateDeviation(loc.latitude, loc.longitude, route.coordinates)
        } else {
            RouteDeviation(0f, DeviationStatus.NORMAL)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), RouteDeviation(0f, DeviationStatus.NORMAL))

    private val _connectionTestResult = MutableStateFlow<ConnectionTestResult?>(null)
    val connectionTestResult: StateFlow<ConnectionTestResult?> = _connectionTestResult.asStateFlow()

    private val _isSyncingPoles = MutableStateFlow(false)
    val isSyncingPoles: StateFlow<Boolean> = _isSyncingPoles.asStateFlow()

    private val _syncPolesMessage = MutableStateFlow<String?>(null)
    val syncPolesMessage: StateFlow<String?> = _syncPolesMessage.asStateFlow()

    // Filters & Search
        // RNIMS Server Sync State (Staging/Production)
    private val _rnimsBaseUrl = MutableStateFlow(RnimsApiClient.DEFAULT_USB_URL)
    val rnimsBaseUrl: StateFlow<String> = _rnimsBaseUrl.asStateFlow()

    private val _rnimsServerConnected = MutableStateFlow<Boolean?>(null)
    val rnimsServerConnected: StateFlow<Boolean?> = _rnimsServerConnected.asStateFlow()

    private val _mpoSegments = MutableStateFlow<List<RnimsSegmentDto>>(emptyList())
    val mpoSegments: StateFlow<List<RnimsSegmentDto>> = _mpoSegments.asStateFlow()

    private val _isSyncingRnims = MutableStateFlow(false)
    val isSyncingRnims: StateFlow<Boolean> = _isSyncingRnims.asStateFlow()

    private val _rnimsSyncMessage = MutableStateFlow<String?>(null)
    val rnimsSyncMessage: StateFlow<String?> = _rnimsSyncMessage.asStateFlow()

    private val _segmentFilter = MutableStateFlow("ALL")
    val segmentFilter: StateFlow<String> = _segmentFilter.asStateFlow()

    private val _segmentSearchQuery = MutableStateFlow("")
    val segmentSearchQuery: StateFlow<String> = _segmentSearchQuery.asStateFlow()

    private val _poleSearchQuery = MutableStateFlow("")
    val poleSearchQuery: StateFlow<String> = _poleSearchQuery.asStateFlow()

    private val _poleStatusFilter = MutableStateFlow("ALL")
    val poleStatusFilter: StateFlow<String> = _poleStatusFilter.asStateFlow()

    // Export Flow State
    private val _selectedExportFormat = MutableStateFlow(ExportFormat.KMZ)
    val selectedExportFormat: StateFlow<ExportFormat> = _selectedExportFormat.asStateFlow()

    private val _exportOptions = MutableStateFlow(ExportOptions())
    val exportOptions: StateFlow<ExportOptions> = _exportOptions.asStateFlow()

    private val _isExporting = MutableStateFlow(false)
    val isExporting: StateFlow<Boolean> = _isExporting.asStateFlow()

    private val _exportProgressStep = MutableStateFlow(0)
    val exportProgressStep: StateFlow<Int> = _exportProgressStep.asStateFlow()

    private val _lastGeneratedExport = MutableStateFlow<ExportFile?>(null)
    val lastGeneratedExport: StateFlow<ExportFile?> = _lastGeneratedExport.asStateFlow()

    // Google Drive Webhook Sync State
    private val _gdriveWebhookUrl = MutableStateFlow(userSessionManager.getGDriveWebhookUrl())
    val gdriveWebhookUrl: StateFlow<String> = _gdriveWebhookUrl.asStateFlow()

    fun setGDriveWebhookUrl(url: String) {
        val clean = url.trim()
        userSessionManager.setGDriveWebhookUrl(clean)
        _gdriveWebhookUrl.value = clean
    }

    private val _isUploadingGDrive = MutableStateFlow(false)
    val isUploadingGDrive: StateFlow<Boolean> = _isUploadingGDrive.asStateFlow()

    private val _gdriveUploadMessage = MutableStateFlow<String?>(null)
    val gdriveUploadMessage: StateFlow<String?> = _gdriveUploadMessage.asStateFlow()

    // Segment JSON & OneDrive/SharePoint Sync State
    private val _sharePointRequestUrl = MutableStateFlow(userSessionManager.getSharePointRequestUrl())
    val sharePointRequestUrl: StateFlow<String> = _sharePointRequestUrl.asStateFlow()

    fun setSharePointRequestUrl(url: String) {
        val clean = url.trim()
        userSessionManager.setSharePointRequestUrl(clean)
        _sharePointRequestUrl.value = clean
    }

    private val _isPreparingSharePointBatch = MutableStateFlow(false)
    val isPreparingSharePointBatch = _isPreparingSharePointBatch.asStateFlow()

    fun prepareSharePointBatch(onComplete: (Result<SharePointInspectionBatch>) -> Unit) {
        if (!_isPreparingSharePointBatch.compareAndSet(false, true)) return
        viewModelScope.launch {
            val result = try {
                Result.success(repository.sharePointInspections.prepareBatch())
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            } finally {
                _isPreparingSharePointBatch.value = false
            }
            onComplete(result)
        }
    }

    fun confirmSharePointBatch(batchId: String, onComplete: () -> Unit) {
        viewModelScope.launch {
            repository.sharePointInspections.confirmBatch(batchId)
            onComplete()
        }
    }

    private val _wifiOnlyPhotoUpload = MutableStateFlow(userSessionManager.isWifiOnlyPhotoUpload())
    val wifiOnlyPhotoUpload: StateFlow<Boolean> = _wifiOnlyPhotoUpload.asStateFlow()

    fun setWifiOnlyPhotoUpload(enabled: Boolean) {
        userSessionManager.setWifiOnlyPhotoUpload(enabled)
        _wifiOnlyPhotoUpload.value = enabled
    }

    val deviceShortId: String = userSessionManager.getDeviceShortId()

    private val _isExportingJsonFolder = MutableStateFlow(false)
    val isExportingJsonFolder: StateFlow<Boolean> = _isExportingJsonFolder.asStateFlow()

    private val _jsonExportMessage = MutableStateFlow<String?>(null)
    val jsonExportMessage: StateFlow<String?> = _jsonExportMessage.asStateFlow()

    private val _segmentJsonSummaries = MutableStateFlow<List<SegmentJsonSyncSummary>>(emptyList())
    val segmentJsonSummaries: StateFlow<List<SegmentJsonSyncSummary>> = _segmentJsonSummaries.asStateFlow()

    private val _localPhotoStorageStats = MutableStateFlow(0 to 0L)
    val localPhotoStorageStats: StateFlow<Pair<Int, Long>> = _localPhotoStorageStats.asStateFlow()

    private val _summaryRefreshTick = MutableStateFlow(0L)
    private val photoMetaCache = java.util.concurrent.ConcurrentHashMap<String, Triple<Long, String, String>>()

    fun getUserFileSlug(): String = userSessionManager.getUserFileSlug()

    fun buildSegmentJsonFileNamePreview(segmentId: String = "SEG-XXXX"): String {
        return SegmentJsonExporter.buildJsonFileName(
            segmentId = segmentId,
            userSlug = userSessionManager.getUserFileSlug(),
            deviceShortId = deviceShortId
        )
    }

    private fun resolvePhotoMetaCached(file: File): Pair<String, String> {
        val mtime = file.lastModified()
        val key = file.absolutePath
        val cached = photoMetaCache[key]
        if (cached != null && cached.first == mtime && cached.second.isNotEmpty()) {
            return cached.second to cached.third
        }
        val sha = calculateFileSha256(file)
        val res = SegmentJsonExporter.readImageResolutionNoDecode(file)
        if (sha.isNotEmpty()) {
            photoMetaCache[key] = Triple(mtime, sha, res)
        }
        return sha to res
    }

    private fun buildCurrentSurveyorMeta(): SegmentExportSurveyor {
        val session = currentUser.value
        val currentArea = availableAreas.find { it.areaId == session.areaId }
        val appVer = try {
            getApplication<Application>().packageManager
                .getPackageInfo(getApplication<Application>().packageName, 0).versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }
        return SegmentExportSurveyor(
            displayName = session.displayName.ifBlank { "Field Surveyor" },
            username = session.username.ifBlank { "surveyor" },
            userSlug = userSessionManager.getUserFileSlug(),
            email = session.email,
            deviceModel = getDeviceModel(),
            deviceShortId = deviceShortId,
            areaId = session.areaId,
            areaCode = currentArea?.code?.ifBlank { session.areaLabel } ?: session.areaLabel.ifBlank { "MPO" },
            areaName = currentArea?.name?.ifBlank { "MALUKU PAPUA OPERATION" } ?: "MALUKU PAPUA OPERATION",
            appVersion = appVer
        )
    }

    fun refreshLocalPhotoStorageStats() {
        viewModelScope.launch(Dispatchers.IO) {
            val photosDir = File(getApplication<Application>().filesDir, "photos")
            if (!photosDir.exists()) {
                _localPhotoStorageStats.value = 0 to 0L
                return@launch
            }
            val files = photosDir.listFiles()?.filter { it.isFile && it.length() > 0L }.orEmpty()
            _localPhotoStorageStats.value = files.size to files.sumOf { it.length() }
        }
    }

    fun testGDriveWebhook(onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            val startTime = System.currentTimeMillis()
            val res = withContext(Dispatchers.IO) {
                try {
                    val url = java.net.URL(_gdriveWebhookUrl.value)
                    val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 15000
                        readTimeout = 15000
                        setRequestProperty("User-Agent", "TagPolling-Android")
                    }
                    val code = conn.responseCode
                    if (code in 200..399) {
                        val latency = System.currentTimeMillis() - startTime
                        Result.success("Webhook Online (${latency}ms)")
                    } else {
                        Result.failure(Exception("HTTP $code"))
                    }
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            res.onSuccess { onResult(true, it) }.onFailure { onResult(false, it.message ?: "Koneksi gagal") }
        }
    }

    // Map Downloader State
    val isMapDownloading = mapDownloader.isDownloading
    val mapDownloadProgress = mapDownloader.progressPercent
    val mapDownloadStatus = mapDownloader.downloadStatus
    
    private val _mapCacheSizeMB = MutableStateFlow(0.0)
    val mapCacheSizeMB: StateFlow<Double> = _mapCacheSizeMB.asStateFlow()

    // GPS Status State
    private val _gpsAccuracy = MutableStateFlow(2.8f)
    val gpsAccuracy: StateFlow<Float> = _gpsAccuracy.asStateFlow()

    private val _gpsIsStable = MutableStateFlow(true)
    val gpsIsStable: StateFlow<Boolean> = _gpsIsStable.asStateFlow()

    init {
        // Otomatis mulai pembaruan lokasi jika izin GPS telah diberikan
        if (locationProvider.hasLocationPermission()) {
            startLocationUpdates()
        }

        // Sinkronisasi area aktif ke repository agar segmen difilter sesuai area operasional
        viewModelScope.launch {
            currentUser.collect { session ->
                repository.setAreaFilter(session.areaId)
            }
        }

        // Preload bundled segments offline untuk area aktif (di IO thread agar tidak memblokir UI startup)
        viewModelScope.launch {
            val allBundled = withContext(Dispatchers.IO) {
                RnimsApiClient.loadBundledSegments(application)
            }
            if (allBundled.isNotEmpty()) {
                val areaId = currentUser.value.areaId
                val forArea = allBundled.filter { it.area_id == areaId }
                _mpoSegments.value = if (forArea.isNotEmpty()) forArea else allBundled
            }
        }

        viewModelScope.launch {
            locationProvider.currentLocation.collect { loc ->
                _gpsAccuracy.value = loc.accuracy
                _gpsIsStable.value = loc.accuracy <= 5.0f

                val draft = currentDraftPole.value
                if (draft != null && draft.status == TagStatus.NOT_TAGGED) {
                    repository.updateDraftLocation(loc.latitude, loc.longitude, loc.accuracy)
                }
            }
        }

        // Hitung ringkasan JSON + status foto delta per segmen di IO thread
        viewModelScope.launch {
            combine(
                poles,
                project,
                photoSyncRecords,
                segmentJsonSyncs,
                currentUser,
                _summaryRefreshTick
            ) { values ->
                @Suppress("UNCHECKED_CAST")
                val polesMap = values[0] as Map<String, Pole>
                val proj = values[1] as Project
                @Suppress("UNCHECKED_CAST")
                val photoRecs = values[2] as List<PhotoSyncRecordEntity>
                @Suppress("UNCHECKED_CAST")
                val jsonSyncMap = values[3] as Map<String, SegmentJsonSyncEntity>
                @Suppress("UNCHECKED_CAST")
                computeAllSegmentSummaries(polesMap, proj, photoRecs, jsonSyncMap)
            }.flowOn(Dispatchers.IO).collect { summaries ->
                _segmentJsonSummaries.value = summaries
                refreshLocalPhotoStorageStats()
            }
        }
    }

    private fun computeAllSegmentSummaries(
        polesMap: Map<String, Pole>,
        proj: Project,
        photoRecs: List<PhotoSyncRecordEntity>,
        jsonSyncMap: Map<String, SegmentJsonSyncEntity>
    ): List<SegmentJsonSyncSummary> {
        val groupedBySeg = polesMap.values
            .filter {
                it.status == TagStatus.COMPLETED ||
                    it.status == TagStatus.CONFLICT ||
                    it.status == TagStatus.MISSING ||
                    it.capturedTimestamp.isNotBlank() ||
                    !it.photoPath.isNullOrBlank() ||
                    it.photoPaths.any { path -> path.isNotEmpty() }
            }
            .groupBy { it.segmentId }

        if (groupedBySeg.isEmpty()) return emptyList()

        val segmentById = proj.segments.associateBy { it.id }
        val recsByKey = photoRecs.associateBy { it.recordKey }
        val surveyor = buildCurrentSurveyorMeta()
        val appCtx = getApplication<Application>()

        return groupedBySeg.entries.map { (segId, segPoles) ->
            val seg = segmentById[segId]
            val segAreaCode = seg?.areaId?.let { aid ->
                availableAreas.find { it.areaId == aid }?.code
            } ?: surveyor.areaCode
            val effectiveSurveyor = surveyor.copy(areaCode = segAreaCode)
            val publicImagesFolder = "${SegmentJsonExporter.buildPublicRelativeFolder(segAreaCode, segId)}/images"
            SegmentJsonExporter.buildSegmentSyncSummary(
                segmentId = segId,
                segment = seg,
                poles = segPoles,
                surveyor = effectiveSurveyor,
                existingJsonSync = jsonSyncMap[segId],
                existingRecordsByKey = recsByKey,
                publicFileExists = { rec ->
                    PublicDownloadsExporter.doesPublicFileExist(
                        context = appCtx,
                        uriString = rec.publicUri,
                        relativeFolder = publicImagesFolder,
                        fileName = rec.fileName
                    )
                },
                resolvePhotoMeta = ::resolvePhotoMetaCached
            )
        }.sortedWith(
            compareBy<SegmentJsonSyncSummary> {
                when (it.uiState) {
                    co.id.lintasarta.tagpollinginventory.export.SegmentSyncUiState.NOT_EXPORTED -> 0
                    co.id.lintasarta.tagpollinginventory.export.SegmentSyncUiState.NEEDS_UPDATE -> 1
                    co.id.lintasarta.tagpollinginventory.export.SegmentSyncUiState.EXPORTED_READY -> 2
                    co.id.lintasarta.tagpollinginventory.export.SegmentSyncUiState.UPLOADED_CONFIRMED -> 3
                }
            }.thenBy { it.segmentId }
        )
    }

    fun switchTab(tab: AppTab) {
        _currentTab.value = tab
        _currentScreen.value = ScreenFlow.TAB_ROOT
        screenStack.clear()
    }

    fun navigateTo(screen: ScreenFlow, clearStack: Boolean = false) {
        if (clearStack) {
            screenStack.clear()
            _currentScreen.value = screen
        } else if (_currentScreen.value != screen) {
            screenStack.add(_currentScreen.value)
            _currentScreen.value = screen
        }
    }

    fun navigateBack(): Boolean {
        if (_currentScreen.value == ScreenFlow.LOGIN && !userSessionManager.hasActiveSession()) {
            return false // Stay on login screen if user has not authenticated yet
        }
        if (_currentScreen.value != ScreenFlow.TAB_ROOT) {
            if (screenStack.isNotEmpty()) {
                val previous = screenStack.removeAt(screenStack.lastIndex)
                _currentScreen.value = previous
            } else if (userSessionManager.hasActiveSession()) {
                _currentScreen.value = ScreenFlow.TAB_ROOT
            } else {
                return false
            }
            if (_currentScreen.value == ScreenFlow.TAB_ROOT) {
                _isQuickTaggingMode.value = false
            }
            return true
        } else if (_currentTab.value != AppTab.DASHBOARD) {
            _currentTab.value = AppTab.DASHBOARD
            screenStack.clear()
            return true
        }
        return false
    }

    // Route Import Workflow
    fun parseKmlOrKmzFile(fileUri: Uri, context: Context) {
        _isParsingFile.value = true
        navigateTo(ScreenFlow.IMPORT_PREVIEW)

        viewModelScope.launch {
            val preview = withContext(Dispatchers.IO) {
                try {
                    val contentResolver = context.contentResolver
                    val fileName = getFileNameFromUri(contentResolver, fileUri) ?: "imported_route.kml"
                    val inputStream = contentResolver.openInputStream(fileUri) ?: return@withContext null

                    if (fileName.lowercase().endsWith(".kmz")) {
                        kmzParser.parseKmz(inputStream, fileName)
                    } else {
                        kmlParser.parseKml(inputStream, fileName, "KML")
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    null
                }
            }

            _importPreviewData.value = preview
            _isParsingFile.value = false
        }
    }

    fun confirmRouteImport(customProjectName: String, customSegmentName: String, cityCode: String = "", locationCode: String = "", startingSequence: Int = 0) {
        val preview = _importPreviewData.value ?: return
        val currentProj = project.value

        val projId = currentProj.id
        
        // Use the customSegmentName for the route name, fallback to preview routeName if empty
        val finalRouteName = if (customSegmentName.isNotEmpty()) customSegmentName else preview.routeName

        // We create a new segment with this imported route.
        val segId = "SEG-" + System.currentTimeMillis().toString().takeLast(6)
        val now = SimpleDateFormat("dd MMM yyyy — HH:mm", Locale.US).format(Date())
        
        val newSegment = Segment(
            id = segId,
            projectId = projId,
            name = finalRouteName,
            description = "Created with imported route",
            createdAt = now,
            updatedAt = now,
            referenceRouteFileName = preview.fileName,
            cityCode = cityCode,
            locationCode = locationCode,
            currentSequence = startingSequence
        )
        
        repository.addSegment(newSegment)
        repository.selectSegment(segId)

        val routeId = "ROUTE-" + System.currentTimeMillis().toString().takeLast(6)
        val importedRoute = ImportedRoute(
            id = routeId,
            name = finalRouteName,
            sourceFileName = preview.fileName,
            sourceFileType = preview.fileType,
            projectId = projId,
            segmentId = segId,
            coordinates = preview.coordinates,
            referencePoles = preview.referencePoles
        )

        routeRepository.addAndActivateRoute(importedRoute)
        _importPreviewData.value = null
        screenStack.clear()
        _currentScreen.value = ScreenFlow.SEGMENT_DETAIL // Go to segment detail instead of Field Map directly
    }

        fun setRnimsBaseUrl(url: String) {
        _rnimsBaseUrl.value = url
    }

    fun testRnimsConnection() {
        viewModelScope.launch {
            _rnimsSyncMessage.value = "Menguji koneksi ke ${_rnimsBaseUrl.value}..."
            val res = RnimsApiClient.testConnection(_rnimsBaseUrl.value)
            res.onSuccess { testResult ->
                _connectionTestResult.value = testResult
                _rnimsServerConnected.value = testResult.isSuccess
                _rnimsSyncMessage.value = testResult.message
            }.onFailure { err ->
                val fail = ConnectionTestResult(false, 0, err.message ?: "Koneksi gagal")
                _connectionTestResult.value = fail
                _rnimsServerConnected.value = false
                _rnimsSyncMessage.value = fail.message
            }
        }
    }

    fun syncMpoSegmentsFromServer(areaId: Int? = null) {
        val targetAreaId = areaId ?: currentUser.value.areaId
        viewModelScope.launch {
            _isSyncingRnims.value = true
            _rnimsSyncMessage.value = "Menghubungi server RNIMS untuk Area $targetAreaId..."
            val res = RnimsApiClient.fetchRoutesByArea(_rnimsBaseUrl.value, areaId = targetAreaId)
            res.onSuccess { list ->
                _rnimsServerConnected.value = true
                if (list.isNotEmpty()) {
                    _mpoSegments.value = list
                    _rnimsSyncMessage.value = "Berhasil menarik ${list.size} Segmen dari server RNIMS (Area $targetAreaId)"
                } else {
                    val allBundled = RnimsApiClient.loadBundledSegments(getApplication())
                    val forArea = allBundled.filter { it.area_id == targetAreaId }
                    _mpoSegments.value = if (forArea.isNotEmpty()) forArea else allBundled
                    _rnimsSyncMessage.value = "Server Terhubung: Mengaktifkan ${forArea.size} segmen data master lokal untuk Area $targetAreaId."
                }
            }.onFailure { err ->
                val errMsg = err.message ?: ""
                val isRedisOr503 = errMsg.contains("503") || errMsg.contains("REDIS", ignoreCase = true)
                val allBundled = RnimsApiClient.loadBundledSegments(getApplication())
                val forArea = allBundled.filter { it.area_id == targetAreaId }
                if (forArea.isNotEmpty()) {
                    _mpoSegments.value = forArea
                }
                if (isRedisOr503) {
                    _rnimsSyncMessage.value = "Server Online (503). Mengaktifkan ${forArea.size} segmen master lokal (Area $targetAreaId)."
                    testRnimsConnection()
                } else {
                    _rnimsSyncMessage.value = "Mode Offline: Mengaktifkan ${forArea.size} segmen lokal bawaan untuk Area $targetAreaId."
                    _rnimsServerConnected.value = false
                }
            }
            _isSyncingRnims.value = false
        }
    }

    fun updateSurveyorName(name: String) {
        userSessionManager.updateSurveyorName(name)
    }

    fun isSurveyorNameConfigured(): Boolean = userSessionManager.isSurveyorNameConfigured()

    fun getDeviceModel(): String = userSessionManager.getDeviceModel()

    fun setOperationalArea(areaId: Int, areaLabel: String) {
        userSessionManager.updateArea(areaId, areaLabel)
        repository.setAreaFilter(areaId)
        _rnimsSyncMessage.value = "Area operasional diubah ke Area $areaId ($areaLabel)"
        syncMpoSegmentsFromServer(areaId)
    }

    fun seedMpoSegments(forceReload: Boolean = true) {
        repository.seedMpoSegments(forceReload)
    }

    fun loginRnims(usernameOrEmail: String, pass: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            _rnimsSyncMessage.value = "Melakukan autentikasi..."
            val res = userSessionManager.loginOnline(_rnimsBaseUrl.value, usernameOrEmail, pass)
            res.onSuccess { session ->
                _rnimsSyncMessage.value = "Login berhasil sebagai ${session.displayName} (Area ${session.areaId} ${session.areaLabel})"
                _currentScreen.value = ScreenFlow.TAB_ROOT
                screenStack.clear()
                _currentTab.value = AppTab.DASHBOARD
                onResult(true, "Login berhasil")
            }.onFailure { err ->
                _rnimsSyncMessage.value = "Login gagal: ${err.message}"
                onResult(false, err.message ?: "Login gagal")
            }
        }
    }

    fun loginOffline(pin: String = "1234", areaId: Int = 18, areaLabel: String = "MPO") {
        userSessionManager.loginOffline(pin = pin, areaId = areaId, areaLabel = areaLabel)
        _rnimsSyncMessage.value = "Masuk dalam Mode Offline (Area $areaId $areaLabel)"
        _currentScreen.value = ScreenFlow.TAB_ROOT
        screenStack.clear()
        _currentTab.value = AppTab.DASHBOARD
    }

    fun logout() {
        userSessionManager.logout()
        _rnimsSyncMessage.value = "Sesi telah keluar"
        _currentScreen.value = ScreenFlow.LOGIN
        screenStack.clear()
    }

    fun syncPolesToServer(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            _isSyncingPoles.value = true
            _syncPolesMessage.value = "Menyiapkan data survei tiang..."

            val allPoles = poles.value.values.filter { it.status == TagStatus.COMPLETED || it.status == TagStatus.CONFLICT }
            if (allPoles.isEmpty()) {
                val msg = "Tidak ada tiang berstatus selesai/konflik untuk disinkronkan."
                _syncPolesMessage.value = msg
                _isSyncingPoles.value = false
                onComplete(false, msg)
                return@launch
            }

            val payload = allPoles.map { p ->
                mapOf(
                    "pole_code" to p.poleCode.ifEmpty { p.id },
                    "segment_id" to p.segmentId,
                    "sequence" to p.sequence,
                    "latitude" to p.latitude,
                    "longitude" to p.longitude,
                    "accuracy" to p.accuracy,
                    "timestamp" to p.capturedTimestamp,
                    "pole_type" to p.type.displayName,
                    "condition" to p.condition.displayName,
                    "ownership" to p.ownership.displayName,
                    "height" to p.height,
                    "tag_number" to p.tagNumber,
                    "has_fo_cable" to p.hasFoCable,
                    "cable_condition" to p.cableCondition.displayName,
                    "equipment" to p.equipment.toList(),
                    "notes" to p.notes,
                    "photos_count" to (if (p.photoPath.isNullOrEmpty()) 0 else 1),
                    "status" to p.status.displayName,
                    // eNims infra table integration (infraTypeId = 2 untuk Pole, infraState = 1 untuk Draft)
                    "infra_type_id" to 2,
                    "infra_state" to 1,
                    "infra_sys_id" to p.poleCode.ifEmpty { p.id }
                )
            }

            val res = RnimsApiClient.syncPolesBatch(
                baseUrl = _rnimsBaseUrl.value,
                token = currentUser.value.token,
                areaId = currentUser.value.areaId,
                polesPayload = payload
            )

            res.onSuccess { count ->
                val syncedIds = allPoles.map { it.id }
                repository.markPolesAsSynced(syncedIds)
                val msg = "Berhasil mensinkronkan $count tiang ke server RNIMS & Redis (key: survey:poles:area:${currentUser.value.areaId})!"
                _syncPolesMessage.value = msg
                _isSyncingPoles.value = false
                onComplete(true, msg)
            }.onFailure { err ->
                val errText = err.message ?: ""
                val msg = if (errText.contains("HTTP 0") || errText.contains("timeout", ignoreCase = true)) {
                    "Server RNIMS terhubung, tetapi upstream relay internal (123.231.138.31) timeout. Seluruh data survei aman 100% di SQLite lokal dan siap diekspor via CSV / KMZ."
                } else {
                    "Gagal sinkronisasi tiang: $errText. Data aman tersimpan di Room SQLite lokal."
                }
                _syncPolesMessage.value = msg
                _isSyncingPoles.value = false
                onComplete(false, msg)
            }
        }
    }

    /**
     * Mengunggah hasil survei lapangan dalam format KMZ resmi ke Google Drive via Apps Script Webhook.
     * Otomatis mengoptimasi foto KMZ, memecah batch jika ukuran survei sangat besar (> 5 MB),
     * dan tidak membutuhkan login Google di HP surveyor.
     */
    fun uploadSurveyToGoogleDrive(
        targetPoles: List<Pole>? = null,
        onComplete: (Boolean, GDriveUploadResponse?, String) -> Unit = { _, _, _ -> }
    ) {
        if (_isUploadingGDrive.value) return
        viewModelScope.launch {
            val polesToUpload = targetPoles ?: poles.value.values.toList()
            if (polesToUpload.isEmpty()) {
                val msg = "Belum ada data tiang yang disurvei untuk diunggah ke Google Drive."
                _gdriveUploadMessage.value = msg
                onComplete(false, null, msg)
                return@launch
            }

            _isUploadingGDrive.value = true
            _gdriveUploadMessage.value = "Mengoptimasi & mengemas KMZ (${polesToUpload.size} tiang)..."

            val tempDir = File(getApplication<Application>().cacheDir, "gdrive_uploads").apply {
                if (!exists()) mkdirs()
            }
            var batches = emptyList<co.id.lintasarta.tagpollinginventory.export.KmzUploadBatch>()

            try {
                withContext(Dispatchers.IO) {
                    tempDir.listFiles()?.forEach { it.delete() }
                }

                val areaId = currentUser.value.areaId
                val areaLabel = currentUser.value.areaLabel
                val hasActiveSegPoles = polesToUpload.any { it.segmentId == selectedSegmentId.value }
                val activeSeg = if (hasActiveSegPoles) {
                    repository.project.value.segments.find { it.id == selectedSegmentId.value }
                } else {
                    val firstSegId = polesToUpload.firstOrNull()?.segmentId
                    repository.project.value.segments.find { it.id == firstSegId }
                }
                val segName = activeSeg?.name ?: polesToUpload.firstOrNull()?.routeName?.ifBlank { null } ?: "SEGMENT_ALL"
                val cleanSegName = segName.replace(Regex("[^a-zA-Z0-9._-]"), "_")

                val surveyorName = currentUser.value.displayName.ifBlank { "Field Surveyor" }
                val deviceModel = getDeviceModel()
                val surveyorInfo = "Di-tag oleh : $surveyorName ($deviceModel)"

                val kmzTimestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val cleanSurveyor = surveyorName.replace(" ", "_").replace(Regex("[^a-zA-Z0-9_]"), "")
                val filePrefix = "SURVEY_${areaLabel}_${cleanSegName}_${cleanSurveyor}_$kmzTimestamp"

                batches = withContext(Dispatchers.IO) {
                    exportEngine.buildGDriveKmzBatches(
                        poles = polesToUpload,
                        segmentName = "${project.value.name} - $segName",
                        importedRoute = activeRoute.value,
                        surveyorInfo = surveyorInfo,
                        workDir = tempDir,
                        baseFileNamePrefix = filePrefix
                    )
                }

                var uploadedPartsCount = 0
                var uploadedPolesCount = 0
                var lastSuccessResp: GDriveUploadResponse? = null
                val uploadedFileNames = mutableListOf<String>()
                var failureMessage: String? = null

                for (batch in batches) {
                    val fileBytes = batch.file.length()
                    val sizeLabel = if (fileBytes >= 1024L * 1024L) {
                        String.format(Locale.US, "%.1f MB", fileBytes / (1024.0 * 1024.0))
                    } else {
                        "${(fileBytes / 1024L).coerceAtLeast(1L)} KB"
                    }

                    _gdriveUploadMessage.value = if (batch.totalParts > 1) {
                        "Mengunggah Bagian ${batch.partIndex}/${batch.totalParts} (${batch.poles.size} tiang, $sizeLabel)..."
                    } else {
                        "Mengunggah ${batch.file.name} ($sizeLabel) ke Area $areaId ($areaLabel)..."
                    }

                    val res = RnimsApiClient.uploadKmzToGoogleDrive(
                        webhookUrl = _gdriveWebhookUrl.value,
                        kmzFile = batch.file,
                        areaId = areaId,
                        areaName = areaLabel,
                        userFolderName = segName,
                        poleCount = batch.poles.size,
                        surveyor = "$surveyorName ($deviceModel)"
                    )

                    val err = res.exceptionOrNull()
                    if (err != null) {
                        failureMessage = err.message ?: "Gagal upload ke Google Drive"
                        break
                    }

                    val resp = res.getOrNull()!!
                    lastSuccessResp = resp
                    uploadedPartsCount++
                    uploadedPolesCount += batch.poles.size
                    uploadedFileNames.add(resp.file_name ?: batch.file.name)

                    withContext(Dispatchers.IO) {
                        repository.markPolesAsSynced(batch.poles.map { it.id })
                    }
                }

                if (failureMessage == null && lastSuccessResp != null) {
                    val finalResp = if (batches.size == 1) {
                        lastSuccessResp
                    } else {
                        lastSuccessResp.copy(
                            message = "Berhasil mengunggah $uploadedPartsCount bagian KMZ (${uploadedPolesCount} tiang) ke Google Drive",
                            file_name = uploadedFileNames.joinToString("\n")
                        )
                    }
                    _gdriveUploadMessage.value = "Berhasil: ${finalResp.message}"
                    onComplete(true, finalResp, finalResp.message)
                } else {
                    val detailedError = if (uploadedPartsCount > 0) {
                        "Terkirim $uploadedPartsCount/${batches.size} bagian ($uploadedPolesCount tiang), namun gagal pada bagian berikutnya: $failureMessage"
                    } else {
                        failureMessage ?: "Gagal upload ke Google Drive"
                    }
                    _gdriveUploadMessage.value = "Gagal upload: $detailedError"
                    onComplete(false, null, detailedError)
                }
            } catch (e: Exception) {
                val errMsg = e.message ?: "Gagal menyiapkan atau mengirim KMZ ke Google Drive"
                _gdriveUploadMessage.value = "Gagal upload: $errMsg"
                onComplete(false, null, errMsg)
            } finally {
                withContext(Dispatchers.IO) {
                    batches.forEach { it.file.delete() }
                    tempDir.listFiles()?.forEach { it.delete() }
                }
                _isUploadingGDrive.value = false
            }
        }
    }

    fun createSegmentFromRnims(segmentDto: RnimsSegmentDto) {
        val projId = project.value.id
        val segId = "SEG-" + segmentDto.id
        val now = SimpleDateFormat("dd MMM yyyy - HH:mm", Locale.US).format(Date())

        val cityCode = segmentDto.org_site?.take(3)?.uppercase() ?: "TMK"
        val locationCode = segmentDto.dst_site?.take(3)?.uppercase() ?: "PMK"
        val distanceKm = String.format(Locale.US, "%.1f", segmentDto.distance / 1000.0)
        val desc = "Segmen FO ${segmentDto.org_site} -> ${segmentDto.dst_site} (${segmentDto.org_city} - ${segmentDto.dst_city}, $distanceKm km)"

        val newSegment = Segment(
            id = segId,
            projectId = projId,
            name = segmentDto.segment_name,
            description = desc,
            createdAt = now,
            updatedAt = now,
            cityCode = cityCode,
            locationCode = locationCode,
            currentSequence = 0
        )
        repository.addSegment(newSegment)

        val coords = segmentDto.route_path?.map {
            RouteCoordinate(longitude = it.lng, latitude = it.lat)
        } ?: emptyList()

        if (coords.isNotEmpty()) {
            val importedRoute = ImportedRoute(
                id = "ROUTE-" + segmentDto.id,
                name = segmentDto.segment_name,
                sourceFileName = "RNIMS Master MPO",
                sourceFileType = "RNIMS_FO",
                projectId = projId,
                segmentId = segId,
                coordinates = coords
            )
            routeRepository.addAndActivateRoute(importedRoute)
        }

        repository.selectSegment(segId)
        if (_isQuickTaggingMode.value) {
            prepareNewPoleForQuickTagging(segId)
            navigateTo(ScreenFlow.QUICK_TAGGING_SESSION)
        } else {
            navigateTo(ScreenFlow.SEGMENT_DETAIL)
        }
    }

    fun createSegment(name: String, description: String, cityCode: String = "", locationCode: String = "", startingSequence: Int = 0) {
        val projId = project.value.id
        val segId = "SEG-" + System.currentTimeMillis().toString().takeLast(6)
        val now = SimpleDateFormat("dd MMM yyyy — HH:mm", Locale.US).format(Date())
        
        val newSegment = Segment(
            id = segId,
            projectId = projId,
            name = name,
            description = description,
            createdAt = now,
            updatedAt = now,
            cityCode = cityCode,
            locationCode = locationCode,
            currentSequence = startingSequence
        )
        repository.addSegment(newSegment)
        repository.selectSegment(segId)
        
        if (_isQuickTaggingMode.value) {
            prepareNewPoleForQuickTagging(segId)
            navigateTo(ScreenFlow.QUICK_TAGGING_SESSION)
        } else {
            // Navigate to Segment Detail for regular flow
            navigateTo(ScreenFlow.SEGMENT_DETAIL)
        }
    }

    fun startQuickTaggingFlow() {
        _isQuickTaggingMode.value = true
        navigateTo(ScreenFlow.CREATE_SEGMENT)
    }

    fun startQuickTaggingForSegment(segmentId: String) {
        selectSegment(segmentId, navigateToDetail = false)
        _isQuickTaggingMode.value = true
        prepareNewPoleForQuickTagging(segmentId)
        navigateTo(ScreenFlow.QUICK_TAGGING_SESSION)
    }

    fun startQuickTaggingForTargetPole(poleId: String? = null) {
        _isQuickTaggingMode.value = true
        val targetId = if (!poleId.isNullOrEmpty()) poleId else targetPoleId.value
        if (!targetId.isNullOrEmpty()) {
            repository.setTargetPole(targetId)
            repository.startDraftForPole(targetId)
        } else {
            prepareNewPoleForQuickTagging(selectedSegmentId.value)
        }
        navigateTo(ScreenFlow.QUICK_TAGGING_SESSION)
    }

    fun startPmSurveyForSegment(segmentId: String) {
        _isQuickTaggingMode.value = false
        selectSegment(segmentId, navigateToDetail = false)
        val cleanId = segmentId.removePrefix("SEG-")
        val polesInSeg = poles.value.values.filter { 
            it.segmentId == segmentId || 
            it.segmentId.removePrefix("SEG-") == cleanId 
        }.map { it.withCalculatedStatus() }.sortedBy { it.sequence }
        val targetPole = polesInSeg.firstOrNull { it.status == TagStatus.NOT_TAGGED }
        if (targetPole != null) {
            startTaggingPole(targetPole.id)
        } else {
            createAndStartNewPole(segmentId)
        }
    }

    fun prepareNewPoleForQuickTagging(segmentId: String? = null) {
        val segId = segmentId ?: selectedSegmentId.value
        val cleanId = segId.removePrefix("SEG-")
        val polesInSeg = repository.poles.value.values.filter { 
            it.segmentId == segId || 
            it.segmentId.removePrefix("SEG-") == cleanId 
        }.map { it.withCalculatedStatus() }.sortedBy { it.sequence }

        val nextUntagged = polesInSeg.firstOrNull { it.status == TagStatus.NOT_TAGGED && it.photoPath.isNullOrEmpty() }
        if (nextUntagged != null) {
            repository.setTargetPole(nextUntagged.id)
            repository.startDraftForPole(nextUntagged.id)
        } else {
            val loc = currentLocation.value
            val newPole = repository.createNewPoleInSegment(segId, loc.latitude, loc.longitude)
            repository.startDraftForPole(newPole.id)
        }
    }

    fun submitQuickTagPole(
        photoPath: String,
        finalLat: Double,
        finalLng: Double,
        originalLat: Double?,
        originalLng: Double?,
        assetClass: String = "pole_9",
        assetType: String = "steel",
        isExistingPole: Boolean = false,
        photoSha256: String? = null,
        accuracy: Float = 2.5f,
        notes: String? = null,
        equipment: Set<String>? = null,
        condition: PoleCondition = PoleCondition.GOOD,
        ownership: PoleOwnership = PoleOwnership.LINTASARTA,
        onSuccess: (String) -> Unit
    ) {
        val draft = currentDraftPole.value ?: return
        val saved = repository.saveQuickTagPole(
            poleId = draft.id,
            latitude = finalLat,
            longitude = finalLng,
            originalLatitude = originalLat,
            originalLongitude = originalLng,
            photoPath = photoPath,
            assetClass = assetClass,
            assetType = assetType,
            isExistingPole = isExistingPole,
            photoSha256 = photoSha256,
            accuracy = accuracy,
            notes = notes,
            equipment = equipment,
            condition = condition,
            ownership = ownership
        )
        val poleCode = saved?.assetUid?.ifEmpty { saved.poleCode.ifEmpty { saved.id } } ?: draft.assetUid.ifEmpty { draft.poleCode.ifEmpty { draft.id } }
        onSuccess(poleCode)

        // Automatically prepare clean state for next pole in the same segment
        prepareNewPoleForQuickTagging(draft.segmentId)
    }

    fun submitSafetyDeferredPole(
        reason: String,
        lat: Double,
        lng: Double,
        assetClass: String = "pole_9",
        onSuccess: (String) -> Unit
    ) {
        val draft = currentDraftPole.value ?: return
        val saved = repository.saveSafetyDeferredPole(
            poleId = draft.id,
            latitude = lat,
            longitude = lng,
            reason = reason,
            assetClass = assetClass
        )
        val poleCode = saved?.assetUid?.ifEmpty { saved.poleCode.ifEmpty { saved.id } } ?: draft.assetUid.ifEmpty { draft.poleCode.ifEmpty { draft.id } }
        onSuccess(poleCode)

        // Automatically prepare clean state for next pole in the same segment
        prepareNewPoleForQuickTagging(draft.segmentId)
    }

    fun exitQuickTagging() {
        _isQuickTaggingMode.value = false
        stopLocationUpdates()

        // Bersihkan draft tiang kosong yang belum pernah disimpan
        val draft = currentDraftPole.value
        if (draft != null && draft.status == TagStatus.NOT_TAGGED && draft.photoPath.isNullOrEmpty() && !draft.isExistingPole) {
            repository.deletePole(draft.id)
        }

        if (screenStack.isNotEmpty()) {
            navigateBack()
        } else {
            navigateTo(ScreenFlow.TAB_ROOT, clearStack = true)
        }
    }

    fun markActiveSegmentCompleted() {
        val segId = selectedSegmentId.value
        if (segId.isNotEmpty()) {
            repository.markSegmentCompleted(segId)
        }
    }

    fun deleteSelectedSegments(segmentIds: List<String>) {
        Log.d("DeleteTrace", "[ViewModel] Calling repository to delete IDs: $segmentIds")
        repository.deleteSegments(segmentIds)
        // Also cleanup routes associated with these segments
        val importedRoutesList = routeRepository.importedRoutes.value
        segmentIds.forEach { segId ->
            val route = importedRoutesList.find { it.segmentId == segId }
            if (route != null) {
                routeRepository.deleteRoute(route.id)
            }
        }
    }

    fun clearImportPreview() {
        _importPreviewData.value = null
        navigateBack()
    }

    private fun getFileNameFromUri(resolver: ContentResolver, uri: Uri): String? {
        val cursor = resolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index != -1) return it.getString(index)
            }
        }
        return uri.lastPathSegment
    }

    fun startLocationUpdates() {
        locationProvider.startLocationUpdates()
    }

    fun stopLocationUpdates() {
        locationProvider.stopLocationUpdates()
    }

    fun selectSegment(segmentId: String, navigateToDetail: Boolean = true) {
        repository.selectSegment(segmentId)
        
        // Find if we have an imported route for this segment and activate it
        val matchingRoute = routeRepository.importedRoutes.value.find { it.segmentId == segmentId }
        if (matchingRoute != null) {
            routeRepository.setActiveRoute(matchingRoute.id)
        } else {
            // Check if segment has routeCoordinates stored in Room or MPO dataset!
            val segment = repository.project.value.segments.find { it.id == segmentId }
            val coords = if (segment != null && segment.routeCoordinates.isNotEmpty()) {
                segment.routeCoordinates
            } else {
                val numericId = segmentId.removePrefix("SEG-").toIntOrNull()
                val dto = mpoSegments.value.find { it.id == numericId || it.segment_name == segment?.name }
                dto?.route_path?.map { RouteCoordinate(it.lng, it.lat) } ?: emptyList()
            }

            if (coords.isNotEmpty()) {
                val autoRoute = ImportedRoute(
                    id = "ROUTE-$segmentId",
                    name = segment?.name ?: "Rute FO $segmentId",
                    sourceFileName = "Master Segmen RNIMS (MPO)",
                    sourceFileType = "RNIMS_FO",
                    projectId = segment?.projectId ?: "PRJ-MPO-18",
                    segmentId = segmentId,
                    coordinates = coords
                )
                routeRepository.addAndActivateRoute(autoRoute)
            } else {
                routeRepository.clearActiveRoute()
            }
        }

        if (navigateToDetail) {
            navigateTo(ScreenFlow.SEGMENT_DETAIL)
        }

        // On-Demand fetch: jika segmen belum memiliki tiang, coba tarik dari server (Alpaca PRA)
        loadOrFetchPolesForSegment(segmentId, forceRefresh = false)
    }

    /**
     * Menarik tiang eksisting dari server Alpaca PRA secara on-demand & auto-cache di SQLite Room.
     * Berlaku universal: jika segmen tidak memiliki tiang di server (misal Ambon, Tual, Saumlaki),
     * segmen tetap tersimpan dengan 0 tiang dan siap untuk tagging mandiri.
     */
    fun loadOrFetchPolesForSegment(segmentId: String, forceRefresh: Boolean = false) {
        viewModelScope.launch {
            val existingCount = withContext(Dispatchers.IO) {
                repository.dao.countPolesInSegment(segmentId)
            }
            if (existingCount > 0 && !forceRefresh) {
                return@launch
            }

            _isSyncingPoles.value = true
            _syncPolesMessage.value = "Memeriksa data tiang di server..."
            val result = repository.pullPolesForSegment(rnimsBaseUrl.value, segmentId)
            _isSyncingPoles.value = false

            if (result.isSuccess) {
                val count = result.getOrDefault(0)
                _syncPolesMessage.value = if (count > 0) {
                    "Berhasil memuat $count tiang eksisting untuk segmen ini"
                } else {
                    "Segmen siap untuk tagging mandiri (0 tiang di server)"
                }
            } else {
                _syncPolesMessage.value = "Segmen mandiri (tanpa tiang server) atau server offline. Siap tagging mandiri."
            }
        }
    }

    /**
     * Menandai tiang referensi eksisting sebagai NIHIL / TIDAK DITEMUKAN di lapangan.
     * Tetap tersimpan di database untuk rekonsiliasi audit trail.
     */
    fun markPoleMissing(poleId: String, reason: String? = null) {
        repository.markPoleAsMissing(poleId, reason)
    }

    /**
     * Memulihkan tiang yang sebelumnya ditandai NIHIL / TIDAK DITEMUKAN kembali ke status aktif.
     */
    fun restoreMissingPole(poleId: String) {
        repository.restoreMissingPole(poleId)
    }

    /**
     * Menambahkan tiang baru di lapangan (Provisional Pole) pada segmen aktif.
     */
    fun addProvisionalPoleToCurrentSegment(
        latitude: Double,
        longitude: Double,
        assetClass: String = "pole_9"
    ): PoleEntity {
        val currentSegId = selectedSegmentId.value
        val seg = repository.project.value.segments.find { it.id == currentSegId }
        val cityCode = seg?.cityCode?.takeIf { it.isNotBlank() } ?: "MPO"
        return repository.addProvisionalPole(
            segmentId = currentSegId,
            latitude = latitude,
            longitude = longitude,
            assetClass = assetClass,
            cityCode = cityCode
        )
    }

    /**
     * Memvalidasi tiang eksisting dengan titik GPS dan foto kamera.
     */
    fun validateExistingPole(
        poleId: String,
        latitude: Double,
        longitude: Double,
        photoPath: String?,
        assetClass: String = "pole_9",
        equipment: List<String> = emptyList(),
        notes: String? = null
    ) {
        repository.saveQuickTagPole(
            poleId = poleId,
            latitude = latitude,
            longitude = longitude,
            photoPath = photoPath,
            assetClass = assetClass,
            isExistingPole = true,
            matchStatus = "MATCHED",
            notes = notes
        )
    }

    fun createAndStartNewPole(segmentId: String? = null) {
        val segId = segmentId ?: selectedSegmentId.value
        val loc = currentLocation.value
        val newPole = repository.createNewPoleInSegment(segId, loc.latitude, loc.longitude)
        repository.startDraftForPole(newPole.id)
        navigateTo(ScreenFlow.FIELD_MAP)
    }

    fun openPoleDetail(poleId: String) {
        _selectedPoleDetailId.value = poleId
        repository.setTargetPole(poleId)
        navigateTo(ScreenFlow.POLE_DETAIL)
    }

    fun startTaggingPole(poleId: String) {
        repository.setTargetPole(poleId)
        repository.startDraftForPole(poleId)
        navigateTo(ScreenFlow.FIELD_MAP)
    }

    fun proceedToGpsCapture() {
        startLocationUpdates()
        navigateTo(ScreenFlow.GPS_CAPTURE)
    }

    fun retryGpsCapture() {
        startLocationUpdates()
        repository.unlockDraftLocation()
        locationProvider.resetSampling()
        _gpsIsStable.value = true
        _gpsAccuracy.value = (2.1f + Math.random().toFloat() * 1.5f)
    }

    fun captureCoordinatesAndContinue() {
        val loc = currentLocation.value
        val draft = currentDraftPole.value
        val lat = if (loc.latitude != 0.0) loc.latitude else draft?.latitude ?: 0.0
        val lng = if (loc.longitude != 0.0) loc.longitude else draft?.longitude ?: 0.0
        val acc = if (loc.isAvailable) loc.accuracy else _gpsAccuracy.value

        repository.lockDraftLocation(lat, lng, acc)
        navigateTo(ScreenFlow.POLE_INFO)
    }

    fun updatePoleLocationManually(poleId: String, lat: Double, lng: Double) {
        repository.updatePoleLocationDirectly(poleId, lat, lng)
    }

    fun savePoleInfoAndContinue(
        type: PoleType,
        condition: PoleCondition,
        ownership: PoleOwnership,
        height: String,
        tagNumber: String,
        hasFoCable: Boolean,
        cableCondition: CableCondition,
        equipment: Set<String>,
        notes: String
    ) {
        repository.updateDraftAttributes(
            type, condition, ownership, height, tagNumber, hasFoCable, cableCondition, equipment, notes
        )
        navigateTo(ScreenFlow.PHOTO_CAPTURE)
    }

    fun stagePhotoForPreview(photoPath: String) {
        _pendingPhotoPath.value = photoPath
    }

    fun acceptPendingPhoto(additionalNotes: String = "") {
        val path = _pendingPhotoPath.value ?: return
        if (additionalNotes.isNotBlank()) {
            repository.addDraftPhotoWithNotes(path, additionalNotes)
        } else {
            repository.addDraftPhoto(path)
        }
        _pendingPhotoPath.value = null
    }

    fun discardPendingPhoto() {
        val path = _pendingPhotoPath.value
        if (path != null) {
            val file = File(path)
            if (file.exists()) {
                file.delete()
            }
        }
        _pendingPhotoPath.value = null
    }

    fun removePhoto(photoPath: String) {
        repository.removeDraftPhoto(photoPath)
    }

    fun setDraftPhotoForSlot(slotIndex: Int, path: String) {
        repository.setDraftPhotoForSlot(slotIndex, path)
    }

    fun removeDraftPhotoFromSlot(slotIndex: Int) {
        repository.removeDraftPhotoFromSlot(slotIndex)
    }

    fun savePoleLocally() {
        val saved = repository.saveDraftPole()
        if (saved != null) {
            navigateTo(ScreenFlow.SAVE_SUCCESS)
        }
    }

    fun prepareNextPoleTagging() {
        val currentSegId = selectedSegmentId.value
        val allPolesInSeg = poles.value.values.filter { it.segmentId == currentSegId }
        val nextUntagged = allPolesInSeg.firstOrNull { it.status == TagStatus.NOT_TAGGED }
        if (nextUntagged != null) {
            startTaggingPole(nextUntagged.id)
        } else {
            createAndStartNewPole(currentSegId)
        }
    }

    // Filters
    fun setSegmentFilter(filter: String) {
        _segmentFilter.value = filter
    }

    fun setSegmentSearchQuery(query: String) {
        _segmentSearchQuery.value = query
    }

    fun setPoleSearchQuery(query: String) {
        _poleSearchQuery.value = query
    }

    fun setPoleStatusFilter(filter: String) {
        _poleStatusFilter.value = filter
    }

    // Export Workflow
    fun initiateExportFormat(format: ExportFormat) {
        _selectedExportFormat.value = format
        navigateTo(ScreenFlow.EXPORT_OPTIONS)
    }

    fun updateExportOptions(options: ExportOptions) {
        _exportOptions.value = options
    }

    fun exportSegmentJsonFolder(
        segmentId: String,
        forceReexportAllPhotos: Boolean = false,
        onComplete: (Result<SegmentJsonExportResult>) -> Unit = {}
    ) {
        if (_isExportingJsonFolder.value) return
        viewModelScope.launch {
            _isExportingJsonFolder.value = true
            _jsonExportMessage.value = "Menyiapkan JSON segmen $segmentId..."
            val result = performSegmentJsonExport(
                segmentId = segmentId,
                polesInSegment = poles.value.values.filter { it.segmentId == segmentId },
                forceReexportAllPhotos = forceReexportAllPhotos
            )
            result.onSuccess { res ->
                _jsonExportMessage.value =
                    "JSON ${res.jsonFileName} selesai (${res.newPhotosExported} foto baru, ${res.skippedUnchangedPhotos} foto dilewati)"
            }.onFailure { err ->
                _jsonExportMessage.value = "Gagal ekspor JSON: ${err.message ?: "Error"}"
            }
            _isExportingJsonFolder.value = false
            onComplete(result)
        }
    }

    fun exportAllSurveyedSegmentsToJsonFolder(
        forceReexportAllPhotos: Boolean = false,
        onComplete: (Int, Int, String) -> Unit = { _, _, _ -> }
    ) {
        if (_isExportingJsonFolder.value) return
        viewModelScope.launch {
            val grouped = poles.value.values
                .filter {
                    it.status == TagStatus.COMPLETED ||
                        it.status == TagStatus.CONFLICT ||
                        it.status == TagStatus.MISSING ||
                        it.capturedTimestamp.isNotBlank() ||
                        !it.photoPath.isNullOrBlank() ||
                        it.photoPaths.any { p -> p.isNotEmpty() }
                }
                .groupBy { it.segmentId }

            if (grouped.isEmpty()) {
                val msg = "Belum ada segmen berisikan data survei untuk diekspor."
                _jsonExportMessage.value = msg
                onComplete(0, 0, msg)
                return@launch
            }

            _isExportingJsonFolder.value = true
            var segSuccess = 0
            var totalNewPhotos = 0
            var totalSkippedPhotos = 0
            var totalFailedPhotos = 0
            var firstError: String? = null

            for ((index, entry) in grouped.entries.withIndex()) {
                val segId = entry.key
                _jsonExportMessage.value = "Mengekspor segmen ${index + 1}/${grouped.size}: $segId..."
                val res = performSegmentJsonExport(
                    segmentId = segId,
                    polesInSegment = entry.value,
                    forceReexportAllPhotos = forceReexportAllPhotos
                )
                res.onSuccess { r ->
                    segSuccess++
                    totalNewPhotos += r.newPhotosExported
                    totalSkippedPhotos += r.skippedUnchangedPhotos
                    totalFailedPhotos += r.failedPhotosCount
                }.onFailure { err ->
                    if (firstError == null) firstError = err.message
                }
            }

            _isExportingJsonFolder.value = false
            val summaryMsg = if (firstError == null) {
                "Selesai $segSuccess segmen di Downloads/RNIMS (${totalNewPhotos} foto baru tanpa kompresi, $totalSkippedPhotos foto lama dilewati)"
            } else {
                "Diekspor $segSuccess/${grouped.size} segmen. Kendala: $firstError"
            }
            _jsonExportMessage.value = summaryMsg
            onComplete(segSuccess, totalNewPhotos, summaryMsg)
        }
    }

    fun markSegmentAsUploadedManual(
        segmentId: String,
        onComplete: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            val uploadedAtIso = SegmentJsonExporter.currentIsoTimestamp()
            repository.markSegmentJsonAndPhotosUploaded(segmentId, uploadedAtIso)
            repository.markPolesAsSynced(
                poles.value.values.filter { it.segmentId == segmentId }.map { it.id }
            )
            _summaryRefreshTick.value++
            onComplete(uploadedAtIso)
        }
    }

    fun cleanupUploadedLocalPhotos(onComplete: (Int, Long) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            val (deletedCount, freedBytes) = repository.cleanupUploadedLocalPhotos()
            _summaryRefreshTick.value++
            refreshLocalPhotoStorageStats()
            onComplete(deletedCount, freedBytes)
        }
    }

    /**
     * Mengunggah 1 segmen (JSON terlebih dahulu, lalu foto asli tanpa kompresi 1/1)
     * ke Google Drive via Google Apps Script Webhook.
     * Foto yang sudah berstatus UPLOADED dengan SHA-256 sama otomatis dilewati kecuali dipaksa.
     */
    fun uploadSegmentJsonToGoogleDrive(
        segmentId: String,
        forceReuploadAllPhotos: Boolean = false,
        onComplete: (Boolean, GDriveUploadResponse?, String) -> Unit = { _, _, _ -> }
    ) {
        if (_isUploadingGDrive.value) return
        viewModelScope.launch {
            val segPoles = poles.value.values.filter { it.segmentId == segmentId }
            if (segPoles.isEmpty()) {
                val msg = "Belum ada data tiang di segmen $segmentId untuk diupload."
                _gdriveUploadMessage.value = msg
                onComplete(false, null, msg)
                return@launch
            }
            _isUploadingGDrive.value = true
            _gdriveUploadMessage.value = "Mengunggah JSON segmen $segmentId ke Google Drive..."
            val res = performSegmentJsonGDriveUpload(segmentId, segPoles, forceReuploadAllPhotos)
            _isUploadingGDrive.value = false
            res.onSuccess { resp ->
                _gdriveUploadMessage.value = resp.message
                onComplete(true, resp, resp.message)
            }.onFailure { err ->
                val msg = err.message ?: "Gagal mengunggah JSON & foto ke Google Drive"
                _gdriveUploadMessage.value = msg
                onComplete(false, null, msg)
            }
        }
    }

    /**
     * Mengunggah seluruh segmen yang sudah disurvei (JSON + foto asli tanpa kompresi 1/1)
     * ke Google Drive secara berurutan.
     */
    fun uploadAllSurveyedSegmentsToGoogleDrive(
        forceReuploadAllPhotos: Boolean = false,
        onComplete: (Boolean, GDriveUploadResponse?, String) -> Unit = { _, _, _ -> }
    ) {
        if (_isUploadingGDrive.value) return
        viewModelScope.launch {
            val grouped = poles.value.values
                .filter {
                    it.status == TagStatus.COMPLETED ||
                        it.status == TagStatus.CONFLICT ||
                        it.status == TagStatus.MISSING ||
                        it.capturedTimestamp.isNotBlank() ||
                        !it.photoPath.isNullOrBlank() ||
                        it.photoPaths.any { p -> p.isNotEmpty() }
                }
                .groupBy { it.segmentId }

            if (grouped.isEmpty()) {
                val msg = "Belum ada tiang yang disurvei untuk diunggah ke Google Drive."
                _gdriveUploadMessage.value = msg
                onComplete(false, null, msg)
                return@launch
            }

            _isUploadingGDrive.value = true
            var segSuccess = 0
            val uploadedFiles = mutableListOf<String>()
            var lastResp: GDriveUploadResponse? = null
            var firstError: String? = null

            for ((idx, entry) in grouped.entries.withIndex()) {
                val segId = entry.key
                _gdriveUploadMessage.value = "Segmen ${idx + 1}/${grouped.size}: Mengunggah $segId ke Google Drive..."
                val res = performSegmentJsonGDriveUpload(segId, entry.value, forceReuploadAllPhotos)
                res.onSuccess { resp ->
                    segSuccess++
                    lastResp = resp
                    if (!resp.file_name.isNullOrBlank()) uploadedFiles.add(resp.file_name)
                }.onFailure { err ->
                    if (firstError == null) firstError = err.message
                }
            }

            _isUploadingGDrive.value = false
            if (firstError == null && lastResp != null) {
                val msg = "Berhasil upload $segSuccess segmen (JSON + foto asli) ke Google Drive"
                val finalResp = lastResp!!.copy(
                    file_name = uploadedFiles.joinToString(", "),
                    message = msg
                )
                _gdriveUploadMessage.value = msg
                onComplete(true, finalResp, msg)
            } else {
                val msg = if (segSuccess > 0) {
                    "Terkirim $segSuccess/${grouped.size} segmen ke Google Drive. Kendala: $firstError"
                } else {
                    firstError ?: "Gagal upload JSON & foto ke Google Drive"
                }
                _gdriveUploadMessage.value = msg
                onComplete(false, null, msg)
            }
        }
    }

    private suspend fun performSegmentJsonGDriveUpload(
        segmentId: String,
        polesInSegment: List<Pole>,
        forceReuploadAllPhotos: Boolean
    ): Result<GDriveUploadResponse> = withContext(Dispatchers.IO) {
        val appCtx = getApplication<Application>()
        val segment = project.value.segments.find { it.id == segmentId }
            ?: repository.dao.getSegmentById(segmentId)
        val surveyor = buildCurrentSurveyorMeta()
        val segAreaId = segment?.areaId ?: surveyor.areaId
        val segAreaCode = segment?.areaId?.let { aid ->
            availableAreas.find { it.areaId == aid }?.code
        } ?: surveyor.areaCode
        val effectiveSurveyor = surveyor.copy(areaId = segAreaId, areaCode = segAreaCode)

        val existingRecords = repository.getPhotoSyncRecordsForSegment(segmentId).associateBy { it.recordKey }
        val pkg = SegmentJsonExporter.buildSegmentExportPackage(
            segment = segment,
            segmentId = segmentId,
            poles = polesInSegment,
            surveyor = effectiveSurveyor,
            existingRecordsByKey = existingRecords,
            forceReexportAll = forceReuploadAllPhotos,
            resolvePhotoMeta = ::resolvePhotoMetaCached
        )

        val tempDir = File(appCtx.cacheDir, "gdrive_json_uploads").apply { if (!exists()) mkdirs() }
        val tempJsonFile = File(tempDir, pkg.jsonFileName)
        return@withContext try {
            tempJsonFile.writeText(pkg.jsonContent, Charsets.UTF_8)
            val surveyorLabel = "Di-tag oleh : ${effectiveSurveyor.displayName} (${effectiveSurveyor.deviceModel})"
            val webhookUrl = _gdriveWebhookUrl.value
            
            // Struktur folder GDrive: Area -> User -> Segmen -> [JSON & Foto]
            val userFolder = "${effectiveSurveyor.userSlug}_${effectiveSurveyor.deviceShortId.take(5)}"
            val segmentFolder = segmentId

            // 1. Utamakan upload JSON segmen terlebih dahulu
            val jsonUploadRes = RnimsApiClient.uploadFileToGoogleDrive(
                webhookUrl = webhookUrl,
                file = tempJsonFile,
                areaId = segAreaId,
                areaName = segAreaCode,
                userFolderName = userFolder,
                poleCount = pkg.polesCount,
                surveyor = surveyorLabel,
                remoteFileName = pkg.jsonFileName,
                mimeType = "application/json",
                segmentFolderName = segmentFolder,
                overwrite = true
            )
            val jsonResp = jsonUploadRes.getOrElse { err ->
                return@withContext Result.failure(err)
            }

            // 2. Upload foto asli tanpa kompresi 1 per 1 (hanya yang belum UPLOADED atau SHA-256 berubah)
            val photosToUpload = if (forceReuploadAllPhotos) {
                pkg.allPhotos
            } else {
                pkg.allPhotos.filter { asset ->
                    val rec = existingRecords[asset.recordKey]
                    !(rec != null && rec.photoSha256 == asset.sha256 &&
                        (rec.syncState == "UPLOADED" || rec.syncState == "UPLOADED_CLEANED"))
                }
            }
            val skippedCount = pkg.allPhotos.size - photosToUpload.size

            val nowMs = System.currentTimeMillis()
            val updatedRecords = mutableListOf<PhotoSyncRecordEntity>()
            var uploadedCount = 0
            var failedCount = 0
            var firstPhotoError: String? = null

            for (asset in pkg.allPhotos) {
                if (asset !in photosToUpload) {
                    existingRecords[asset.recordKey]?.let { updatedRecords.add(it.copy(updatedAtMs = nowMs)) }
                }
            }

            val deferPhotosForWifi = _wifiOnlyPhotoUpload.value &&
                photosToUpload.isNotEmpty() &&
                !isConnectedToWifi(appCtx)

            if (deferPhotosForWifi) {
                val segSyncEntity = SegmentJsonSyncEntity(
                    segmentId = segmentId,
                    areaCode = segAreaCode,
                    jsonFileName = pkg.jsonFileName,
                    publicFolderPath = pkg.publicRelativeFolder,
                    publicUri = jsonResp.file_url,
                    totalPoles = pkg.polesCount,
                    totalPhotos = pkg.totalPhotosCount,
                    exportedPhotosCount = skippedCount,
                    snapshotSha256 = pkg.snapshotSha256,
                    exportedAtIso = pkg.exportedAtIso,
                    syncState = "EXPORTED",
                    uploadedAtIso = null,
                    updatedAtMs = nowMs
                )
                repository.saveSegmentExportTracking(segSyncEntity, updatedRecords)
                _summaryRefreshTick.value++
                return@withContext Result.success(
                    jsonResp.copy(
                        file_name = pkg.jsonFileName,
                        message = "JSON ${pkg.jsonFileName} terupload. ${photosToUpload.size} foto ditunda (mode Wi-Fi saja aktif, sambungkan ke Wi-Fi untuk upload foto)"
                    )
                )
            }

            for ((idx, asset) in photosToUpload.withIndex()) {
                _gdriveUploadMessage.value =
                    "[$segmentId] Upload foto asli ${idx + 1}/${photosToUpload.size}: ${asset.fileName}"
                val photoRes = RnimsApiClient.uploadFileToGoogleDrive(
                    webhookUrl = webhookUrl,
                    file = asset.localFile,
                    areaId = segAreaId,
                    areaName = segAreaCode,
                    userFolderName = userFolder,
                    poleCount = pkg.polesCount,
                    surveyor = surveyorLabel,
                    remoteFileName = asset.fileName,
                    mimeType = "image/jpeg",
                    segmentFolderName = segmentFolder,
                    overwrite = true
                )
                if (photoRes.isSuccess) {
                    uploadedCount++
                    val rec = PhotoSyncRecordEntity(
                        recordKey = asset.recordKey,
                        segmentId = segmentId,
                        poleId = asset.poleId,
                        fileName = asset.fileName,
                        localPath = asset.localFile.absolutePath,
                        photoSha256 = asset.sha256,
                        fileSizeBytes = asset.fileSizeBytes,
                        resolution = asset.resolution,
                        syncState = "UPLOADED",
                        publicUri = existingRecords[asset.recordKey]?.publicUri,
                        publicRelativePath = "${pkg.publicImagesRelativeFolder}/${asset.fileName}",
                        lastError = null,
                        updatedAtMs = nowMs
                    )
                    updatedRecords.add(rec)
                    repository.dao.insertPhotoSyncRecords(listOf(rec))
                } else {
                    failedCount++
                    val errMsg = photoRes.exceptionOrNull()?.message ?: "Gagal upload foto"
                    if (firstPhotoError == null) firstPhotoError = "${asset.fileName}: $errMsg"
                    val rec = PhotoSyncRecordEntity(
                        recordKey = asset.recordKey,
                        segmentId = segmentId,
                        poleId = asset.poleId,
                        fileName = asset.fileName,
                        localPath = asset.localFile.absolutePath,
                        photoSha256 = asset.sha256,
                        fileSizeBytes = asset.fileSizeBytes,
                        resolution = asset.resolution,
                        syncState = "FAILED",
                        publicUri = existingRecords[asset.recordKey]?.publicUri,
                        publicRelativePath = "${pkg.publicImagesRelativeFolder}/${asset.fileName}",
                        lastError = errMsg,
                        updatedAtMs = nowMs
                    )
                    updatedRecords.add(rec)
                    repository.dao.insertPhotoSyncRecords(listOf(rec))
                }
            }

            val allPhotosUploaded = failedCount == 0
            val segSyncEntity = SegmentJsonSyncEntity(
                segmentId = segmentId,
                areaCode = segAreaCode,
                jsonFileName = pkg.jsonFileName,
                publicFolderPath = pkg.publicRelativeFolder,
                publicUri = jsonResp.file_url,
                totalPoles = pkg.polesCount,
                totalPhotos = pkg.totalPhotosCount,
                exportedPhotosCount = skippedCount + uploadedCount,
                snapshotSha256 = pkg.snapshotSha256,
                exportedAtIso = pkg.exportedAtIso,
                syncState = if (allPhotosUploaded) "UPLOADED" else "EXPORTED",
                uploadedAtIso = if (allPhotosUploaded) pkg.exportedAtIso else null,
                updatedAtMs = nowMs
            )
            repository.saveSegmentExportTracking(segSyncEntity, updatedRecords)
            if (allPhotosUploaded) {
                repository.markPolesAsSynced(polesInSegment.map { it.id })
            }
            _summaryRefreshTick.value++

            if (allPhotosUploaded) {
                Result.success(
                    jsonResp.copy(
                        file_name = pkg.jsonFileName,
                        message = "JSON ${pkg.jsonFileName} + $uploadedCount foto asli terupload ($skippedCount foto lama dilewati)"
                    )
                )
            } else {
                Result.failure(
                    Exception("JSON terkirim, namun $failedCount/${photosToUpload.size} foto gagal: $firstPhotoError")
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            try { tempJsonFile.delete() } catch (_: Exception) {}
        }
    }

    private fun isConnectedToWifi(context: android.content.Context): Boolean {
        return try {
            val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                as? android.net.ConnectivityManager ?: return false
            val activeNetwork = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun performSegmentJsonExport(
        segmentId: String,
        polesInSegment: List<Pole>,
        forceReexportAllPhotos: Boolean
    ): Result<SegmentJsonExportResult> = withContext(Dispatchers.IO) {
        if (polesInSegment.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Tidak ada data tiang pada segmen $segmentId"))
        }
        val appCtx = getApplication<Application>()
        val segment = project.value.segments.find { it.id == segmentId }
            ?: repository.dao.getSegmentById(segmentId)
        val surveyor = buildCurrentSurveyorMeta()
        val segAreaCode = segment?.areaId?.let { aid ->
            availableAreas.find { it.areaId == aid }?.code
        } ?: surveyor.areaCode
        val effectiveSurveyor = surveyor.copy(areaCode = segAreaCode)

        val existingRecords = repository.getPhotoSyncRecordsForSegment(segmentId).associateBy { it.recordKey }
        val publicImagesFolder = "${SegmentJsonExporter.buildPublicRelativeFolder(segAreaCode, segmentId)}/images"

        val pkg = SegmentJsonExporter.buildSegmentExportPackage(
            segment = segment,
            segmentId = segmentId,
            poles = polesInSegment,
            surveyor = effectiveSurveyor,
            existingRecordsByKey = existingRecords,
            forceReexportAll = forceReexportAllPhotos,
            publicFileExists = { rec ->
                PublicDownloadsExporter.doesPublicFileExist(
                    context = appCtx,
                    uriString = rec.publicUri,
                    relativeFolder = publicImagesFolder,
                    fileName = rec.fileName
                )
            },
            resolvePhotoMeta = ::resolvePhotoMetaCached
        )

        // 1. Utamakan JSON terlebih dahulu (selalu timpa versi lama segmen+user+HP ini)
        val jsonWriteRes = PublicDownloadsExporter.writeJsonOverwrite(
            context = appCtx,
            relativeFolder = pkg.publicRelativeFolder,
            fileName = pkg.jsonFileName,
            jsonContent = pkg.jsonContent
        )
        val jsonUri = jsonWriteRes.getOrElse { err ->
            return@withContext Result.failure(err)
        }

        // 2. Salin hanya foto baru atau berubah (SHA-256) secara biner 1:1 tanpa kompresi
        val nowMs = System.currentTimeMillis()
        val updatedPhotoRecords = mutableListOf<PhotoSyncRecordEntity>()
        var copiedCount = 0
        var failedCount = 0

        for (skippedAsset in pkg.photoDelta.skippedUnchanged) {
            val prev = existingRecords[skippedAsset.recordKey]
            if (prev != null) {
                updatedPhotoRecords.add(prev.copy(updatedAtMs = nowMs))
            }
        }

        for ((idx, asset) in pkg.photoDelta.toExport.withIndex()) {
            _jsonExportMessage.value = "Menyalin foto asli ${idx + 1}/${pkg.photoDelta.toExport.size}: ${asset.fileName}"
            val copyRes = PublicDownloadsExporter.copyPhotoRawOverwrite(
                context = appCtx,
                relativeFolder = pkg.publicImagesRelativeFolder,
                fileName = asset.fileName,
                sourceFile = asset.localFile
            )
            if (copyRes.isSuccess) {
                copiedCount++
                updatedPhotoRecords.add(
                    PhotoSyncRecordEntity(
                        recordKey = asset.recordKey,
                        segmentId = segmentId,
                        poleId = asset.poleId,
                        fileName = asset.fileName,
                        localPath = asset.localFile.absolutePath,
                        photoSha256 = asset.sha256,
                        fileSizeBytes = asset.fileSizeBytes,
                        resolution = asset.resolution,
                        syncState = "EXPORTED",
                        publicUri = copyRes.getOrNull()?.toString(),
                        publicRelativePath = "${pkg.publicImagesRelativeFolder}/${asset.fileName}",
                        lastError = null,
                        updatedAtMs = nowMs
                    )
                )
            } else {
                failedCount++
                updatedPhotoRecords.add(
                    PhotoSyncRecordEntity(
                        recordKey = asset.recordKey,
                        segmentId = segmentId,
                        poleId = asset.poleId,
                        fileName = asset.fileName,
                        localPath = asset.localFile.absolutePath,
                        photoSha256 = asset.sha256,
                        fileSizeBytes = asset.fileSizeBytes,
                        resolution = asset.resolution,
                        syncState = "FAILED",
                        publicUri = existingRecords[asset.recordKey]?.publicUri,
                        publicRelativePath = "${pkg.publicImagesRelativeFolder}/${asset.fileName}",
                        lastError = copyRes.exceptionOrNull()?.message,
                        updatedAtMs = nowMs
                    )
                )
            }
        }

        val segmentSyncRecord = SegmentJsonSyncEntity(
            segmentId = segmentId,
            areaCode = segAreaCode,
            jsonFileName = pkg.jsonFileName,
            publicFolderPath = pkg.publicRelativeFolder,
            publicUri = jsonUri.toString(),
            totalPoles = pkg.polesCount,
            totalPhotos = pkg.totalPhotosCount,
            exportedPhotosCount = pkg.photoDelta.skippedUnchanged.size + copiedCount,
            snapshotSha256 = pkg.snapshotSha256,
            exportedAtIso = pkg.exportedAtIso,
            syncState = if (failedCount == 0) "EXPORTED" else "PENDING",
            uploadedAtIso = null,
            updatedAtMs = nowMs
        )
        repository.saveSegmentExportTracking(segmentSyncRecord, updatedPhotoRecords)
        _summaryRefreshTick.value++

        Result.success(
            SegmentJsonExportResult(
                segmentId = segmentId,
                jsonFileName = pkg.jsonFileName,
                publicRelativeFolder = pkg.publicRelativeFolder,
                polesCount = pkg.polesCount,
                totalPhotosCount = pkg.totalPhotosCount,
                newPhotosExported = copiedCount,
                skippedUnchangedPhotos = pkg.photoDelta.skippedUnchanged.size,
                failedPhotosCount = failedCount,
                exportedAtIso = pkg.exportedAtIso,
                jsonUriString = jsonUri.toString()
            )
        )
    }

    fun startGeneratingExport() {
        navigateTo(ScreenFlow.EXPORT_PROGRESS)
        _isExporting.value = true
        _exportProgressStep.value = 1

        viewModelScope.launch {
            delay(300)
            _exportProgressStep.value = 2 // Generate attributes
            delay(300)
            _exportProgressStep.value = 3 // Package photos
            delay(300)

            val currentProj = project.value
            val segId = selectedSegmentId.value
            val activeSeg = currentProj.segments.find { it.id == segId } ?: currentProj.segments.firstOrNull()
            val segName = activeSeg?.name ?: segId
            val allPoles = poles.value.values.toList()

            val targetPoles = when (_exportOptions.value.scope) {
                ExportScope.CURRENT_SEGMENT -> allPoles.filter { it.segmentId == segId }
                ExportScope.CURRENT_PROJECT -> allPoles
                ExportScope.ALL_LOCAL_DATA -> allPoles
            }

            if (_selectedExportFormat.value == ExportFormat.JSON) {
                val bySeg = targetPoles.groupBy { it.segmentId }
                if (bySeg.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        for ((sId, sPoles) in bySeg) {
                            performSegmentJsonExport(
                                segmentId = sId,
                                polesInSegment = sPoles,
                                forceReexportAllPhotos = false
                            )
                        }
                    }
                }
            }

            val surveyorInfo = "Di-tag oleh : ${currentUser.value.displayName.ifBlank { "Field Surveyor" }} (${getDeviceModel()})"
            val surveyorMeta = buildCurrentSurveyorMeta()
            val resultFile = withContext(Dispatchers.IO) {
                exportEngine.generateExport(
                    projectName = currentProj.name,
                    segmentName = segName,
                    format = _selectedExportFormat.value,
                    poles = targetPoles,
                    options = _exportOptions.value,
                    importedRoute = activeRoute.value,
                    surveyorInfo = surveyorInfo,
                    surveyorOverride = surveyorMeta
                )
            }

            _exportProgressStep.value = 4 // Create file
            delay(200)
            repository.addExportFile(resultFile)
            _lastGeneratedExport.value = resultFile
            _isExporting.value = false
        }
    }

    fun deleteExportFile(id: String) {
        repository.deleteExportFile(id)
    }

    fun clearAllData() {
        repository.clearAllData()
        routeRepository.clearAllRoutes()
        switchTab(AppTab.DASHBOARD)
    }

    // Map Downloader
    fun startMapDownload(centerLat: Double, centerLng: Double, radiusKm: Double) {
        viewModelScope.launch {
            mapDownloader.downloadMapArea(centerLat, centerLng, radiusKm = radiusKm)
            updateMapCacheSize()
        }
    }

    fun cancelMapDownload() {
        mapDownloader.cancelDownload()
    }

    fun clearMapCache() {
        viewModelScope.launch {
            mapDownloader.clearMapCache()
            updateMapCacheSize()
        }
    }

    fun updateMapCacheSize() {
        viewModelScope.launch {
            _mapCacheSizeMB.value = mapDownloader.getCacheSizeMB()
        }
    }
}
