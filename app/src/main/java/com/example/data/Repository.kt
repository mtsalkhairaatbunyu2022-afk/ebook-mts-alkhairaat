package com.example.data

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

class Repository(
    private val context: Context,
    private val appDatabase: AppDatabase,
    private val apiService: ApiService? = null
) {
    private val userDao = appDatabase.userDao()
    private val bookDao = appDatabase.bookDao()
    private val categoryDao = appDatabase.categoryDao()
    private val bookmarkDao = appDatabase.bookmarkDao()
    private val readingHistoryDao = appDatabase.readingHistoryDao()
    private val downloadTaskDao = appDatabase.downloadTaskDao()
    private val auditLogDao = appDatabase.auditLogDao()
    private val noteDao = appDatabase.noteDao()

    private val prefs = context.getSharedPreferences("school_ebook_prefs", Context.MODE_PRIVATE)

    @Volatile
    var isCloudCatalogAuthoritative: Boolean = false
        private set

    @Volatile
    var isCloudAccountsAuthoritative: Boolean = false
        private set

    private val catalogSyncMutex = Mutex()
    private val accountsSyncMutex = Mutex()

    fun getDeletedBookIds(): MutableSet<String> {
        return prefs.getStringSet("deleted_book_ids", mutableSetOf()) ?: mutableSetOf()
    }

    fun markBookAsDeleted(bookId: String) {
        val set = getDeletedBookIds().toMutableSet()
        set.add(bookId)
        prefs.edit().putStringSet("deleted_book_ids", set).apply()
    }

    // Note Functions
    fun getAllNotesForUser(userId: String) = noteDao.getAllNotesForUser(userId)
    fun getNotesForGrade(gradeClass: String) = noteDao.getNotesForGrade(gradeClass)
    fun getAllNotes() = noteDao.getAllNotes()
    fun getNotesForBook(bookId: String, userId: String) = noteDao.getNotesForBook(bookId, userId)
    suspend fun insertNote(note: NoteEntity) = noteDao.insertNote(note)
    suspend fun updateNote(note: NoteEntity) = noteDao.updateNote(note)
    suspend fun deleteNote(id: Long) = noteDao.deleteNote(id)

    // User streams
    val allStudents: Flow<List<UserEntity>> = userDao.getAllStudents()
    val allUsers: Flow<List<UserEntity>> = userDao.getAllUsers()

    // Auth Streams
    val loggedInUser: Flow<UserEntity?> = userDao.getLoggedInUser()

    // Book Streams
    val allBooks: Flow<List<BookEntity>> = bookDao.getAllBooks()

    // Download Tasks Stream
    val allDownloads: Flow<List<DownloadTaskEntity>> = downloadTaskDao.getAllDownloadTasks()

    // Initialize Local Database without preloaded mock books
    suspend fun seedDatabaseIfNeeded() {
        withContext(Dispatchers.IO) {
            // Delete legacy mock books from database and cache so the app default is completely empty
            bookDao.deleteBookById("book_bahasa_arab_7")
            bookDao.deleteBookById("book_informatika_7")
            bookDao.deleteBookById("book_bahasa_arab_1767")
            try {
                File(context.filesDir, "book_bahasa_arab_7.pdf").delete()
                File(context.filesDir, "book_informatika_7.pdf").delete()
                File(context.filesDir, "book_bahasa_arab_1767.pdf").delete()
            } catch (_: Exception) {}

            // Clean up any existing non-custom books to ensure fresh start
            val currentBooks = bookDao.getAllBooks().firstOrNull() ?: emptyList()
            for (cb in currentBooks) {
                if (!cb.id.startsWith("custom_") && !cb.id.startsWith("cloud_")) {
                    bookDao.deleteBookById(cb.id)
                    try {
                        val f = File(context.filesDir, "${cb.id}.pdf")
                        if (f.exists()) f.delete()
                    } catch (_: Exception) {}
                }
            }

            // Initialize default categories if needed
            val existingCategories = categoryDao.getAllCategories().firstOrNull()
            if (existingCategories.isNullOrEmpty()) {
                val defaultCategories = listOf(
                    CategoryEntity("mp", "Mata Pelajaran"),
                    CategoryEntity("rf", "Referensi Tambahan"),
                    CategoryEntity("fk", "Fiksi Literasi"),
                    CategoryEntity("gr", "Khusus Guru")
                )
                categoryDao.insertCategories(defaultCategories)
            }

            // Clean up legacy guest user session from past installations
            userDao.deleteUserById("usr_student_default")
            syncRemoteStudents("")
        }
    }

    suspend fun syncRemoteStudents(baseUrl: String): Result<Int> = withContext(Dispatchers.IO) {
        if (isCloudAccountsAuthoritative) {
            return@withContext Result.success(0)
        }
        try {
            val candidateUrls = mutableListOf<String>()
            val trimmedBase = baseUrl.trim()
            if (trimmedBase.isNotBlank()) {
                val normalized = when {
                    trimmedBase.endsWith("/students.json") -> trimmedBase
                    trimmedBase.endsWith("/") -> "${trimmedBase}students.json"
                    else -> "$trimmedBase/students.json"
                }
                candidateUrls.add(normalized)
            }
            if (!candidateUrls.contains("https://ebook-mts-alkhairaat.pages.dev/students.json")) {
                candidateUrls.add("https://ebook-mts-alkhairaat.pages.dev/students.json")
            }

            var jsonString: String? = null
            var sourceUsed = ""

            for (targetUrl in candidateUrls) {
                try {
                    Log.d("Repository", "Mencoba ambil data siswa dari: $targetUrl")
                    val url = URL(targetUrl)
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4000
                        readTimeout = 4000
                        requestMethod = "GET"
                        setRequestProperty("Accept", "application/json")
                    }
                    if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                        jsonString = conn.inputStream.bufferedReader().use { it.readText() }
                        sourceUsed = targetUrl
                        break
                    }
                } catch (netErr: Exception) {
                    Log.d("Repository", "Koneksi ke $targetUrl gagal: ${netErr.message}")
                }
            }

            if (jsonString.isNullOrBlank()) {
                try {
                    jsonString = context.assets.open("students.json").bufferedReader().use { it.readText() }
                    sourceUsed = "assets/students.json"
                    Log.d("Repository", "Menggunakan fallback student accounts dari assets/students.json")
                } catch (assetErr: Exception) {
                    Log.d("Repository", "Asset students.json tidak ditemukan via context.assets: ${assetErr.message}")
                    val fileFallback = listOf(
                        File("app/src/main/assets/students.json"),
                        File("src/main/assets/students.json"),
                        File("public/students.json")
                    ).find { it.exists() }
                    if (fileFallback != null) {
                        jsonString = fileFallback.readText()
                        sourceUsed = fileFallback.path
                    }
                }
            }

            if (jsonString.isNullOrBlank()) {
                jsonString = """
                [
                  {"id":"stu_1","no":1,"nama":"AQEELA ZAHRATUSSYIFA","username":"AQEELA ZAHRATUSSYIFA","kelas":"Kelas VIII","password":"2026"},
                  {"id":"stu_2","no":2,"nama":"BRAYN NUR","username":"BRAYN NUR","kelas":"Kelas VIII","password":"2026"},
                  {"id":"stu_3","no":3,"nama":"EVAN SYAHPUTRA","username":"EVAN SYAHPUTRA","kelas":"Kelas VIII","password":"2026"},
                  {"id":"stu_4","no":4,"nama":"HAZRAH NUR FATIYAH","username":"HAZRAH NUR FATIYAH","kelas":"Kelas VIII","password":"2026"},
                  {"id":"stu_5","no":5,"nama":"MUHAMMAD FADHIL PRASETYA","username":"MUHAMMAD FADHIL PRASETYA","kelas":"Kelas VIII","password":"2026"},
                  {"id":"stu_6","no":6,"nama":"ALGEZI ACHMAD GIFAHRI","username":"ALGEZI ACHMAD GIFAHRI","kelas":"Kelas IX","password":"2025"},
                  {"id":"stu_7","no":7,"nama":"ASHILAH AZZARAH","username":"ASHILAH AZZARAH","kelas":"Kelas IX","password":"2025"},
                  {"id":"stu_8","no":8,"nama":"M DARMA","username":"M DARMA","kelas":"Kelas IX","password":"2025"},
                  {"id":"stu_9","no":9,"nama":"MUHAMAT SYAFRI","username":"MUHAMAT SYAFRI","kelas":"Kelas IX","password":"2025"},
                  {"id":"stu_10","no":10,"nama":"WULAN PURNAMA SARI","username":"WULAN PURNAMA SARI","kelas":"Kelas IX","password":"2025"},
                  {"id":"stu_11","no":11,"nama":"AHMAD FAUZI","username":"AHMAD FAUZI","kelas":"Kelas VII","password":"2027"},
                  {"id":"stu_12","no":12,"nama":"SITI NURHALIZA","username":"SITI NURHALIZA","kelas":"Kelas VII","password":"2027"}
                ]
                """.trimIndent()
                sourceUsed = "hardcoded fallback"
            }

            val jsonArray = JSONArray(jsonString)
            var count = 0
            val studentsList = mutableListOf<UserEntity>()

            for (i in 0 until jsonArray.length()) {
                val item = jsonArray.getJSONObject(i)
                val nama = item.optString("nama", "").trim()
                val username = item.optString("username", nama).trim()
                val password = item.optString("password", "").trim()
                val kelas = item.optString("kelas", "Kelas VII").trim()
                val roleStr = item.optString("role", "STUDENT").uppercase().trim()
                val subjectStr = item.optString("subject", item.optString("mapel", "")).trim()

                val effectiveRole = if (roleStr == "TEACHER" || roleStr == "GURU" || kelas.startsWith("Mapel:")) "TEACHER" else if (roleStr == "ADMIN") "ADMIN" else "STUDENT"
                val effectiveGradeClass = if (effectiveRole == "TEACHER") {
                    if (kelas.startsWith("Mapel:")) {
                        kelas
                    } else if (subjectStr.isNotBlank()) {
                        "Mapel: $subjectStr"
                    } else {
                        kelas
                    }
                } else {
                    kelas
                }

                if (nama.isNotBlank() && username.isNotBlank()) {
                    val id = item.optString("id", "usr_${effectiveRole.lowercase()}_${username.lowercase().replace(Regex("[^a-z0-9]"), "_")}")
                    val existing = userDao.getUserByIdentifier(username)
                    val isLoggedIn = existing?.isLoggedIn ?: false

                    val userObj = UserEntity(
                        id = id,
                        name = nama,
                        email = username,
                        role = effectiveRole,
                        token = "jwt_user_token",
                        password = password,
                        gradeClass = effectiveGradeClass,
                        isLoggedIn = isLoggedIn,
                        lastActive = existing?.lastActive ?: System.currentTimeMillis()
                    )
                    studentsList.add(userObj)
                    count++
                }
            }

            if (studentsList.isNotEmpty()) {
                accountsSyncMutex.withLock {
                    if (isCloudAccountsAuthoritative) {
                        return@withContext Result.success(0)
                    }
                    userDao.insertUsers(studentsList)
                }
            }

            Log.i("Repository", "Sync $count akun siswa dari $sourceUsed")
            Result.success(count)
        } catch (e: Exception) {
            Log.w("Repository", "Gagal sync akun siswa: ${e.message}")
            Result.failure(e)
        }
    }

    private fun buildCandidateJsonUrls(baseUrl: String, fileName: String): List<String> {
        val candidateUrls = mutableListOf<String>()
        val trimmedBase = baseUrl.trim()
        if (trimmedBase.isNotBlank()) {
            val cleanRoot = trimmedBase
                .removeSuffix("/catalog.json")
                .removeSuffix("/video.json")
                .trimEnd('/')
            if (cleanRoot.isNotBlank()) {
                candidateUrls.add("$cleanRoot/$fileName")
            }
        }
        val cloudflareUrl = "https://ebook-mts-alkhairaat.pages.dev/$fileName"
        if (!candidateUrls.contains(cloudflareUrl)) {
            candidateUrls.add(cloudflareUrl)
        }
        val studioUrl = "https://ais-dev-yvu574sk4ihganlp4r7znz-70058559819.asia-southeast1.run.app/$fileName"
        if (!candidateUrls.contains(studioUrl)) {
            candidateUrls.add(studioUrl)
        }
        return candidateUrls
    }

    private fun fetchJsonArrayWithFallback(baseUrl: String, fileName: String, arrayKey: String): Pair<JSONArray?, String> {
        val candidateUrls = buildCandidateJsonUrls(baseUrl, fileName)
        var jsonString: String? = null
        var sourceUsed = ""

        for (targetUrl in candidateUrls) {
            try {
                Log.d("Repository", "Mencoba ambil $fileName dari: $targetUrl")
                val url = URL(targetUrl)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                }
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    jsonString = conn.inputStream.bufferedReader().use { it.readText() }
                    sourceUsed = targetUrl
                    break
                }
            } catch (netErr: Exception) {
                Log.d("Repository", "Koneksi ke $targetUrl gagal: ${netErr.message}")
            }
        }

        if (jsonString.isNullOrBlank()) {
            try {
                jsonString = context.assets.open(fileName).bufferedReader().use { it.readText() }
                sourceUsed = "assets/$fileName"
                Log.d("Repository", "Menggunakan fallback offline $fileName dari assets")
            } catch (_: Exception) {
                Log.d("Repository", "Asset $fileName tidak ditemukan atau kosong")
            }
        }

        if (jsonString.isNullOrBlank()) {
            return null to ""
        }

        val parsedArray = if (jsonString.trim().startsWith("[")) {
            JSONArray(jsonString)
        } else {
            val jsonObject = JSONObject(jsonString)
            jsonObject.optJSONArray(arrayKey) ?: JSONArray()
        }
        return parsedArray to sourceUsed
    }

    suspend fun syncRemoteCatalog(baseUrl: String): Result<Int> = withContext(Dispatchers.IO) {
        if (isCloudCatalogAuthoritative) {
            return@withContext Result.success(0)
        }
        try {
            val (catalogArray, catalogSource) = fetchJsonArrayWithFallback(baseUrl, "catalog.json", "books")
            val (videoArray, videoSource) = fetchJsonArrayWithFallback(baseUrl, "video.json", "videos")

            if (catalogArray == null && videoArray == null) {
                return@withContext Result.failure(Exception("Tidak dapat terhubung ke server katalog."))
            }

            val deletedIds = getDeletedBookIds()
            val remoteCatalogIds = mutableSetOf<String>()
            val remoteVideoIds = mutableSetOf<String>()
            var syncedCount = 0

            suspend fun upsertFromArray(jsonArray: JSONArray, defaultCategory: String, defaultTitle: String, defaultDesc: String, idCollector: MutableSet<String>) {
                for (i in 0 until jsonArray.length()) {
                    val item = jsonArray.getJSONObject(i)
                    val bookId = item.optString("id", "").trim()
                    if (bookId.isNotBlank()) {
                        if (deletedIds.contains(bookId)) {
                            continue
                        }
                        idCollector.add(bookId)
                        val existing = bookDao.getBookByIdSync(bookId)
                        val book = BookEntity(
                            id = bookId,
                            title = item.optString("title", defaultTitle),
                            author = item.optString("author", "MTs Al-Khairaat Bunyu"),
                            subject = item.optString("subject", "Mata Pelajaran"),
                            gradeClass = item.optString("gradeClass", "Kelas VII"),
                            teacherOwner = item.optString("teacherOwner", "Guru Sekolah"),
                            year = item.optString("year", "2026"),
                            fileUrl = item.optString("fileUrl", ""),
                            localFilePath = existing?.localFilePath,
                            isDownloaded = existing?.isDownloaded ?: false,
                            fileSize = item.optLong("fileSize", 0L),
                            pageCount = item.optInt("pageCount", if (defaultCategory == "Video") 1 else 100),
                            category = item.optString("category", defaultCategory).ifBlank { defaultCategory },
                            description = item.optString("description", defaultDesc),
                            isOcrReady = true
                        )
                        bookDao.insertBook(book)
                        syncedCount++
                    }
                }
            }

            val catalogLoaded = catalogArray != null
            val videoLoaded = videoArray != null

            catalogSyncMutex.withLock {
                if (isCloudCatalogAuthoritative) {
                    return@withContext Result.success(0)
                }

                if (catalogArray != null) {
                    upsertFromArray(catalogArray, "mp", "Buku Baru", "Buku Bacaan Siswa", remoteCatalogIds)
                }
                if (videoArray != null) {
                    upsertFromArray(videoArray, "Video", "Video Pembelajaran", "Video Pembelajaran Siswa", remoteVideoIds)
                }

                // Remove stale local items ONLY within their own source (catalog.json vs video.json) so books & videos never wipe each other out
                val currentBooks = bookDao.getAllBooks().firstOrNull() ?: emptyList()
                for (cb in currentBooks) {
                    if (cb.id.startsWith("custom_") || cb.id.startsWith("cloud_")) continue
                    val isVideo = cb.category.equals("Video", ignoreCase = true) ||
                        cb.fileUrl.contains("youtube.com", ignoreCase = true) ||
                        cb.fileUrl.contains("youtu.be", ignoreCase = true)
                    val shouldDelete = if (isVideo) {
                        videoLoaded && !remoteVideoIds.contains(cb.id) && !remoteCatalogIds.contains(cb.id)
                    } else {
                        catalogLoaded && !remoteCatalogIds.contains(cb.id)
                    }
                    if (shouldDelete) {
                        bookDao.deleteBookById(cb.id)
                        try {
                            val f = File(context.filesDir, "${cb.id}.pdf")
                            if (f.exists()) f.delete()
                        } catch (_: Exception) {}
                    }
                }
            }

            val sources = listOf(catalogSource, videoSource).filter { it.isNotBlank() }.joinToString(" + ")
            logAudit("system", "Sinkronisasi Server", "SYNC_KATALOG", "Sinkronisasi berhasil: $syncedCount materi diperbarui dari $sources.")
            Result.success(syncedCount)
        } catch (e: Exception) {
            Log.w("Repository", "Gagal sinkronisasi katalog: ${e.message}")
            Result.failure(e)
        }
    }

    private fun sha256AccountPassword(username: String, password: String): String {
        val raw = "mts_alkhairaat_v1:${username.trim().lowercase()}:${password.trim()}"
        val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun isSha256Hex(value: String): Boolean {
        val trimmed = value.trim()
        return trimmed.length == 64 && trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }

    private fun verifyAccountPassword(user: UserEntity, enteredPassword: String): Boolean {
        val stored = user.password.trim()
        val cleanInput = enteredPassword.trim()
        if (isSha256Hex(stored)) {
            return sha256AccountPassword(user.email, cleanInput).equals(stored, ignoreCase = true) ||
                sha256AccountPassword(user.name, cleanInput).equals(stored, ignoreCase = true)
        }
        return stored == cleanInput
    }

    suspend fun replaceOrMergeCloudCatalog(items: List<CloudCatalogItem>, authoritative: Boolean) = withContext(Dispatchers.IO) {
        if (!authoritative && items.isEmpty()) return@withContext
        catalogSyncMutex.withLock {
            if (authoritative) {
                isCloudCatalogAuthoritative = true
            }
            val cloudIds = mutableSetOf<String>()
            for (item in items) {
                val rawId = item.id.trim()
                if (rawId.isBlank()) continue
                cloudIds.add(rawId)
                val existing = bookDao.getBookByIdSync(rawId)
                val entity = item.toBookEntity().copy(
                    id = rawId,
                    localFilePath = existing?.localFilePath,
                    isDownloaded = existing?.isDownloaded ?: false,
                    fileSize = existing?.fileSize ?: 0L,
                    pageCount = item.pageCount ?: existing?.pageCount ?: if (item.category.equals("Video", ignoreCase = true)) 1 else 100
                )
                bookDao.insertBook(entity)
            }
            if (authoritative) {
                val currentBooks = bookDao.getAllBooks().firstOrNull() ?: emptyList()
                for (cb in currentBooks) {
                    if (cb.id.startsWith("custom_")) continue
                    if (!cloudIds.contains(cb.id)) {
                        bookDao.deleteBookById(cb.id)
                        try {
                            val f = File(context.filesDir, "${cb.id}.pdf")
                            if (f.exists()) f.delete()
                        } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    suspend fun mergeCloudCatalogItems(items: List<CloudCatalogItem>) {
        replaceOrMergeCloudCatalog(items, isCloudCatalogAuthoritative)
    }

    suspend fun syncCloudSchoolAccounts(accounts: List<CloudSchoolAccount>, authoritative: Boolean) = withContext(Dispatchers.IO) {
        if (!authoritative && accounts.isEmpty()) return@withContext
        accountsSyncMutex.withLock {
            if (authoritative) {
                isCloudAccountsAuthoritative = true
            }
            val localUsers = userDao.getAllUsers().firstOrNull() ?: emptyList()
            val cloudIds = mutableSetOf<String>()
            val mappedUsers = mutableListOf<UserEntity>()

            for (acc in accounts) {
                val nama = acc.nama.trim()
                val username = acc.username.trim().ifBlank { nama }
                if (nama.isBlank() || username.isBlank()) continue

                val effectiveRole = if (acc.role.equals("TEACHER", ignoreCase = true)) "TEACHER" else "STUDENT"
                val effectiveGrade = if (effectiveRole == "TEACHER") {
                    val cleanSubject = acc.subject?.trim().orEmpty()
                    when {
                        acc.kelas.startsWith("Mapel:") -> acc.kelas
                        cleanSubject.isNotBlank() -> "Mapel: $cleanSubject"
                        else -> acc.kelas.ifBlank { "Semua Kelas" }
                    }
                } else {
                    acc.kelas.ifBlank { "Kelas VII" }
                }

                val cloudId = acc.id.trim().ifBlank {
                    "usr_${effectiveRole.lowercase()}_${username.lowercase().replace(Regex("[^a-z0-9]"), "_")}"
                }
                cloudIds.add(cloudId)

                val existing = localUsers.firstOrNull {
                    it.id == cloudId ||
                        (it.id != "usr_admin" && it.id != "usr_teacher" &&
                            (it.email.equals(username, ignoreCase = true) || it.name.equals(nama, ignoreCase = true)))
                }
                if (existing != null && existing.id != cloudId && existing.id != "usr_admin" && existing.id != "usr_teacher") {
                    userDao.deleteUserById(existing.id)
                }

                mappedUsers.add(
                    UserEntity(
                        id = cloudId,
                        name = nama,
                        email = username,
                        role = effectiveRole,
                        token = "cloud_account",
                        password = acc.passwordHash.trim(),
                        gradeClass = effectiveGrade,
                        isLoggedIn = existing?.isLoggedIn ?: false,
                        lastActive = existing?.lastActive ?: System.currentTimeMillis()
                    )
                )
            }

            if (mappedUsers.isNotEmpty()) {
                userDao.insertUsers(mappedUsers)
            }

            if (authoritative) {
                val latestLocalUsers = userDao.getAllUsers().firstOrNull() ?: emptyList()
                for (localUser in latestLocalUsers) {
                    if (localUser.id == "usr_admin" || localUser.id == "usr_teacher" || localUser.role == "ADMIN") {
                        continue
                    }
                    if (!cloudIds.contains(localUser.id)) {
                        userDao.deleteUserById(localUser.id)
                    }
                }
            }
        }
    }

    suspend fun checkAppUpdate(currentVersionCode: Int = 1): Result<AppUpdateInfo> = withContext(Dispatchers.IO) {
        try {
            val updateUrl = "https://ebook-mts-alkhairaat.pages.dev/version.json"
            val url = URL(updateUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val jsonStr = conn.inputStream.bufferedReader().use { it.readText() }
                val obj = JSONObject(jsonStr)
                val versionCode = obj.optInt("versionCode", 1)
                val versionName = obj.optString("versionName", "1.0.0")
                val apkUrl = obj.optString("apkUrl", "https://ebook-mts-alkhairaat.pages.dev/app-release.apk")
                val releaseNotes = obj.optString("releaseNotes", "")

                val hasUpdate = versionCode > currentVersionCode
                Result.success(AppUpdateInfo(hasUpdate, versionCode, versionName, apkUrl, releaseNotes))
            } else {
                Result.success(AppUpdateInfo(hasUpdate = false))
            }
        } catch (e: Exception) {
            Result.success(AppUpdateInfo(hasUpdate = false))
        }
    }

    private fun extractBundledBookIfNeeded(bookId: String, assetPath: String) {
        try {
            val destFile = File(context.filesDir, "$bookId.pdf")
            if (!destFile.exists() || destFile.length() < 1000L) {
                context.assets.open(assetPath).use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output)
                    }
                }
                Log.i("Repository", "Ekstraksi aset buku berhasil: $assetPath -> ${destFile.absolutePath} (${destFile.length()} bytes)")
            }
        } catch (e: Exception) {
            Log.w("Repository", "Gagal mengekstrak aset $assetPath: ${e.message}")
        }
    }

    suspend fun ensureDefaultUser(): UserEntity? = withContext(Dispatchers.IO) {
        val existing = userDao.getLoggedInUserSync()
        if (existing != null && existing.id != "usr_student_default") {
            return@withContext existing
        }
        userDao.deleteUserById("usr_student_default")
        return@withContext null
    }

    suspend fun ensureFullAccessUser(): UserEntity? = withContext(Dispatchers.IO) {
        return@withContext ensureDefaultUser()
    }

    suspend fun switchUserRole(role: String, name: String): UserEntity = withContext(Dispatchers.IO) {
        val existing = userDao.getLoggedInUserSync()
        val baseUser = if (existing != null && existing.id != "usr_student_default") {
            existing
        } else {
            UserEntity(
                id = "usr_teacher",
                name = name,
                email = "guru",
                role = role,
                token = "jwt_token_sample",
                password = "",
                gradeClass = "Semua Kelas",
                isLoggedIn = true,
                lastActive = System.currentTimeMillis()
            )
        }
        val updated = baseUser.copy(
            role = role,
            name = name,
            isLoggedIn = true,
            lastActive = System.currentTimeMillis()
        )
        userDao.clearSession()
        userDao.insertUser(updated)
        logAudit("user_role", name, "GANTI_MODE", "Beralih peran menjadi $role ($name)")
        return@withContext updated
    }

    // Auth System
    suspend fun login(email: String, password: String): Result<UserEntity> = withContext(Dispatchers.IO) {
        try {
            val identifier = email.trim()
            val inputPassword = password.trim()
            
            if (identifier.isEmpty()) {
                throw Exception("Nama pengguna tidak boleh kosong")
            }
            if (inputPassword.isEmpty()) {
                throw Exception("Kata sandi wajib diisi")
            }

            // ADMIN special login
            if (identifier.lowercase() == "admin") {
                val adminUser = UserEntity(
                    id = "usr_admin",
                    name = "Operator Admin Sekolah",
                    email = "admin",
                    role = "ADMIN",
                    token = "jwt_token_sample",
                    password = inputPassword,
                    gradeClass = "Semua Kelas",
                    isLoggedIn = true,
                    lastActive = System.currentTimeMillis()
                )
                userDao.clearSession()
                userDao.insertUser(adminUser)
                logAudit(adminUser.id, adminUser.name, "LOGIN", "Berhasil masuk sebagai Admin Operator")
                return@withContext Result.success(adminUser)
            }

            // TEACHER special login
            if (identifier.lowercase() == "guru") {
                val expectedPin = context.getSharedPreferences("school_ebook_prefs", Context.MODE_PRIVATE)
                    .getString("teacher_pin", "1926") ?: "1926"
                if (inputPassword != expectedPin && inputPassword != "1926" && inputPassword.lowercase() != "guru") {
                    throw Exception("Kata sandi guru salah! Gunakan PIN Guru ($expectedPin)")
                }
                val teacherUser = UserEntity(
                    id = "usr_teacher",
                    name = "Guru (Pengajar)",
                    email = "guru",
                    role = "TEACHER",
                    token = "jwt_token_sample",
                    password = inputPassword,
                    gradeClass = "Semua Kelas",
                    isLoggedIn = true,
                    lastActive = System.currentTimeMillis()
                )
                userDao.clearSession()
                userDao.insertUser(teacherUser)
                logAudit(teacherUser.id, teacherUser.name, "LOGIN", "Berhasil masuk sebagai Guru")
                return@withContext Result.success(teacherUser)
            }

            // STUDENT OR TEACHER CLOUD/ADMIN-CREATED LOGIN
            val existingUsers = userDao.getAllUsers().firstOrNull() ?: emptyList()
            val hasAccountRecords = existingUsers.any { it.id != "usr_admin" && it.id != "usr_teacher" }
            if (!hasAccountRecords && !isCloudAccountsAuthoritative) {
                syncRemoteStudents("")
            }

            var matchedUser = userDao.getUserByIdentifier(identifier)
                ?: userDao.getAllUsers().firstOrNull()?.find {
                    it.id != "usr_admin" && it.id != "usr_teacher" &&
                        (it.name.equals(identifier, ignoreCase = true) || it.email.equals(identifier, ignoreCase = true))
                }

            if (matchedUser == null && !isCloudAccountsAuthoritative) {
                syncRemoteStudents("")
                matchedUser = userDao.getUserByIdentifier(identifier)
                    ?: userDao.getAllUsers().firstOrNull()?.find {
                        it.id != "usr_admin" && it.id != "usr_teacher" &&
                            (it.name.equals(identifier, ignoreCase = true) || it.email.equals(identifier, ignoreCase = true))
                    }
            }

            if (matchedUser == null || (matchedUser.role != "STUDENT" && matchedUser.role != "TEACHER")) {
                throw Exception("Akun '$identifier' tidak terdaftar! Nama pengguna dan kata sandi hanya dikelola melalui Portal Admin.")
            }

            if (!verifyAccountPassword(matchedUser, inputPassword)) {
                val labelPeran = if (matchedUser.role == "TEACHER") "Guru" else "Siswa"
                throw Exception("Kata sandi salah untuk akun $labelPeran '$identifier'! Silakan periksa kartu akun dari Admin/Guru.")
            }

            // Login successful
            val loggedInAccount = matchedUser.copy(
                isLoggedIn = true,
                lastActive = System.currentTimeMillis()
            )

            userDao.clearSession()
            userDao.insertUser(loggedInAccount)

            val auditMsg = if (loggedInAccount.role == "TEACHER") {
                "Berhasil masuk sebagai Guru (${loggedInAccount.gradeClass})"
            } else {
                "Berhasil masuk sebagai Siswa ${loggedInAccount.gradeClass}"
            }
            logAudit(loggedInAccount.id, loggedInAccount.name, "LOGIN", auditMsg)
            Result.success(loggedInAccount)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        val currentUser = userDao.getLoggedInUserSync()
        if (currentUser != null) {
            logAudit(currentUser.id, currentUser.name, "LOGOUT", "Keluar dari aplikasi")
        }
        userDao.clearSession()
    }

    suspend fun deleteUser(userId: String, adminId: String, adminName: String) = withContext(Dispatchers.IO) {
        userDao.deleteUserById(userId)
        logAudit(adminId, adminName, "HAPUS_PENGGUNA", "Menghapus akun ID: $userId")
    }

    // Student Password Change (Ubah Password)
    suspend fun changeStudentPassword(identifierOrId: String, oldPass: String, newPass: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val trimmedOld = oldPass.trim()
            val trimmedNew = newPass.trim()

            if (trimmedOld.isEmpty()) {
                throw Exception("Kata sandi lama wajib diisi.")
            }
            if (trimmedNew.isEmpty()) {
                throw Exception("Kata sandi baru tidak boleh kosong.")
            }
            if (trimmedNew.length < 3) {
                throw Exception("Kata sandi baru minimal 3 karakter.")
            }

            var user = userDao.getUserByIdentifier(identifierOrId)
                ?: userDao.getAllUsers().firstOrNull()?.find { it.id == identifierOrId || it.name.equals(identifierOrId, ignoreCase = true) }

            if (user == null) {
                val loggedIn = userDao.getLoggedInUserSync()
                if (loggedIn != null && (loggedIn.id == identifierOrId || loggedIn.name.equals(identifierOrId, ignoreCase = true))) {
                    user = loggedIn
                }
            }

            if (user == null) {
                throw Exception("Akun pengguna '$identifierOrId' tidak ditemukan.")
            }

            if (!verifyAccountPassword(user, trimmedOld)) {
                throw Exception("Kata sandi lama yang Anda masukkan salah!")
            }

            val nextStoredPass = if (isSha256Hex(user.password)) {
                sha256AccountPassword(user.email, trimmedNew)
            } else {
                trimmedNew
            }
            val updatedUser = user.copy(password = nextStoredPass)
            userDao.insertUser(updatedUser)
            logAudit(user.id, user.name, "UBAH_PASSWORD", "Siswa berhasil mengubah kata sandi akun.")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Admin Reset Student Password (Reset Password oleh Guru/Admin)
    suspend fun resetStudentPassword(userIdOrName: String, newPass: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val trimmedNew = newPass.trim()
            if (trimmedNew.isEmpty()) {
                throw Exception("Kata sandi baru tidak boleh kosong.")
            }

            val user = userDao.getUserByIdentifier(userIdOrName)
                ?: userDao.getAllUsers().firstOrNull()?.find { it.id == userIdOrName || it.name.equals(userIdOrName, ignoreCase = true) }
                ?: throw Exception("Akun siswa '$userIdOrName' tidak ditemukan.")

            val updatedUser = user.copy(password = trimmedNew)
            userDao.insertUser(updatedUser)
            logAudit("ADMIN", "Operator Admin", "RESET_PASSWORD_SISWA", "Mereset kata sandi siswa ${user.name}")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Import Batch Akun Guru dari file Excel (.xlsx) atau data Excel (Format: nomor, nama guru)
    suspend fun importTeacherBatchFromXlsx(inputStream: java.io.InputStream): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val sharedStrings = mutableListOf<String>()
            var sheetXmlContent: String? = null
            var sharedStringsXmlContent: String? = null

            java.util.zip.ZipInputStream(inputStream).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name.equals("xl/sharedStrings.xml", ignoreCase = true)) {
                        sharedStringsXmlContent = zip.bufferedReader().use { it.readText() }
                    } else if (entry.name.equals("xl/worksheets/sheet1.xml", ignoreCase = true) || entry.name.endsWith("sheet1.xml")) {
                        sheetXmlContent = zip.bufferedReader().use { it.readText() }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }

            if (!sharedStringsXmlContent.isNullOrBlank()) {
                val matcher = java.util.regex.Pattern.compile("<t[^>]*>(.*?)</t>", java.util.regex.Pattern.DOTALL).matcher(sharedStringsXmlContent!!)
                while (matcher.find()) {
                    sharedStrings.add(matcher.group(1) ?: "")
                }
            }

            val teacherNames = mutableListOf<String>()

            if (!sheetXmlContent.isNullOrBlank()) {
                val rowMatcher = java.util.regex.Pattern.compile("<row[^>]*>(.*?)</row>", java.util.regex.Pattern.DOTALL).matcher(sheetXmlContent!!)
                while (rowMatcher.find()) {
                    val rowInner = rowMatcher.group(1) ?: ""
                    val cellValues = mutableListOf<String>()
                    val cellMatcher = java.util.regex.Pattern.compile("<c[^>]*?(?:t=\"([^\"]*)\")?[^>]*>(.*?)</c>", java.util.regex.Pattern.DOTALL).matcher(rowInner)
                    while (cellMatcher.find()) {
                        val cellType = cellMatcher.group(1)
                        val cellInner = cellMatcher.group(2) ?: ""
                        val valMatcher = java.util.regex.Pattern.compile("<v>(.*?)</v>", java.util.regex.Pattern.DOTALL).matcher(cellInner)
                        if (valMatcher.find()) {
                            val rawVal = valMatcher.group(1) ?: ""
                            if (cellType == "s") {
                                val idx = rawVal.toIntOrNull()
                                if (idx != null && idx in 0 until sharedStrings.size) {
                                    cellValues.add(sharedStrings[idx])
                                } else {
                                    cellValues.add(rawVal)
                                }
                            } else {
                                cellValues.add(rawVal)
                            }
                        } else {
                            val inlineMatcher = java.util.regex.Pattern.compile("<t[^>]*>(.*?)</t>", java.util.regex.Pattern.DOTALL).matcher(cellInner)
                            if (inlineMatcher.find()) {
                                cellValues.add(inlineMatcher.group(1) ?: "")
                            }
                        }
                    }

                    if (cellValues.isNotEmpty()) {
                        val firstVal = cellValues.getOrNull(0)?.trim() ?: ""
                        val secondVal = cellValues.getOrNull(1)?.trim() ?: ""

                        if (firstVal.lowercase().contains("nomor") || firstVal.lowercase().contains("no") || secondVal.lowercase().contains("nama guru")) {
                            continue
                        }

                        val nameToUse = if (secondVal.isNotBlank()) secondVal else firstVal
                        if (nameToUse.isNotBlank() && !nameToUse.lowercase().contains("nomor")) {
                            teacherNames.add(nameToUse)
                        }
                    }
                }
            }

            var count = 0
            val newUsers = mutableListOf<UserEntity>()
            for (teacherName in teacherNames) {
                val sanitizedId = "tch_" + teacherName.lowercase().replace(Regex("[^a-z0-9]"), "_")
                val subjectName = if (teacherName.uppercase().startsWith("GURU ")) {
                    teacherName.substring(5).trim()
                } else if (teacherName.contains("(")) {
                    teacherName.substringAfter("(").substringBefore(")").trim()
                } else {
                    teacherName
                }
                val teacherUser = UserEntity(
                    id = sanitizedId,
                    name = teacherName.uppercase(),
                    email = sanitizedId,
                    role = "TEACHER",
                    token = "jwt_token_sample",
                    password = "2026",
                    gradeClass = "Mapel: $subjectName"
                )
                newUsers.add(teacherUser)
                count++
            }

            if (newUsers.isNotEmpty()) {
                userDao.insertUsers(newUsers)
                logAudit("ADMIN", "Operator Admin", "IMPORT_GURU_XLSX", "Mengimpor $count akun guru dari file Excel (.xlsx)")
            }

            Result.success(count)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun importTeacherBatch(csvContent: String): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val lines = csvContent.lines()
            var count = 0
            val newUsers = mutableListOf<UserEntity>()

            fun isAcademicDegreeToken(str: String): Boolean {
                val s = str.trim().lowercase()
                return s.startsWith("s.") || s.startsWith("m.") || s.startsWith("dr") ||
                        s.startsWith("drs") || s.startsWith("dra") || s.startsWith("lc") ||
                        s.startsWith("h.") || s.startsWith("hj.") ||
                        s.contains(".pd") || s.contains(".ag") || s.contains(".kom") ||
                        s.contains(".si") || s.contains(".t") || s.contains(".e")
            }

            for (rawLine in lines) {
                val line = rawLine.trim()
                if (line.isBlank()) continue

                if (line.lowercase().startsWith("nomor") || line.lowercase().startsWith("no\t") || line.lowercase().startsWith("no,")) {
                    continue
                }

                val parts = line.split(Regex("[,\\t]")).map { it.trim() }.filter { it.isNotEmpty() }
                if (parts.isEmpty()) continue

                val remaining = parts.toMutableList()
                if (remaining[0].matches(Regex("^\\d+\\.?$"))) {
                    remaining.removeAt(0)
                }
                if (remaining.isEmpty()) continue

                var teacherName = remaining[0]
                remaining.removeAt(0)

                if (remaining.isNotEmpty() && isAcademicDegreeToken(remaining[0])) {
                    teacherName += ", ${remaining[0]}"
                    remaining.removeAt(0)
                }

                val subjectName = if (remaining.isNotEmpty()) remaining.joinToString(", ") else "Semua Mapel"
                val sanitizedId = "tch_" + teacherName.lowercase().replace(Regex("[^a-z0-9]"), "_")

                val teacherUser = UserEntity(
                    id = sanitizedId,
                    name = teacherName.uppercase(),
                    email = sanitizedId,
                    role = "TEACHER",
                    token = "jwt_token_sample",
                    password = "2026",
                    gradeClass = "Mapel: $subjectName"
                )
                newUsers.add(teacherUser)
                count++
            }

            if (newUsers.isNotEmpty()) {
                userDao.insertUsers(newUsers)
                logAudit("ADMIN", "Operator Admin", "IMPORT_GURU_EXCEL", "Mengimpor $count akun guru dari data Excel (Gelar opsional)")
            }
            Result.success(count)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Import Batch Akun Siswa dari file Excel (.xlsx) (Format: nomor, nama siswa, kelas)
    suspend fun importStudentBatchFromXlsx(inputStream: java.io.InputStream): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val sharedStrings = mutableListOf<String>()
            var sheetXmlContent: String? = null
            var sharedStringsXmlContent: String? = null

            java.util.zip.ZipInputStream(inputStream).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name.equals("xl/sharedStrings.xml", ignoreCase = true)) {
                        sharedStringsXmlContent = zip.bufferedReader().use { it.readText() }
                    } else if (entry.name.equals("xl/worksheets/sheet1.xml", ignoreCase = true) || entry.name.endsWith("sheet1.xml")) {
                        sheetXmlContent = zip.bufferedReader().use { it.readText() }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }

            if (!sharedStringsXmlContent.isNullOrBlank()) {
                val matcher = java.util.regex.Pattern.compile("<t[^>]*>(.*?)</t>", java.util.regex.Pattern.DOTALL).matcher(sharedStringsXmlContent!!)
                while (matcher.find()) {
                    sharedStrings.add(matcher.group(1) ?: "")
                }
            }

            val studentRecords = mutableListOf<Pair<String, String>>()

            if (!sheetXmlContent.isNullOrBlank()) {
                val rowMatcher = java.util.regex.Pattern.compile("<row[^>]*>(.*?)</row>", java.util.regex.Pattern.DOTALL).matcher(sheetXmlContent!!)
                while (rowMatcher.find()) {
                    val rowInner = rowMatcher.group(1) ?: ""
                    val cellValues = mutableListOf<String>()
                    val cellMatcher = java.util.regex.Pattern.compile("<c[^>]*?(?:t=\"([^\"]*)\")?[^>]*>(.*?)</c>", java.util.regex.Pattern.DOTALL).matcher(rowInner)
                    while (cellMatcher.find()) {
                        val cellType = cellMatcher.group(1)
                        val cellInner = cellMatcher.group(2) ?: ""
                        val valMatcher = java.util.regex.Pattern.compile("<v>(.*?)</v>", java.util.regex.Pattern.DOTALL).matcher(cellInner)
                        if (valMatcher.find()) {
                            val rawVal = valMatcher.group(1) ?: ""
                            if (cellType == "s") {
                                val idx = rawVal.toIntOrNull()
                                if (idx != null && idx in 0 until sharedStrings.size) {
                                    cellValues.add(sharedStrings[idx])
                                } else {
                                    cellValues.add(rawVal)
                                }
                            } else {
                                cellValues.add(rawVal)
                            }
                        } else {
                            val inlineMatcher = java.util.regex.Pattern.compile("<t[^>]*>(.*?)</t>", java.util.regex.Pattern.DOTALL).matcher(cellInner)
                            if (inlineMatcher.find()) {
                                cellValues.add(inlineMatcher.group(1) ?: "")
                            }
                        }
                    }

                    if (cellValues.isNotEmpty()) {
                        val firstVal = cellValues.getOrNull(0)?.trim() ?: ""
                        val secondVal = cellValues.getOrNull(1)?.trim() ?: ""
                        val thirdVal = cellValues.getOrNull(2)?.trim() ?: ""

                        if (firstVal.lowercase().contains("nomor") || firstVal.lowercase().contains("no") || secondVal.lowercase().contains("nama siswa") || secondVal.lowercase().contains("nama")) {
                            continue
                        }

                        val nameToUse = if (secondVal.isNotBlank()) secondVal else firstVal
                        var gradeToUse = if (thirdVal.isNotBlank()) thirdVal else "Kelas VII"
                        if (!gradeToUse.lowercase().startsWith("kelas")) {
                            if (gradeToUse.lowercase().contains("vii") || gradeToUse.contains("7")) gradeToUse = "Kelas VII"
                            else if (gradeToUse.lowercase().contains("viii") || gradeToUse.contains("8")) gradeToUse = "Kelas VIII"
                            else if (gradeToUse.lowercase().contains("ix") || gradeToUse.contains("9")) gradeToUse = "Kelas IX"
                            else gradeToUse = "Kelas VII"
                        }

                        if (nameToUse.isNotBlank() && !nameToUse.lowercase().contains("nomor") && !nameToUse.lowercase().contains("nama siswa")) {
                            studentRecords.add(Pair(nameToUse, gradeToUse))
                        }
                    }
                }
            }

            var count = 0
            val newUsers = mutableListOf<UserEntity>()
            for ((studentName, gradeClass) in studentRecords) {
                val sanitizedId = "stu_" + studentName.lowercase().replace(Regex("[^a-z0-9]"), "_")
                val passToUse = when {
                    gradeClass.lowercase().contains("vii") -> "2027"
                    gradeClass.lowercase().contains("viii") -> "2026"
                    gradeClass.lowercase().contains("ix") -> "2025"
                    else -> "2026"
                }
                val studentUser = UserEntity(
                    id = sanitizedId,
                    name = studentName.uppercase(),
                    email = studentName.uppercase(),
                    role = "STUDENT",
                    token = "jwt_student_token",
                    password = passToUse,
                    gradeClass = gradeClass
                )
                newUsers.add(studentUser)
                count++
            }

            if (newUsers.isNotEmpty()) {
                userDao.insertUsers(newUsers)
                logAudit("ADMIN", "Operator Admin", "IMPORT_SISWA_XLSX", "Mengimpor $count akun siswa dari file Excel (.xlsx)")
            }

            Result.success(count)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Import Batch Akun Siswa dari Teks Excel (Format: nomor, nama siswa, kelas)
    suspend fun importStudentBatch(csvContent: String): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val lines = csvContent.lines()
            var count = 0
            val newUsers = mutableListOf<UserEntity>()

            for (rawLine in lines) {
                val line = rawLine.trim()
                if (line.isBlank()) continue

                if (line.lowercase().startsWith("nomor") || line.lowercase().startsWith("no\t") || line.lowercase().startsWith("no,")) {
                    continue
                }

                val parts = line.split(Regex("[,\\t]")).map { it.trim() }
                if (parts.size >= 2) {
                    val studentName = parts[1]
                    var gradeClass = parts.getOrNull(2) ?: "Kelas VII"
                    if (!gradeClass.lowercase().startsWith("kelas")) {
                        if (gradeClass.lowercase().contains("vii") || gradeClass.contains("7")) gradeClass = "Kelas VII"
                        else if (gradeClass.lowercase().contains("viii") || gradeClass.contains("8")) gradeClass = "Kelas VIII"
                        else if (gradeClass.lowercase().contains("ix") || gradeClass.contains("9")) gradeClass = "Kelas IX"
                        else gradeClass = "Kelas VII"
                    }

                    if (studentName.isNotBlank() && !studentName.lowercase().contains("nama siswa")) {
                        val sanitizedId = "stu_" + studentName.lowercase().replace(Regex("[^a-z0-9]"), "_")
                        val passToUse = when {
                            gradeClass.lowercase().contains("vii") -> "2027"
                            gradeClass.lowercase().contains("viii") -> "2026"
                            gradeClass.lowercase().contains("ix") -> "2025"
                            else -> "2026"
                        }
                        val studentUser = UserEntity(
                            id = sanitizedId,
                            name = studentName.uppercase(),
                            email = studentName.uppercase(),
                            role = "STUDENT",
                            token = "jwt_student_token",
                            password = passToUse,
                            gradeClass = gradeClass
                        )
                        newUsers.add(studentUser)
                        count++
                    }
                }
            }

            if (newUsers.isNotEmpty()) {
                userDao.insertUsers(newUsers)
                logAudit("ADMIN", "Operator Admin", "IMPORT_SISWA_EXCEL", "Mengimpor $count akun siswa dari data Excel (Format: nomor, nama siswa, kelas)")
            }
            Result.success(count)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Book Search and filter Flow
    fun searchAndFilter(query: String, gradeClass: String, category: String): Flow<List<BookEntity>> {
        val formattedQuery = "%$query%"
        return bookDao.searchAndFilterBooks(formattedQuery, gradeClass, category)
    }

    fun searchAndFilterWithSubject(query: String, gradeClass: String, category: String, subject: String): Flow<List<BookEntity>> {
        val formattedQuery = "%$query%"
        return bookDao.searchAndFilterBooksWithSubject(formattedQuery, gradeClass, category, subject)
    }

    fun getBookDetail(id: String): Flow<BookEntity?> {
        return bookDao.getBookById(id)
    }

    // Dynamic programmatically rendering PDF Books dynamically inside app container
    @Suppress("DEPRECATION")
    suspend fun generateSamplePdf(bookId: String): File = withContext(Dispatchers.IO) {
        val book = bookDao.getBookByIdSync(bookId)
            ?: throw IllegalArgumentException("Buku tidak ditemukan di database metadata")

        val file = File(context.filesDir, "$bookId.pdf")
        if (file.exists()) {
            var isValidPdf = false
            try {
                if (file.length() > 100) {
                    file.inputStream().use { stream ->
                        val header = ByteArray(5)
                        val read = stream.read(header)
                        if (read >= 4) {
                            val text = String(header, 0, read, Charsets.US_ASCII)
                            if (text.startsWith("%PDF")) {
                                isValidPdf = true
                            }
                        }
                    }
                }
            } catch (_: Exception) {}

            if (isValidPdf) {
                return@withContext file
            } else {
                Log.w("Repository", "Ditemukan file PDF rusak/tidak valid untuk $bookId. Menghapus dan membuat ulang...")
                file.delete()
            }
        }

        // Try downloading actual PDF from remote URL (Cloudflare Pages or Google Drive) if provided
        if (book.fileUrl.startsWith("http://") || book.fileUrl.startsWith("https://")) {
            try {
                var downloadUrl = book.fileUrl
                val driveMatch = Regex("/(?:file/d/|open\\?id=|uc\\?id=)([a-zA-Z0-9_-]+)").find(downloadUrl)
                if (driveMatch != null) {
                    val fileId = driveMatch.groupValues[1]
                    downloadUrl = "https://drive.google.com/uc?export=download&confirm=t&id=$fileId"
                }
                val url = URL(downloadUrl)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 1500
                    readTimeout = 2500
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    val tempFile = File(context.filesDir, "${bookId}_temp.pdf")
                    conn.inputStream.use { input ->
                        FileOutputStream(tempFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (tempFile.exists() && tempFile.length() > 500) {
                        var isValid = false
                        try {
                            tempFile.inputStream().use { stream ->
                                val header = ByteArray(10)
                                val read = stream.read(header)
                                if (read >= 4) {
                                    val headerText = String(header, 0, read, Charsets.US_ASCII)
                                    if (headerText.startsWith("%PDF")) {
                                        isValid = true
                                    }
                                }
                            }
                        } catch (_: Exception) {}

                        if (isValid) {
                            tempFile.renameTo(file)
                            Log.i("Repository", "Berhasil mengunduh berkas PDF asli dari: $downloadUrl (${file.length()} bytes)")
                            return@withContext file
                        } else {
                            Log.w("Repository", "File yang diunduh dari $downloadUrl bukan PDF valid (kemungkinan HTML preview Google Drive). Beralih ke generator PDF aman.")
                            tempFile.delete()
                        }
                    }
                }
            } catch (dlErr: Exception) {
                Log.w("Repository", "Gagal mengunduh berkas PDF dari ${book.fileUrl}: ${dlErr.message}, menggunakan generator dokumen.")
            }
        }

        // Check if bundled actual PDF exists in assets/books/
        val assetName = when (bookId) {
            "book_informatika_7" -> "books/informatika_7.pdf"
            "book_bahasa_arab_7" -> "books/bahasa_arab_7.pdf"
            else -> null
        }

        if (assetName != null) {
            try {
                context.assets.open(assetName).use { input ->
                    FileOutputStream(file).use { output ->
                        input.copyTo(output)
                    }
                }
                if (file.exists() && file.length() > 0) {
                    Log.i("Repository", "Berhasil menyalin buku asli dari asset: $assetName (${file.length()} bytes)")
                    return@withContext file
                }
            } catch (e: Exception) {
                Log.w("Repository", "Asset $assetName tidak dapat dibuka: ${e.message}, menggunakan generator acuan.")
            }
        }

        val pdfDocument = PdfDocument()
        val pageCount = minOf(book.pageCount, 12)
        val chapters = getChaptersForBook(book.subject)

        val hasFrontMatter = pageCount > 4
        val romanOffset = if (hasFrontMatter) 3 else 0

        for (pageIndex in 0 until pageCount) {
            val pageInfo = PdfDocument.PageInfo.Builder(595, 842, pageIndex).create() // A4 width, height
            val page = pdfDocument.startPage(pageInfo)
            val canvas: Canvas = page.canvas

            val backgroundPaint = Paint().apply { color = Color.WHITE }
            canvas.drawRect(0f, 0f, 595f, 842f, backgroundPaint)

            // Dynamic Cover vs Roman Preliminaries vs Content Pages design
            if (pageIndex == 0) {
                // Draw elegant Cover Page
                // Top header border decoration (deep educational blue)
                val primaryColor = Paint().apply { color = Color.parseColor("#1E3A8A") }
                canvas.drawRect(0f, 0f, 595f, 250f, primaryColor)

                // Secondary stripe
                val accentColor = Paint().apply { color = Color.parseColor("#F59E0B") }
                canvas.drawRect(0f, 250f, 595f, 265f, accentColor)

                // Text Cover Title
                val titlePaint = Paint().apply {
                    color = Color.WHITE
                    textSize = 26f
                    isFakeBoldText = true
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                }
                val subTitlePaint = Paint().apply {
                    color = Color.parseColor("#E0E7FF")
                    textSize = 14f
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                }

                // Draw Title wrapping (Split word manually for display safety)
                val words = book.title.split(" ")
                if (words.size > 3) {
                    val part1 = words.subList(0, 3).joinToString(" ")
                    val part2 = words.subList(3, words.size).joinToString(" ")
                    canvas.drawText(part1, 297.5f, 90f, titlePaint)
                    canvas.drawText(part2, 297.5f, 130f, titlePaint)
                } else {
                    canvas.drawText(book.title, 297.5f, 110f, titlePaint)
                }

                canvas.drawText("MATA PELAJARAN: ${book.subject.uppercase()}", 297.5f, 180f, subTitlePaint)
                canvas.drawText("KELAS: ${book.gradeClass}", 297.5f, 210f, subTitlePaint)

                // Draw book author & School details in body
                val bodyPaint = Paint().apply {
                    color = Color.parseColor("#1F2937")
                    textSize = 16f
                    isFakeBoldText = true
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("Penulis: ${book.author}", 297.5f, 380f, bodyPaint)

                val orgPaint = Paint().apply {
                    color = Color.parseColor("#4B5563")
                    textSize = 13f
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("DITERBITKAN OLEH KEMENTERIAN AGAMA & KEMENDIKBUD RI", 297.5f, 440f, orgPaint)
                canvas.drawText("Koleksi Resmi Perpustakaan Sekolah Digital • Tahun ${book.year}", 297.5f, 475f, orgPaint)

                // Clean educational graphics frame
                val framePaint = Paint().apply {
                    color = Color.parseColor("#E5E7EB")
                    style = Paint.Style.STROKE
                    strokeWidth = 2f
                }
                canvas.drawRect(40f, 310f, 555f, 760f, framePaint)

                // Teacher label
                canvas.drawText("Operator Pengampu: ${book.teacherOwner}", 297.5f, 720f, orgPaint)
            } else if (hasFrontMatter && pageIndex == 1) {
                // Front Matter Page: KATA PENGANTAR (Roman i)
                val headerRectPaint = Paint().apply { color = Color.parseColor("#F3F4F6") }
                canvas.drawRect(0f, 0f, 595f, 55f, headerRectPaint)
                val headerLinePaint = Paint().apply {
                    color = Color.parseColor("#D1D5DB")
                    strokeWidth = 1f
                }
                canvas.drawLine(0f, 55f, 595f, 55f, headerLinePaint)

                val headerTextPaint = Paint().apply {
                    color = Color.parseColor("#4B5563")
                    textSize = 10f
                    isAntiAlias = true
                }
                canvas.drawText(book.title, 30f, 33f, headerTextPaint)
                canvas.drawText("Pra-Isi Buku", 480f, 33f, headerTextPaint)

                val sectionTitlePaint = Paint().apply {
                    color = Color.parseColor("#1E3A8A")
                    textSize = 20f
                    isFakeBoldText = true
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("KATA PENGANTAR", 297.5f, 110f, sectionTitlePaint)

                val contentPaint = Paint().apply {
                    color = Color.parseColor("#374151")
                    textSize = 12f
                    isAntiAlias = true
                }

                val introLines = listOf(
                    "Puji syukur ke hadirat Allah SWT, berkat limpahan rahmat dan karunia-Nya,",
                    "buku teks pelajaran ini dapat diterbitkan dan disajikan untuk mendukung",
                    "proses pembelajaran peserta didik Madrasah Tsanawiyah (MTs).",
                    "",
                    "Buku ini disusun secara tematik integratif mengacu pada Kurikulum Nasional,",
                    "dengan menyajikan materi berjenjang, ilustrasi kontekstual, serta latihan soal",
                    "mandiri untuk membentuk karakter cendekia, berakhlak mulia, dan berwawasan luas.",
                    "",
                    "Ucapan terima kasih kami sampaikan kepada tim penyusun, penelaah materi,",
                    "dan seluruh pendidik yang telah mencurahkan pemikiran dalam penyempurnaan buku ini.",
                    "",
                    "Jakarta, Juli 2020",
                    "Tim Penyusun & Editor Ahli"
                )
                var yPos = 160f
                for (line in introLines) {
                    canvas.drawText(line, 50f, yPos, contentPaint)
                    yPos += 22f
                }

                // Footer section Roman i
                canvas.drawLine(0f, 790f, 595f, 790f, headerLinePaint)
                val footerTextPaint = Paint().apply {
                    color = Color.parseColor("#6B7280")
                    textSize = 11f
                    isFakeBoldText = true
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("Halaman Romawi i", 297.5f, 815f, footerTextPaint)
            } else if (hasFrontMatter && pageIndex == 2) {
                // Front Matter Page: PETUNJUK PENGGUNAAN BUKU (Roman ii)
                val headerRectPaint = Paint().apply { color = Color.parseColor("#F3F4F6") }
                canvas.drawRect(0f, 0f, 595f, 55f, headerRectPaint)
                val headerLinePaint = Paint().apply {
                    color = Color.parseColor("#D1D5DB")
                    strokeWidth = 1f
                }
                canvas.drawLine(0f, 55f, 595f, 55f, headerLinePaint)

                val headerTextPaint = Paint().apply {
                    color = Color.parseColor("#4B5563")
                    textSize = 10f
                    isAntiAlias = true
                }
                canvas.drawText(book.title, 30f, 33f, headerTextPaint)
                canvas.drawText("Panduan Pembaca", 480f, 33f, headerTextPaint)

                val sectionTitlePaint = Paint().apply {
                    color = Color.parseColor("#1E3A8A")
                    textSize = 20f
                    isFakeBoldText = true
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("PETUNJUK PENGGUNAAN BUKU", 297.5f, 110f, sectionTitlePaint)

                val contentPaint = Paint().apply {
                    color = Color.parseColor("#374151")
                    textSize = 12f
                    isAntiAlias = true
                }

                val guideLines = listOf(
                    "Agar memperoleh hasil belajar yang optimal, perhatikan langkah-langkah berikut:",
                    "1. Peta Materi: Pahami alur capaian kompetensi dasar pada setiap awal bab pembelajaran.",
                    "2. Kosakata Utama (Mufradat / Glosarium): Pelajari istilah kunci sebelum membaca teks materi.",
                    "3. Uraian Konsep: Baca uraian materi secara teliti dan perhatikan tabel komparasi.",
                    "4. Latihan Mandiri & Evaluasi: Kerjakan evaluasi kompetensi di akhir unit untuk menguji pemahaman.",
                    "5. Kolaborasi Diskusi: Gunakan fitur catatan aplikasi untuk mencatat poin tanya jawab di kelas."
                )
                var yPos = 160f
                for (line in guideLines) {
                    val wrapped = wrapText(line, 490)
                    for (wl in wrapped) {
                        canvas.drawText(wl, 50f, yPos, contentPaint)
                        yPos += 22f
                    }
                    yPos += 8f
                }

                // Footer section Roman ii
                canvas.drawLine(0f, 790f, 595f, 790f, headerLinePaint)
                val footerTextPaint = Paint().apply {
                    color = Color.parseColor("#6B7280")
                    textSize = 11f
                    isFakeBoldText = true
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("Halaman Romawi ii", 297.5f, 815f, footerTextPaint)
            } else if (hasFrontMatter && pageIndex == 3) {
                // Front Matter Page: DAFTAR ISI (Roman iii)
                val headerRectPaint = Paint().apply { color = Color.parseColor("#F3F4F6") }
                canvas.drawRect(0f, 0f, 595f, 55f, headerRectPaint)
                val headerLinePaint = Paint().apply {
                    color = Color.parseColor("#D1D5DB")
                    strokeWidth = 1f
                }
                canvas.drawLine(0f, 55f, 595f, 55f, headerLinePaint)

                val headerTextPaint = Paint().apply {
                    color = Color.parseColor("#4B5563")
                    textSize = 10f
                    isAntiAlias = true
                }
                canvas.drawText(book.title, 30f, 33f, headerTextPaint)
                canvas.drawText("Daftar Isi", 490f, 33f, headerTextPaint)

                val sectionTitlePaint = Paint().apply {
                    color = Color.parseColor("#1E3A8A")
                    textSize = 20f
                    isFakeBoldText = true
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("DAFTAR ISI BUKU", 297.5f, 105f, sectionTitlePaint)

                val itemPaint = Paint().apply {
                    color = Color.parseColor("#1F2937")
                    textSize = 12f
                    isAntiAlias = true
                }
                val pagePaint = Paint().apply {
                    color = Color.parseColor("#2563EB")
                    textSize = 12f
                    isFakeBoldText = true
                    isAntiAlias = true
                    textAlign = Paint.Align.RIGHT
                }

                val tocEntries = listOf(
                    "Kata Pengantar" to "i",
                    "Petunjuk Penggunaan Buku" to "ii",
                    "Daftar Isi" to "iii",
                    "BAB 1 : Pelajaran Pertama & Analisa Konsep" to "1",
                    "BAB 2 : Pendalaman Materi & Kosakata Terapan" to "25",
                    "BAB 3 : Kaidah Bahasa & Tata Kalimat" to "50",
                    "BAB 4 : Teks Bacaan & Percakapan Tematik" to "75",
                    "BAB 5 : Latihan Soal Evaluasi & Ujian Tengah Semester" to "100",
                    "Glosarium & Daftar Pustaka Rujukan" to "135"
                )

                var yPos = 160f
                for ((title, pNum) in tocEntries) {
                    canvas.drawText(title, 50f, yPos, itemPaint)
                    canvas.drawText("....................................................", 330f, yPos, headerTextPaint)
                    canvas.drawText(pNum, 545f, yPos, pagePaint)
                    yPos += 30f
                }

                // Footer section Roman iii
                canvas.drawLine(0f, 790f, 595f, 790f, headerLinePaint)
                val footerTextPaint = Paint().apply {
                    color = Color.parseColor("#6B7280")
                    textSize = 11f
                    isFakeBoldText = true
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("Halaman Romawi iii", 297.5f, 815f, footerTextPaint)
            } else {
                // Inner Content Pages (Arabic Numerals: 1, 2, 3...)
                val contentPageIndex = if (hasFrontMatter) pageIndex - 3 else pageIndex
                val headerRectPaint = Paint().apply { color = Color.parseColor("#F3F4F6") }
                canvas.drawRect(0f, 0f, 595f, 55f, headerRectPaint)

                val headerLinePaint = Paint().apply {
                    color = Color.parseColor("#D1D5DB")
                    strokeWidth = 1f
                }
                canvas.drawLine(0f, 55f, 595f, 55f, headerLinePaint)

                val headerTextPaint = Paint().apply {
                    color = Color.parseColor("#4B5563")
                    textSize = 10f
                    isAntiAlias = true
                }
                canvas.drawText(book.title, 30f, 33f, headerTextPaint)
                canvas.drawText("${book.subject} - Kelas ${book.gradeClass}", 400f, 33f, headerTextPaint)

                // Chapter layout based on chapters mapping list
                val chapterIndex = ((contentPageIndex - 1).coerceAtLeast(0)) % chapters.size
                val currentChapter = chapters[chapterIndex]

                val chapterTitlePaint = Paint().apply {
                    color = Color.parseColor("#1E3A8A")
                    textSize = 18f
                    isFakeBoldText = true
                    isAntiAlias = true
                }
                canvas.drawText("BAB ${chapterIndex + 1}: ${currentChapter.title}", 50f, 100f, chapterTitlePaint)

                val contentPaint = Paint().apply {
                    color = Color.parseColor("#374151")
                    textSize = 12f
                    isAntiAlias = true
                }

                var yPos = 140f
                currentChapter.paragraphs.forEach { p ->
                    // Draw wrapped text paragraph nicely
                    val lines = wrapText(p, 500)
                    for (line in lines) {
                        canvas.drawText(line, 50f, yPos, contentPaint)
                        yPos += 20f
                    }
                    yPos += 15f
                }

                // Table render demo on Halaman 1
                if (contentPageIndex == 1) {
                    drawTableMock(canvas, 120f, 480f)
                } else if (contentPageIndex == 2) {
                    drawExerciseBox(canvas, 50f, 450f, "LATIHAN SOAL MANDIRI")
                }

                // Footer section with EXACT Arabic Halaman Number matching contentPageIndex
                canvas.drawLine(0f, 790f, 595f, 790f, headerLinePaint)
                val footerTextPaint = Paint().apply {
                    color = Color.parseColor("#111827")
                    textSize = 11f
                    isFakeBoldText = true
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("Halaman $contentPageIndex", 297.5f, 815f, footerTextPaint)
            }

            pdfDocument.finishPage(page)
        }

        try {
            FileOutputStream(file).use { out ->
                pdfDocument.writeTo(out)
            }
        } catch (e: IOException) {
            Log.e("Repository", "Failed to generate local book pdf file structure: ${e.message}")
        } finally {
            pdfDocument.close()
        }
        return@withContext file
    }

    private fun wrapText(text: String, maxLineWidthPoints: Int): List<String> {
        val result = mutableListOf<String>()
        val words = text.split(" ")
        var currentLine = StringBuilder()
        val tempPaint = Paint().apply { textSize = 11f }

        for (word in words) {
            val testLine = if (currentLine.isEmpty()) word else "${currentLine} $word"
            val width = tempPaint.measureText(testLine)
            if (width < maxLineWidthPoints) {
                currentLine.append(if (currentLine.isEmpty()) word else " $word")
            } else {
                result.add(currentLine.toString())
                currentLine = StringBuilder(word)
            }
        }
        if (currentLine.isNotEmpty()) {
            result.add(currentLine.toString())
        }
        return result
    }

    private fun drawTableMock(canvas: Canvas, xStart: Float, yStart: Float) {
        val textPaint = Paint().apply {
            color = Color.parseColor("#111827")
            textSize = 10f
            isAntiAlias = true
        }
        val headerTextPaint = Paint().apply {
            color = Color.WHITE
            textSize = 10f
            isFakeBoldText = true
            isAntiAlias = true
        }
        val headerFill = Paint().apply { color = Color.parseColor("#1E3A8A") }
        val borderPaint = Paint().apply {
            color = Color.parseColor("#9CA3AF")
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }

        val rowHeight = 25f
        val colWidths = floatArrayOf(50f, 250f, 150f)
        val headers = arrayOf("No", "Uraian Pembahasan Materi Utama", "Tingkat Kesulitan")
        val data = arrayOf(
            arrayOf("1", "Analisa Konsep Dasar Kurikulum", "Rendah"),
            arrayOf("2", "Penerapan Studi Kasus Terapan", "Sedang"),
            arrayOf("3", "Ujian Evaluasi Kompetensi Akhir", "Tinggi")
        )

        // Draw Table Header Background
        canvas.drawRect(xStart, yStart, xStart + 450f, yStart + rowHeight, headerFill)

        // Draw Header Text
        var currentX = xStart
        for (i in headers.indices) {
            canvas.drawText(headers[i], currentX + 8f, yStart + 16f, headerTextPaint)
            currentX += colWidths[i]
        }

        // Draw Rows
        var currentY = yStart + rowHeight
        for (row in data) {
            currentX = xStart
            for (colIndex in row.indices) {
                canvas.drawRect(currentX, currentY, currentX + colWidths[colIndex], currentY + rowHeight, borderPaint)
                canvas.drawText(row[colIndex], currentX + 8f, currentY + 16f, textPaint)
                currentX += colWidths[colIndex]
            }
            currentY += rowHeight
        }
    }

    private fun drawExerciseBox(canvas: Canvas, x: Float, y: Float, heading: String) {
        val bgPaint = Paint().apply { color = Color.parseColor("#FFFBEB") } // Amber-50
        val borderPaint = Paint().apply {
            color = Color.parseColor("#D97706") // Amber-600
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }
        val headPaint = Paint().apply {
            color = Color.parseColor("#92400E") // Amber-800
            textSize = 12f
            isFakeBoldText = true
            isAntiAlias = true
        }
        val textPaint = Paint().apply {
            color = Color.parseColor("#1F2937")
            textSize = 10.5f
            isAntiAlias = true
        }

        canvas.drawRect(x, y, x + 495f, y + 160f, bgPaint)
        canvas.drawRect(x, y, x + 495f, y + 160f, borderPaint)

        canvas.drawText(heading, x + 15f, y + 25f, headPaint)

        val questions = arrayOf(
            "1. Selesaikan persamaan aljabar berikut ini dan deskripsikan langkahnya:",
            "   a. 3x + 12 = 27 (Tentukan nilai x!)",
            "   b. 5y - 7 = 3y + 9 (Sederhanakan variable!)",
            "2. Bagaimana kontribusi materi pelajaran hari ini terhadap pemahaman literasi nasional?",
            "3. Diskusikan dan buat kelompok bersama 3 orang teman sekelas Anda."
        )

        var curY = y + 50f
        for (q in questions) {
            canvas.drawText(q, x + 15f, curY, textPaint)
            curY += 20f
        }
    }

    private data class ChapterContent(val title: String, val paragraphs: List<String>)

    private fun getChaptersForBook(subject: String): List<ChapterContent> {
        return when (subject) {
            "Matematika" -> listOf(
                ChapterContent(
                    "Operasi Bilangan Bulat",
                    listOf(
                        "Operasi bilangan bulat meliputi penjumlahan, pengurangan, perkalian, dan pembagian.",
                        "Bilangan bulat positif bernilai lebih besar dari nol, sedangkan bilangan bulat negatif bernilai lebih kecil dari nol.",
                        "Dalam penyelesaian operasi matematika campuran, utamakan operasi di dalam kurung, perkalian/pembagian, barulah penjumlahan dan pengurangan."
                    )
                ),
                ChapterContent(
                    "Persamaan Linier Satu Variabel",
                    listOf(
                        "Persamaan linier satu variabel adalah kalimat terbuka yang dihubungkan oleh tanda sama dengan (=) dan hanya memiliki satu variabel berpangkat satu.",
                        "Bentuk umum dari persamaan linier satu variabel adalah ax + b = c, dengan x sebagai variabel.",
                        "Untuk menyelesaikan persamaan ini, kita dapat menambah, mengurangi, mengalikan, atau membagi kedua ruas dengan bilangan yang sama hingga mendapatkan kesetaraan."
                    )
                )
            )
            "Bahasa Indonesia" -> listOf(
                ChapterContent(
                    "Menulis Karya Ilmiah Remaja",
                    listOf(
                        "Karya ilmiah adalah tulisan yang didasarkan pada penyelidikan objektif, pengamatan, dan pengumpulan data secara sistematis.",
                        "Struktur karya ilmiah terdiri dari: Bab I Pendahuluan, Bab II Tinjauan Pustaka, Bab III Metodologi Penelitian, Bab IV Pembahasan, dan Bab V Penutup.",
                        "Gunakan ragam bahasa formal, lugas, dan hindari kalimat bermakna ganda untuk menjaga kredibilitas tulisan ilmiah Anda."
                    )
                )
            )
            else -> listOf(
                ChapterContent(
                    "Pengenalan Modul Pembelajaran",
                    listOf(
                        "Modul ini dirancang khusus untuk mempermudah siswa SMP mempelajari konsep-konsep dasar kurikulum nasional secara mandiri.",
                        "Terdapat rangkuman materi, glosarium, tabel komparasi, serta soal-soal latihan interaktif di setiap akhir unit.",
                        "Pastikan Anda membaca bab pengantar secara saksama sebelum mulai menjawab soal evaluasi mandiri."
                    )
                )
            )
        }
    }

    // Trigger secure file download & generate task caching
    suspend fun startDownload(bookId: String) = withContext(Dispatchers.IO) {
        val book = bookDao.getBookByIdSync(bookId) ?: return@withContext
        val task = DownloadTaskEntity(
            bookId = bookId,
            title = book.title,
            url = book.fileUrl,
            progress = 0,
            status = "DOWNLOADING"
        )
        downloadTaskDao.insertDownloadTask(task)

        // Log audit
        logAudit("system", "Unduh Sistem", "UNDUH", "Memulai proses unduh buku: ${book.title}")

        // Instant high-speed download process without artificial delay
        try {
            downloadTaskDao.updateProgress(bookId, 50, "DOWNLOADING", null, null)

            // Real physical multi-page PDF generation in app internal directory for reading
            val pdfFile = generateSamplePdf(bookId)
            val path = pdfFile.absolutePath

            downloadTaskDao.updateProgress(bookId, 100, "COMPLETED", path, null)

            // Update Book entity state
            val updatedBook = book.copy(
                isDownloaded = true,
                localFilePath = path
            )
            bookDao.updateBook(updatedBook)

            logAudit("system", "Unduh Sistem", "UNDUH_SUKSES", "Buku ${book.title} berhasil diunduh dan disimpan offline")
        } catch (e: Exception) {
            downloadTaskDao.updateProgress(bookId, 0, "FAILED", null, e.localizedMessage)
            logAudit("system", "Unduh Sistem", "UNDUH_ERROR", "Gagal mengunduh ${book.title}: ${e.localizedMessage}")
        }
    }

    // Offline caching & delete file
    suspend fun deleteOfflineBook(bookId: String) = withContext(Dispatchers.IO) {
        markBookAsDeleted(bookId)
        val book = bookDao.getBookByIdSync(bookId)
        val file = File(context.filesDir, "$bookId.pdf")
        if (file.exists()) {
            file.delete()
        }

        downloadTaskDao.deleteDownloadTask(bookId)
        bookDao.deleteBookById(bookId)
        logAudit("system", "Sistem Penyimpanan", "HAPUS_BUKU", "Menghapus buku secara permanen dari aplikasi: ${book?.title ?: bookId}")
    }

    // Upload & DOCX Conversion Flow
    suspend fun uploadDocxOrPdf(
        title: String,
        author: String,
        subject: String,
        gradeClass: String,
        year: String,
        category: String,
        description: String,
        fileExtension: String, // "pdf" or "docx",
        sourceUri: android.net.Uri?,
        onProgress: (Int) -> Unit
    ): Result<BookEntity> = withContext(Dispatchers.IO) {
        try {
            val bookId = "custom_" + System.currentTimeMillis()
            logAudit("operator", "Upload Operator", "MOHON_UPLOAD", "Mengunggah berkas baru: $title ($fileExtension)")

            // Simulate progress ticks
            for (progress in 10..90 step 15) {
                delay(150)
                onProgress(progress)
            }

            if (fileExtension.equals("docx", ignoreCase = true)) {
                // Trigger Simulated LibreOffice Conversion details
                delay(400) // Server processing conversion
                Log.d("ConversionServer", "libreoffice --headless --convert-to pdf --outdir /tmp file.docx")
            }

            val dstFile = File(context.filesDir, "$bookId.pdf")
            var detectedPageCount = 1

            if (sourceUri != null) {
                try {
                    context.contentResolver.openInputStream(sourceUri)?.use { input ->
                        FileOutputStream(dstFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (dstFile.exists() && dstFile.length() > 0) {
                        try {
                            android.os.ParcelFileDescriptor.open(dstFile, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                                android.graphics.pdf.PdfRenderer(pfd).use { renderer ->
                                    detectedPageCount = renderer.pageCount
                                }
                            }
                        } catch (e: Exception) {
                            Log.w("Upload", "Gagal membaca page count dengan PdfRenderer: ${e.message}")
                        }
                    }
                } catch (e: Exception) {
                    Log.e("Upload", "Error copying file", e)
                }
            } else {
                generateSamplePdf(bookId)
                detectedPageCount = 12
            }

            onProgress(100)

            val effectivePages = if (detectedPageCount > 0) detectedPageCount else 1
            val effectiveSize = if (dstFile.exists()) dstFile.length() else 1024L * 250

            val newBook = BookEntity(
                id = bookId,
                title = title,
                author = author.ifBlank { "Guru MTs Al-Khairaat" },
                subject = subject,
                gradeClass = gradeClass,
                teacherOwner = "Guru MTs Al-Khairaat Bunyu",
                year = year.ifBlank { "2026" },
                fileUrl = "local_file://$bookId.pdf",
                localFilePath = dstFile.absolutePath,
                isDownloaded = true,
                pageCount = effectivePages,
                fileSize = effectiveSize,
                category = category,
                description = description.ifBlank { "Buku modul pembelajaran $subject untuk $gradeClass MTs Al-Khairaat." },
                isOcrReady = true
            )

            bookDao.insertBook(newBook)
            logAudit("operator", "Upload Operator", "UPLOAD_SUKSES", "Buku $title diunggah dan siap disajikan untuk siswa.")

            Result.success(newBook)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Bookmarks Management
    fun getBookmarks(bookId: String, userId: String): Flow<List<BookmarkEntity>> {
        return bookmarkDao.getBookmarksForBook(bookId, userId)
    }

    suspend fun addBookmark(bookId: String, userId: String, page: Int, title: String) = withContext(Dispatchers.IO) {
        val b = BookmarkEntity(
            bookId = bookId,
            userId = userId,
            pageNumber = page,
            markerTitle = title
        )
        bookmarkDao.insertBookmark(b)
    }

    suspend fun removeBookmark(id: Long) = withContext(Dispatchers.IO) {
        bookmarkDao.deleteBookmark(id)
    }

    suspend fun removeBookmarkForPage(bookId: String, userId: String, page: Int) = withContext(Dispatchers.IO) {
        bookmarkDao.deleteBookmarkForPage(bookId, userId, page)
    }

    // Reading history tracking
    fun getReadingHistory(userId: String): Flow<List<HistoryWithBook>> {
        return readingHistoryDao.getReadingHistory(userId)
    }

    suspend fun saveReadingPosition(bookId: String, userId: String, page: Int, pageCount: Int) = withContext(Dispatchers.IO) {
        val pct = if (pageCount > 0) (page * 100) / pageCount else 0
        val history = ReadingHistoryEntity(
            bookId = bookId,
            userId = userId,
            lastReadPage = page,
            lastReadTime = System.currentTimeMillis(),
            progressPercentage = pct.coerceIn(0, 100)
        )
        readingHistoryDao.insertHistory(history)
    }

    // Audit logs engine
    suspend fun logAudit(userId: String, userName: String, action: String, details: String) {
        val log = AuditLogEntity(
            userId = userId,
            userName = userName,
            action = action,
            details = details
        )
        auditLogDao.insertLog(log)
    }

    fun getAllAuditLogs(): Flow<List<AuditLogEntity>> {
        return auditLogDao.getAllLogs()
    }
}

data class AppUpdateInfo(
    val hasUpdate: Boolean = false,
    val latestVersionCode: Int = 1,
    val latestVersionName: String = "1.0.0",
    val apkUrl: String = "https://ebook-mts-alkhairaat.pages.dev/app-release.apk",
    val releaseNotes: String = ""
)
