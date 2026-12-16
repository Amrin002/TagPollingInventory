package co.id.lintasarta.tagpollinginventory.network

import android.content.Context
import co.id.lintasarta.tagpollinginventory.data.model.AlpacaMapResponseDto
import co.id.lintasarta.tagpollinginventory.data.model.AlpacaPraAssetDto
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

data class RnimsUser(
    @SerializedName(value = "userId", alternate = ["user_id", "id"])
    val userId: Int = 1042,
    @SerializedName(value = "username", alternate = ["user_name"])
    val username: String? = "surveyor",
    val email: String? = "surveyor@lintasarta.co.id",
    @SerializedName(value = "displayName", alternate = ["display_name", "name", "full_name"])
    val displayName: String = "Field Engineer",
    @SerializedName(value = "areaId", alternate = ["area_id", "area"])
    val areaId: Int = 18,
    @SerializedName(value = "areaLabel", alternate = ["area_label", "area_name", "region"])
    val areaLabel: String = "MPO",
    val role: String? = "SURVEYOR",
    val roleLabel: String? = "Field Operations",
    @SerializedName(value = "token", alternate = ["access_token", "jwt", "accessToken"])
    val token: String? = null
)

data class RnimsSessionResponse(
    val token: String? = null,
    val tokenType: String? = null,
    val user: RnimsUser,
    val csrfToken: String? = null,
    val expiresAt: String? = null
)

data class RnimsRouteCoordinateDto(
    val lat: Double,
    val lng: Double
)

data class AreaDto(
    val areaId: Int,
    val code: String,
    val name: String
)

data class RnimsSegmentDto(
    val id: Int,
    val segment_name: String,
    val area_id: Int,
    val org_site: String? = "",
    val dst_site: String? = "",
    val org_city: String? = "",
    val dst_city: String? = "",
    val distance: Double = 0.0,
    val route_path: List<RnimsRouteCoordinateDto>? = emptyList()
)

data class RnimsRoutesData(
    val area_id: Int,
    val area_name: String,
    val total_segments: Int,
    val routes: List<RnimsSegmentDto>?
)

data class RnimsRoutesApiResponse(
    val status: String,
    val code: Int,
    val message: String? = null,
    val data: RnimsRoutesData? = null
)

data class ConnectionTestResult(
    val isSuccess: Boolean,
    val latencyMs: Long,
    val message: String
)

data class GDriveUploadResponse(
    val status: String,
    val message: String,
    val file_id: String? = null,
    val file_name: String? = null,
    val folder_name: String? = null,
    val file_url: String? = null
)

object RnimsApiClient {

    const val DEFAULT_USB_URL = "http://127.0.0.1:8000"
    const val DEFAULT_EMULATOR_URL = "http://10.0.2.2:8000"
    const val DEFAULT_WIFI_URL = "http://192.168.1.6:8000"
    const val DEFAULT_PROD_URL = "https://rnims.lintasarta.co.id/api"
    const val DEFAULT_GDRIVE_WEBHOOK_URL = "https://script.google.com/macros/s/AKfycbyU0iGgPqMeEQ8aeiOHhuQQ9dcpPMyilxPbmcMu3YMib3BJa1w6rjmqk85aiDm8KV6W/exec"

    private val gson = Gson()

    /**
     * Uji koneksi ke endpoint /health bawaan backend produksi RNIMS
     */
    suspend fun testConnection(baseUrl: String): Result<ConnectionTestResult> = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        val cleanUrl = baseUrl.trimEnd('/')
        val rootUrl = cleanUrl.removeSuffix("/api")

        val endpointsToTry = listOf(
            "$rootUrl/health",
            "$cleanUrl/health",
            if (cleanUrl.endsWith("/api")) "$cleanUrl/health" else "$cleanUrl/api/health"
        ).distinct()

        var lastError: Exception? = null
        for (endpoint in endpointsToTry) {
            try {
                val url = URL(endpoint)
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2500
                    readTimeout = 2500
                    requestMethod = "GET"
                }
                val responseCode = connection.responseCode
                val latency = System.currentTimeMillis() - startTime
                connection.disconnect()
                if (responseCode in 200..299) {
                    return@withContext Result.success(ConnectionTestResult(true, latency, "Terhubung (HTTP $responseCode) • ${latency}ms"))
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        val latency = System.currentTimeMillis() - startTime
        Result.failure(Exception("Gagal terhubung (${lastError?.localizedMessage ?: "Timeout"}) • ${latency}ms"))
    }

    /**
     * Login autentikasi resmi RNIMS: POST /auth/login atau /api/auth/login
     */
    suspend fun login(baseUrl: String, usernameOrEmail: String, password: String): Result<RnimsUser> =
        withContext(Dispatchers.IO) {
            try {
                val cleanUrl = baseUrl.trimEnd('/')
                val rootUrl = cleanUrl.removeSuffix("/api")

                val loginEndpoints = listOf(
                    "$rootUrl/auth/login",
                    "$cleanUrl/auth/login",
                    if (cleanUrl.endsWith("/api")) "$cleanUrl/auth/login" else "$cleanUrl/api/auth/login"
                ).distinct()

                var lastResponseCode = 0
                var lastErrText = ""
                var lastException: Exception? = null

                for (endpoint in loginEndpoints) {
                    try {
                        val url = URL(endpoint)
                        val payload = mapOf(
                            "username" to usernameOrEmail,
                            "password" to password
                        )
                        val jsonBytes = gson.toJson(payload).toByteArray(Charsets.UTF_8)

                        val connection = (url.openConnection() as HttpURLConnection).apply {
                            connectTimeout = 4000
                            readTimeout = 4000
                            requestMethod = "POST"
                            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                            setRequestProperty("Accept", "application/json")
                            setFixedLengthStreamingMode(jsonBytes.size)
                            doOutput = true
                        }

                        connection.outputStream.use { os ->
                            os.write(jsonBytes)
                            os.flush()
                        }

                        val responseCode = connection.responseCode
                        lastResponseCode = responseCode
                        if (responseCode in 200..299) {
                            val responseText = connection.inputStream.bufferedReader().use { it.readText() }
                            connection.disconnect()

                            val rawMap = try {
                                gson.fromJson(responseText, Map::class.java) as? Map<*, *>
                            } catch (e: Exception) {
                                null
                            }

                            val userFromJson = try {
                                val userObj = rawMap?.get("user")
                                if (userObj != null) {
                                    gson.fromJson(gson.toJson(userObj), RnimsUser::class.java)
                                } else null
                            } catch (e: Exception) {
                                null
                            }

                            val detectedAreaId = userFromJson?.areaId
                                ?: (rawMap?.get("area_id") as? Number)?.toInt()
                                ?: (rawMap?.get("areaId") as? Number)?.toInt()
                                ?: ((rawMap?.get("user") as? Map<*, *>)?.get("area_id") as? Number)?.toInt()
                                ?: ((rawMap?.get("user") as? Map<*, *>)?.get("areaId") as? Number)?.toInt()
                                ?: 18

                            val detectedAreaLabel = userFromJson?.areaLabel?.takeIf { it.isNotBlank() }
                                ?: (rawMap?.get("area_name") as? String)
                                ?: (rawMap?.get("areaLabel") as? String)
                                ?: ((rawMap?.get("user") as? Map<*, *>)?.get("area_name") as? String)
                                ?: ((rawMap?.get("user") as? Map<*, *>)?.get("areaLabel") as? String)
                                ?: "Area $detectedAreaId"

                            val detectedUserId = userFromJson?.userId
                                ?: (rawMap?.get("user_id") as? Number)?.toInt()
                                ?: (rawMap?.get("userId") as? Number)?.toInt()
                                ?: ((rawMap?.get("user") as? Map<*, *>)?.get("user_id") as? Number)?.toInt()
                                ?: ((rawMap?.get("user") as? Map<*, *>)?.get("userId") as? Number)?.toInt()
                                ?: 1042

                            val (calcRole, calcRoleLabel) = resolveUserRole(usernameOrEmail, userFromJson?.role, detectedUserId)
                            val calcDisplayName = resolveDisplayName(usernameOrEmail, userFromJson?.displayName, detectedAreaLabel)

                            val detectedToken = userFromJson?.token?.takeIf { it.isNotBlank() }
                                ?: (rawMap?.get("token") as? String)
                                ?: (rawMap?.get("access_token") as? String)
                                ?: (rawMap?.get("accessToken") as? String)
                                ?: ((rawMap?.get("data") as? Map<*, *>)?.get("token") as? String)
                                ?: ((rawMap?.get("data") as? Map<*, *>)?.get("access_token") as? String)
                                ?: ((rawMap?.get("user") as? Map<*, *>)?.get("token") as? String)

                            val finalUser = userFromJson?.copy(
                                userId = detectedUserId,
                                areaId = detectedAreaId,
                                areaLabel = detectedAreaLabel,
                                role = calcRole,
                                roleLabel = calcRoleLabel,
                                displayName = calcDisplayName,
                                token = detectedToken
                            ) ?: RnimsUser(
                                userId = detectedUserId,
                                username = if (usernameOrEmail.contains("@")) usernameOrEmail.substringBefore("@") else usernameOrEmail.ifBlank { "surveyor" },
                                email = if (usernameOrEmail.contains("@")) usernameOrEmail else "$usernameOrEmail@lintasarta.co.id",
                                displayName = calcDisplayName,
                                areaId = detectedAreaId,
                                areaLabel = detectedAreaLabel,
                                role = calcRole,
                                roleLabel = calcRoleLabel,
                                token = detectedToken
                            )

                            return@withContext Result.success(finalUser)
                        } else {
                            lastErrText = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                            connection.disconnect()
                        }
                    } catch (e: Exception) {
                        lastException = e
                    }
                }

                if (lastResponseCode != 0) {
                    Result.failure(Exception("Login gagal (Kode: $lastResponseCode): $lastErrText"))
                } else {
                    Result.failure(lastException ?: Exception("Gagal terhubung ke endpoint login"))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun resolveUserRole(emailOrUsername: String, backendRole: String?, userId: Int? = null): Pair<String, String> {
        val clean = emailOrUsername.lowercase().trim()
        return when {
            userId == 1 || clean.startsWith("admin") || clean.contains("admin") ->
                "System Administrator" to "Super Admin"
            userId == 2 || clean.startsWith("manager") || clean.contains("manager") ->
                "Manager Operasional" to "Operations Management"
            userId == 3 || clean.contains("surveyor") || clean.contains("amrin") || clean.contains("engineer") || clean.startsWith("employee") ->
                "Field Engineer MPO" to "Field Operations"
            !backendRole.isNullOrBlank() && !backendRole.equals("SURVEYOR", true) ->
                backendRole to "Corporate User"
            else ->
                "Field Engineer MPO" to "Field Operations"
        }
    }

    fun resolveDisplayName(emailOrUsername: String, backendName: String?, areaLabel: String): String {
        val clean = emailOrUsername.lowercase().trim()
        if (!backendName.isNullOrBlank() && !backendName.equals("Field Engineer", true) && !backendName.equals("Field Surveyor", true) && !backendName.startsWith("Surveyor", true) && !backendName.contains("mpo", ignoreCase = true)) {
            return backendName
        }
        return when {
            clean.contains("admin") -> "System Administrator"
            clean.contains("manager") -> "Manager Operasional"
            clean.contains("amrin") -> "Amrin (Field Engineer)"
            clean.contains("surveyor") -> "Surveyor MPO (Area 18)"
            clean.contains("employee") -> "Field Engineer Employee"
            else -> backendName?.takeIf { it.isNotBlank() } ?: "Field Engineer $areaLabel"
        }
    }

    /**
     * Tarik rute & segmen area MPO resmi RNIMS: GET /api/msfo/ta/routes?area_id=18
     */
    suspend fun fetchRoutesByArea(baseUrl: String, areaId: Int = 18): Result<List<RnimsSegmentDto>> =
        withContext(Dispatchers.IO) {
            try {
                val cleanUrl = baseUrl.trimEnd('/')
                val endpoint = if (cleanUrl.endsWith("/api")) {
                    "$cleanUrl/msfo/ta/routes?area_id=$areaId"
                } else {
                    "$cleanUrl/api/msfo/ta/routes?area_id=$areaId"
                }

                val url = URL(endpoint)
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 12000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                }

                val responseCode = connection.responseCode
                if (responseCode in 200..299) {
                    val responseText = connection.inputStream.bufferedReader().use { it.readText() }
                    val segments = try {
                        val apiResponse = gson.fromJson(responseText, RnimsRoutesApiResponse::class.java)
                        apiResponse.data?.routes ?: emptyList()
                    } catch (e: Exception) {
                        val type = object : TypeToken<List<RnimsSegmentDto>>() {}.type
                        gson.fromJson<List<RnimsSegmentDto>>(responseText, type) ?: emptyList()
                    }
                    connection.disconnect()
                    Result.success(segments)
                } else {
                    val errDetail = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                    connection.disconnect()
                    Result.failure(Exception("HTTP $responseCode: $errDetail"))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * Tarik Peta & Aset Lengkap Segmen dari Project Alpaca PRA:
     * GET /api/otdr/asset-assurance/map?po_id={poId}
     * Menghasilkan:
     * - run: metadata assurance
     * - ift: MultiLineString rute segmen IFT (180+ titik koordinat)
     * - assets: list tiang eksisting (Point GeoJSON [lng, lat], asset_class, match_status, feature_name)
     */
    suspend fun fetchSegmentAssetMap(baseUrl: String, poId: String): Result<AlpacaMapResponseDto> =
        withContext(Dispatchers.IO) {
            try {
                val cleanUrl = baseUrl.trimEnd('/')
                val endpoint = if (cleanUrl.endsWith("/api")) {
                    "$cleanUrl/otdr/asset-assurance/map?po_id=$poId"
                } else {
                    "$cleanUrl/api/otdr/asset-assurance/map?po_id=$poId"
                }

                val url = URL(endpoint)
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 15000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                }

                val responseCode = connection.responseCode
                if (responseCode in 200..299) {
                    val responseText = connection.inputStream.bufferedReader().use { it.readText() }
                    connection.disconnect()
                    val mapResponse = gson.fromJson(responseText, AlpacaMapResponseDto::class.java)
                    Result.success(mapResponse)
                } else {
                    val errDetail = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                    connection.disconnect()
                    Result.failure(Exception("Gagal mengambil peta aset Alpaca PRA (HTTP $responseCode): $errDetail"))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * Tarik Tiang Eksisting Project Alpaca PRA (Wrapper kompatibilitas):
     * GET /api/otdr/asset-assurance/map?po_id={poId}
     */
    suspend fun fetchAlpacaExistingPoles(baseUrl: String, poId: String): Result<List<AlpacaPraAssetDto>> =
        withContext(Dispatchers.IO) {
            fetchSegmentAssetMap(baseUrl, poId).map { it.assets }
        }

    /**
     * Membaca file JSON peta aset dari assets lokal bawaan APK (jika tersedia)
     */
    fun loadBundledAssetMap(context: Context, assetFileName: String): AlpacaMapResponseDto? {
        return try {
            context.assets.open(assetFileName).use { stream ->
                val reader = BufferedReader(InputStreamReader(stream))
                gson.fromJson(reader, AlpacaMapResponseDto::class.java)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Tarik Segmen Khusus Alpaca Project:
     * GET /api/dev_pgsql/segments-simple?alpacaProject=Yes atau /api/otdr/sia.geojson?area=MPO
     */
    suspend fun fetchAlpacaSegments(baseUrl: String, area: String = "MPO"): Result<List<RnimsSegmentDto>> =
        withContext(Dispatchers.IO) {
            try {
                val cleanUrl = baseUrl.trimEnd('/')
                val endpoint = if (cleanUrl.endsWith("/api")) {
                    "$cleanUrl/dev_pgsql/segments-simple?alpacaProject=Yes&area=$area"
                } else {
                    "$cleanUrl/api/dev_pgsql/segments-simple?alpacaProject=Yes&area=$area"
                }

                val url = URL(endpoint)
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 12000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                }

                val responseCode = connection.responseCode
                if (responseCode in 200..299) {
                    val responseText = connection.inputStream.bufferedReader().use { it.readText() }
                    connection.disconnect()
                    val type = object : TypeToken<List<RnimsSegmentDto>>() {}.type
                    val list: List<RnimsSegmentDto> = try {
                        gson.fromJson(responseText, type) ?: emptyList()
                    } catch (_: Exception) {
                        val apiResponse = gson.fromJson(responseText, RnimsRoutesApiResponse::class.java)
                        apiResponse.data?.routes ?: emptyList()
                    }
                    Result.success(list)
                } else {
                    connection.disconnect()
                    Result.failure(Exception("Gagal mengambil segmen Alpaca (HTTP $responseCode)"))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * Kirim data tiang survei ke server (Sync Batch Payload ke eNims / Alpaca PRA)
     */
    suspend fun syncPolesBatch(
        baseUrl: String,
        token: String?,
        areaId: Int,
        polesPayload: List<Map<String, Any?>>
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val cleanUrl = baseUrl.trimEnd('/')
            val endpointsToTry = listOf(
                // 1. Endpoint Utama: Redis Realtime Data Storage (port 8000 test-api)
                if (cleanUrl.endsWith("/api")) "$cleanUrl/redis/data" else "$cleanUrl/api/redis/data",
                // 2. Fallbacks: MSFO TA & OTDR Asset Assurance
                if (cleanUrl.endsWith("/api")) "$cleanUrl/msfo/ta/sync" else "$cleanUrl/api/msfo/ta/sync",
                if (cleanUrl.endsWith("/api")) "$cleanUrl/otdr/asset-assurance/sync" else "$cleanUrl/api/otdr/asset-assurance/sync"
            )

            var lastCode = 0
            var lastErr = ""

            val nowIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date())

            for (endpoint in endpointsToTry) {
                try {
                    val url = URL(endpoint)
                    val connection = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6000
                        readTimeout = 10000
                        requestMethod = "POST"
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("Accept", "application/json")
                        if (!token.isNullOrEmpty()) {
                            setRequestProperty("Authorization", "Bearer $token")
                        }
                        doOutput = true
                    }

                    val body: Any = if (endpoint.contains("/redis/data")) {
                        mapOf(
                            "path" to "survey:poles:area:$areaId",
                            "data" to mapOf(
                                "area_id" to areaId,
                                "total_poles" to polesPayload.size,
                                "timestamp" to nowIso,
                                "poles" to polesPayload
                            ),
                            "type" to "json"
                        )
                    } else {
                        mapOf(
                            "area_id" to areaId,
                            "total_poles" to polesPayload.size,
                            "poles" to polesPayload
                        )
                    }
                    val jsonPayload = gson.toJson(body)

                    OutputStreamWriter(connection.outputStream).use { writer ->
                        writer.write(jsonPayload)
                        writer.flush()
                    }

                    val responseCode = connection.responseCode
                    lastCode = responseCode
                    if (responseCode in 200..299) {
                        connection.disconnect()
                        return@withContext Result.success(polesPayload.size)
                    } else {
                        lastErr = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                        connection.disconnect()
                    }
                } catch (_: Exception) {
                    // Try next endpoint
                }
            }

            Result.failure(Exception("Sync server menolak data (HTTP $lastCode): $lastErr"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Membaca seluruh 2,505 segmen nasional dari assets/all_segments.json bawaan APK
     * (dengan fallback otomatis ke mpo_segments.json).
     */
    fun loadBundledSegments(context: Context): List<RnimsSegmentDto> {
        return try {
            val assetName = try {
                if (context.assets.list("")?.contains("all_segments.json") == true) "all_segments.json" else "mpo_segments.json"
            } catch (_: Exception) {
                "all_segments.json"
            }
            context.assets.open(assetName).use { stream ->
                val reader = BufferedReader(InputStreamReader(stream))
                val type = object : TypeToken<List<RnimsSegmentDto>>() {}.type
                gson.fromJson(reader, type)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            try {
                context.assets.open("mpo_segments.json").use { stream ->
                    val reader = BufferedReader(InputStreamReader(stream))
                    val type = object : TypeToken<List<RnimsSegmentDto>>() {}.type
                    gson.fromJson(reader, type)
                }
            } catch (ex: Exception) {
                ex.printStackTrace()
                emptyList()
            }
        }
    }

    /**
     * Membaca master data 24 area operasional dari assets/areas.json
     */
    fun loadBundledAreas(context: Context): List<AreaDto> {
        return try {
            context.assets.open("areas.json").use { stream ->
                val reader = BufferedReader(InputStreamReader(stream))
                val type = object : TypeToken<List<AreaDto>>() {}.type
                gson.fromJson(reader, type)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }

    /**
     * Fallback Offline: Membaca segmen MPO (Area 18) dari assets lokal bawaan APK
     */
    fun loadBundledMpoSegments(context: Context): List<RnimsSegmentDto> {
        val all = loadBundledSegments(context)
        val mpo = all.filter { it.area_id == 18 }
        return if (mpo.isNotEmpty()) mpo else all
    }

    internal fun calculateBase64EncodedLength(byteCount: Long): Long {
        if (byteCount <= 0L) return 0L
        return ((byteCount + 2L) / 3L) * 4L
    }

    internal fun buildKmzUploadJsonEnvelope(
        areaId: Int,
        areaName: String,
        segmentName: String,
        fileName: String,
        poleCount: Int,
        surveyor: String
    ): Pair<ByteArray, ByteArray> {
        return buildFileUploadJsonEnvelope(
            areaId = areaId,
            areaName = areaName,
            userFolderName = segmentName,
            fileName = fileName,
            poleCount = poleCount,
            surveyor = surveyor,
            mimeType = "application/vnd.google-earth.kmz",
            segmentFolderName = "",
            overwrite = true
        )
    }

    internal fun buildFileUploadJsonEnvelope(
        areaId: Int,
        areaName: String,
        userFolderName: String,
        fileName: String,
        poleCount: Int,
        surveyor: String,
        mimeType: String,
        segmentFolderName: String = "",
        overwrite: Boolean = true
    ): Pair<ByteArray, ByteArray> {
        val metaMap = linkedMapOf<String, Any>(
            "area_id" to areaId,
            "area_name" to areaName,
            "user_folder" to userFolderName,
            "file_name" to fileName,
            "pole_count" to poleCount,
            "surveyor" to surveyor,
            "mime_type" to mimeType,
            "segment_folder" to segmentFolderName,
            "overwrite" to overwrite
        )
        val metaJson = gson.toJson(metaMap)
        val prefix = metaJson.dropLast(1) + ",\"file_base64\":\""
        return prefix.toByteArray(Charsets.UTF_8) to "\"}".toByteArray(Charsets.UTF_8)
    }

    internal fun writeKmzUploadJsonPayload(
        outputStream: OutputStream,
        prefixBytes: ByteArray,
        suffixBytes: ByteArray,
        kmzFile: File
    ) {
        val bos = BufferedOutputStream(outputStream, 65536)
        bos.write(prefixBytes)

        val encoder = Base64.getEncoder()
        // 48 KB adalah kelipatan 3 byte sehingga encoding Base64 per chunk tidak menyisipkan padding '=' di tengah
        val buffer = ByteArray(49152)
        BufferedInputStream(kmzFile.inputStream(), 65536).use { input ->
            var filled = 0
            while (true) {
                val read = input.read(buffer, filled, buffer.size - filled)
                if (read == -1) {
                    if (filled > 0) {
                        val slice = if (filled == buffer.size) buffer else buffer.copyOf(filled)
                        bos.write(encoder.encode(slice))
                    }
                    break
                }
                filled += read
                if (filled == buffer.size) {
                    bos.write(encoder.encode(buffer))
                    filled = 0
                }
            }
        }

        bos.write(suffixBytes)
        bos.flush()
    }

    internal fun parseGDriveUploadResponse(responseBody: String): Result<GDriveUploadResponse> {
        val trimmed = responseBody.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(Exception("Server Google Drive mengembalikan respons kosong"))
        }
        if (trimmed.startsWith("<")) {
            return Result.failure(Exception(extractReadableHtmlError(trimmed)))
        }
        val resp = gson.fromJson(trimmed, GDriveUploadResponse::class.java)
            ?: return Result.failure(Exception("Format respons server Google Drive tidak dikenali"))
        val ok = resp.status.equals("ok", ignoreCase = true) ||
            resp.status.equals("success", ignoreCase = true)
        return if (ok) {
            Result.success(resp)
        } else {
            Result.failure(Exception(resp.message.ifBlank { "Upload ditolak server (status: ${resp.status})" }))
        }
    }

    private fun extractReadableHtmlError(html: String): String {
        val lower = html.lowercase(Locale.ROOT)
        return when {
            lower.contains("exceeded maximum execution time") || lower.contains("timeout") ->
                "Waktu proses Google Apps Script habis (ukuran paket terlalu besar atau jaringan lambat)."
            lower.contains("413") || lower.contains("too large") || lower.contains("limit exceeded") ->
                "Ukuran paket KMZ melebihi batas upload Google Apps Script."
            lower.contains("authorization") || lower.contains("sign in") ->
                "Webhook Google Apps Script memerlukan izin akses ulang."
            else -> {
                val title = Regex("<title[^>]*>(.*?)</title>", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)?.trim()
                if (!title.isNullOrBlank()) "Error server Google Drive: $title"
                else "Server Google Drive mengembalikan respons HTML error."
            }
        }
    }

    private fun extractReadableHttpError(code: Int, body: String): String {
        val trimmed = body.trim()
        return when {
            code == 413 -> "HTTP 413: Ukuran paket KMZ melebihi batas payload server."
            trimmed.startsWith("<") -> "HTTP $code: ${extractReadableHtmlError(trimmed)}"
            trimmed.isNotBlank() -> "HTTP $code: ${trimmed.take(240)}"
            else -> "HTTP $code dari server Google Drive."
        }
    }

    /**
     * Mengunggah file KMZ ke Google Drive via Google Apps Script Webhook.
     * Menggunakan streaming JSON + Base64 agar pemakaian RAM konstan (< 1 MB) untuk paket besar,
     * tidak membutuhkan login akun Google di HP surveyor, dan mengikuti HTTP 302 redirect otomatis.
     */
    suspend fun uploadKmzToGoogleDrive(
        webhookUrl: String = DEFAULT_GDRIVE_WEBHOOK_URL,
        kmzFile: File,
        areaId: Int,
        areaName: String,
        userFolderName: String,
        poleCount: Int,
        surveyor: String = "Field Surveyor",
        remoteFileName: String = kmzFile.name
    ): Result<GDriveUploadResponse> {
        return uploadFileToGoogleDrive(
            webhookUrl = webhookUrl,
            file = kmzFile,
            areaId = areaId,
            areaName = areaName,
            userFolderName = userFolderName,
            poleCount = poleCount,
            surveyor = surveyor,
            remoteFileName = remoteFileName,
            mimeType = "application/vnd.google-earth.kmz",
            segmentFolderName = "",
            overwrite = true
        )
    }

    /**
     * Mengunggah file apa saja (JSON segmen, foto JPG asli tanpa kompresi, atau KMZ)
     * ke Google Drive via Google Apps Script Webhook menggunakan streaming Base64.
     */
    suspend fun uploadFileToGoogleDrive(
        webhookUrl: String = DEFAULT_GDRIVE_WEBHOOK_URL,
        file: File,
        areaId: Int,
        areaName: String,
        userFolderName: String,
        poleCount: Int,
        surveyor: String = "Field Surveyor",
        remoteFileName: String = file.name,
        mimeType: String = "application/octet-stream",
        segmentFolderName: String = "",
        overwrite: Boolean = true
    ): Result<GDriveUploadResponse> = withContext(Dispatchers.IO) {
        try {
            if (!file.exists() || file.length() == 0L) {
                return@withContext Result.failure(Exception("File ${file.name} tidak ditemukan atau kosong"))
            }

            val fileLen = file.length()
            val (prefixBytes, suffixBytes) = buildFileUploadJsonEnvelope(
                areaId = areaId,
                areaName = areaName,
                userFolderName = userFolderName,
                fileName = remoteFileName,
                poleCount = poleCount,
                surveyor = surveyor,
                mimeType = mimeType,
                segmentFolderName = segmentFolderName,
                overwrite = overwrite
            )
            val totalPayloadBytes = prefixBytes.size.toLong() +
                calculateBase64EncodedLength(fileLen) +
                suffixBytes.size.toLong()

            var currentUrl = webhookUrl.trim()
            val maxRedirects = 5
            var redirectCount = 0

            while (redirectCount < maxRedirects) {
                var currentConnection: HttpURLConnection? = null
                try {
                    val urlObj = URL(currentUrl)
                    currentConnection = (urlObj.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 30_000
                        readTimeout = 180_000
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", "TagPolling-Android")
                    }

                    if (redirectCount == 0) {
                        currentConnection.apply {
                            requestMethod = "POST"
                            doOutput = true
                            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                            setFixedLengthStreamingMode(totalPayloadBytes)
                        }
                        currentConnection.outputStream.use { os ->
                            writeKmzUploadJsonPayload(os, prefixBytes, suffixBytes, file)
                        }
                    } else {
                        currentConnection.requestMethod = "GET"
                    }

                    val responseCode = currentConnection.responseCode

                    // Google Apps Script redirects with 302 or 303 to script.googleusercontent.com
                    if (responseCode == HttpURLConnection.HTTP_MOVED_TEMP ||
                        responseCode == HttpURLConnection.HTTP_MOVED_PERM ||
                        responseCode == HttpURLConnection.HTTP_SEE_OTHER ||
                        responseCode == 307 || responseCode == 308
                    ) {
                        val location = currentConnection.getHeaderField("Location")
                        if (!location.isNullOrBlank()) {
                            currentUrl = location
                            redirectCount++
                            continue
                        }
                    }

                    if (responseCode in 200..299) {
                        val responseBody = currentConnection.inputStream.bufferedReader().use { it.readText() }
                        return@withContext parseGDriveUploadResponse(responseBody)
                    } else {
                        val errBody = currentConnection.errorStream?.bufferedReader()?.use { it.readText() }
                            ?: currentConnection.inputStream?.bufferedReader()?.use { it.readText() }
                            ?: ""
                        return@withContext Result.failure(Exception(extractReadableHttpError(responseCode, errBody)))
                    }
                } finally {
                    currentConnection?.disconnect()
                }
            }

            Result.failure(Exception("Terlalu banyak redirect dari server Google Drive ($maxRedirects kali)"))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            t.printStackTrace()
            val message = when (t) {
                is OutOfMemoryError -> "Memori HP tidak mencukupi saat mengunggah KMZ."
                else -> t.message ?: "Gagal menghubungi server Google Drive"
            }
            Result.failure(Exception(message, t))
        }
    }
}
