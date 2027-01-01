package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class CloudRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        const val ADMIN_EMAIL = "edutek2026@gmail.com"
        private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")

        val DEFAULT_SHARED_CLASS_EMAILS = listOf(
            "kelas7.mtsalkhairaat@gmail.com",
            "kelas8.mtsalkhairaat@gmail.com",
            "kelas9.mtsalkhairaat@gmail.com"
        )

        val DEFAULT_SHARED_EMAIL_GRADES = mapOf(
            "kelas7.mtsalkhairaat@gmail.com" to "Kelas VII",
            "kelas8.mtsalkhairaat@gmail.com" to "Kelas VIII",
            "kelas9.mtsalkhairaat@gmail.com" to "Kelas IX"
        )

        fun isEmailAllowedForStudentApp(email: String?, syncState: CloudSyncState?): Boolean {
            val clean = email?.trim()?.lowercase().orEmpty()
            if (clean.isEmpty()) return false
            if (clean.equals(ADMIN_EMAIL, ignoreCase = true)) return true
            if (syncState != null && !syncState.lockSharedAccountsOnly) return true

            val allowed = buildSet {
                DEFAULT_SHARED_CLASS_EMAILS.forEach { add(it.lowercase()) }
                syncState?.allowedSharedEmails?.forEach { raw ->
                    val norm = raw.trim().lowercase()
                    if (norm.isNotEmpty()) add(norm)
                }
                syncState?.allowedTeacherEmails?.forEach { raw ->
                    val norm = raw.trim().lowercase()
                    if (norm.isNotEmpty()) add(norm)
                }
            }
            return clean in allowed
        }

        fun getExpectedGradeForSharedEmail(email: String?, syncState: CloudSyncState?): String? {
            val clean = email?.trim()?.lowercase().orEmpty()
            if (clean.isEmpty()) return null
            syncState?.sharedEmailGrades?.entries?.firstOrNull { (k, v) ->
                k.trim().equals(clean, ignoreCase = true) && v.isNotBlank()
            }?.let { return it.value }
            return DEFAULT_SHARED_EMAIL_GRADES[clean]
        }
    }

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        check(!uid.isNullOrBlank()) { "Pengguna harus masuk dengan Google sebelum mengakses Cloud Firestore." }
        return uid
    }

    fun isVerifiedAdmin(): Boolean {
        val user = auth.currentUser ?: return false
        return user.isEmailVerified && user.email.equals(ADMIN_EMAIL, ignoreCase = true)
    }

    fun isVerifiedTeacher(syncState: CloudSyncState?): Boolean {
        val user = auth.currentUser ?: return false
        if (!user.isEmailVerified) return false
        val email = user.email?.trim()?.lowercase().orEmpty()
        if (email.isEmpty()) return false
        return syncState?.allowedTeacherEmails?.any { it.trim().equals(email, ignoreCase = true) } == true
    }

    suspend fun fetchSyncStateOnce(): CloudSyncState {
        return try {
            if (auth.currentUser == null) return CloudSyncState()
            val stateSnap = db.collection("app_config").document("sync_state").get().await()
            if (stateSnap.exists()) {
                stateSnap.toObject(CloudSyncState::class.java) ?: CloudSyncState()
            } else {
                CloudSyncState()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            CloudSyncState()
        }
    }

    fun observePublishedCatalog(uid: String): Flow<List<CloudCatalogItem>> {
        if (uid.isBlank() || auth.currentUser?.uid != uid) return flowOf(emptyList())
        val path = "catalog"
        return db.collection(path)
            .whereEqualTo("published", true)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(CloudCatalogItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedByDescending { it.createdAt?.seconds ?: 0L }
            }
            .catch { error ->
                logAndRethrowSnapshotError(error, OperationType.LIST, path, uid)
            }
    }

    suspend fun fetchCatalogSnapshotOnce(): Result<Pair<CloudSyncState, List<CloudCatalogItem>>> {
        return try {
            requireUserId()
            val stateSnap = db.collection("app_config").document("sync_state").get().await()
            val syncState = if (stateSnap.exists()) {
                stateSnap.toObject(CloudSyncState::class.java) ?: CloudSyncState()
            } else {
                CloudSyncState()
            }
            val catalogSnap = db.collection("catalog")
                .whereEqualTo("published", true)
                .get()
                .await()
            val items = catalogSnap.toObjects(CloudCatalogItem::class.java)
                .sortedByDescending { it.createdAt?.seconds ?: 0L }
            Result.success(syncState to items)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, "catalog")
            Result.failure(e)
        }
    }

    fun observeSyncState(uid: String): Flow<CloudSyncState> {
        if (uid.isBlank() || auth.currentUser?.uid != uid) return flowOf(CloudSyncState())
        val path = "app_config/sync_state"
        return db.collection("app_config").document("sync_state")
            .snapshots()
            .map { snapshot ->
                if (snapshot.exists()) {
                    snapshot.toObject(CloudSyncState::class.java) ?: CloudSyncState()
                } else {
                    CloudSyncState()
                }
            }
            .catch { error ->
                logAndRethrowSnapshotError(error, OperationType.GET, path, uid)
            }
    }

    fun observeActiveSchoolAccounts(uid: String): Flow<List<CloudSchoolAccount>> {
        if (uid.isBlank() || auth.currentUser?.uid != uid) return flowOf(emptyList())
        val path = "school_accounts"
        return db.collection(path)
            .whereEqualTo("active", true)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(CloudSchoolAccount::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                logAndRethrowSnapshotError(error, OperationType.LIST, path, uid)
            }
    }

    fun observePublishedAssignments(uid: String): Flow<List<CloudLmsAssignment>> {
        if (uid.isBlank() || auth.currentUser?.uid != uid) return flowOf(emptyList())
        val path = "lms_assignments"
        return db.collection(path)
            .whereEqualTo("published", true)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(CloudLmsAssignment::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedByDescending { it.createdAt?.seconds ?: 0L }
            }
            .catch { error ->
                logAndRethrowSnapshotError(error, OperationType.LIST, path, uid)
            }
    }

    fun observeMySubmissions(uid: String): Flow<List<CloudLmsSubmission>> {
        if (uid.isBlank() || auth.currentUser?.uid != uid) return flowOf(emptyList())
        val path = "lms_submissions"
        return db.collection(path)
            .whereEqualTo("userId", uid)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(CloudLmsSubmission::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
            }
            .catch { error ->
                logAndRethrowSnapshotError(error, OperationType.LIST, path, uid)
            }
    }

    fun observeAllSubmissionsForAdmin(uid: String): Flow<List<CloudLmsSubmission>> {
        if (uid.isBlank() || auth.currentUser?.uid != uid || !isVerifiedAdmin()) {
            return flowOf(emptyList())
        }
        val path = "lms_submissions"
        return db.collection(path)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(CloudLmsSubmission::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
            }
            .catch { error ->
                logAndRethrowSnapshotError(error, OperationType.LIST, path, uid)
            }
    }

    fun observeSubmissionsForTeacher(uid: String): Flow<List<CloudLmsSubmission>> {
        if (uid.isBlank() || auth.currentUser?.uid != uid) {
            return flowOf(emptyList())
        }
        val path = "lms_submissions"
        return db.collection(path)
            .whereEqualTo("teacherUid", uid)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(CloudLmsSubmission::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
            }
            .catch { error ->
                logAndRethrowSnapshotError(error, OperationType.LIST, path, uid)
            }
    }

    fun observeUserNotes(uid: String): Flow<List<CloudUserNote>> {
        if (uid.isBlank() || auth.currentUser?.uid != uid) return flowOf(emptyList())
        val path = "users/$uid/notes"
        return db.collection("users").document(uid).collection("notes")
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(CloudUserNote::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
            }
            .catch { error ->
                logAndRethrowSnapshotError(error, OperationType.LIST, path, uid)
            }
    }

    suspend fun syncUserProfile(
        displayName: String,
        role: String,
        gradeClass: String
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            require(VALID_ID_REGEX.matches(uid)) { "UID tidak valid." }
            val safeName = displayName.trim().ifBlank {
                auth.currentUser?.displayName ?: "Pengguna MTs Al-Khairaat"
            }.take(120)
            val safeGrade = gradeClass.trim().take(80)
            val normalizedRole = when {
                isVerifiedAdmin() -> "ADMIN"
                role.uppercase() == "TEACHER" -> "TEACHER"
                else -> "STUDENT"
            }

            val docRef = db.collection("users").document(uid)
            docPath = docRef.path
            val existing = docRef.get().await()
            if (existing.exists()) {
                val updatePayload = mapOf(
                    "displayName" to safeName,
                    "gradeClass" to safeGrade,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updatePayload).await()
            } else {
                val createPayload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "role" to normalizedRole,
                    "gradeClass" to safeGrade,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(createPayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveCloudNote(
        bookId: String,
        bookTitle: String,
        pageNumber: Int,
        noteContent: String,
        gradeClass: String,
        tag: String? = null
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/notes"
        return try {
            val uid = requireUserId()
            val cleanContent = noteContent.trim()
            val cleanTitle = bookTitle.trim().ifBlank { "Catatan Belajar" }.take(200)
            val cleanBookId = bookId.trim().ifBlank { "umum" }.take(128)
            val cleanGrade = gradeClass.trim().ifBlank { "Kelas VII" }.take(60)
            val safePage = pageNumber.coerceIn(0, 5000)

            require(cleanContent.isNotEmpty() && cleanContent.length <= 4000) {
                "Isi catatan harus antara 1 hingga 4000 karakter."
            }

            val docRef = db.collection("users").document(uid).collection("notes").document()
            docPath = docRef.path
            val cleanTag = tag?.trim()?.takeIf { it.isNotEmpty() }?.take(50)

            @Suppress("UNCHECKED_CAST")
            val payload = mapOf(
                "userId" to uid,
                "bookId" to cleanBookId,
                "bookTitle" to cleanTitle,
                "pageNumber" to safePage,
                "noteContent" to cleanContent,
                "tag" to cleanTag,
                "gradeClass" to cleanGrade,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>

            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun submitAssignment(
        assignment: CloudLmsAssignment,
        studentName: String,
        gradeClass: String,
        submissionType: SubmissionType,
        attachmentUrl: String,
        note: String?
    ): Result<Unit> {
        var docPath = "lms_submissions"
        return try {
            val uid = requireUserId()
            val cleanAssignmentId = assignment.id.trim()
            require(VALID_ID_REGEX.matches(cleanAssignmentId)) { "ID tugas tidak valid." }

            val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }?.take(2000)
            val cleanUrl = if (submissionType == SubmissionType.TEXT) {
                require(!cleanNote.isNullOrBlank()) { "Jawaban teks/esai wajib diisi." }
                val raw = attachmentUrl.trim()
                if (raw.startsWith("text://")) raw.take(2000) else "text://esai/${System.currentTimeMillis()}"
            } else {
                attachmentUrl.trim().take(2000).also {
                    require(it.isNotEmpty()) { "Tautan berkas/foto/YouTube tugas wajib diisi." }
                }
            }

            val cleanStudent = studentName.trim().ifBlank {
                auth.currentUser?.displayName ?: "Siswa MTs Al-Khairaat"
            }.take(120)
            val cleanGrade = gradeClass.trim().ifBlank { "Kelas VII" }.take(60)

            val studentSlug = cleanStudent.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(30).ifBlank { "std" }
            val docId = "${uid}_${studentSlug}_${cleanAssignmentId}".take(128)
            require(VALID_ID_REGEX.matches(docId)) { "ID pengumpulan tidak valid." }

            val docRef = db.collection("lms_submissions").document(docId)
            docPath = docRef.path
            val existing = docRef.get().await()

            if (existing.exists()) {
                val currentStatus = existing.getString("status") ?: "SUBMITTED"
                if (currentStatus == "GRADED") {
                    return Result.failure(
                        IllegalStateException("Tugas ini sudah dinilai guru dan tidak dapat diubah lagi.")
                    )
                }
                val updatePayload = mutableMapOf<String, Any>(
                    "submissionType" to submissionType.name,
                    "attachmentUrl" to cleanUrl,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (cleanNote != null) {
                    updatePayload["note"] = cleanNote
                }
                docRef.update(updatePayload).await()
            } else {
                @Suppress("UNCHECKED_CAST")
                val createPayload = mapOf(
                    "userId" to uid,
                    "assignmentId" to cleanAssignmentId,
                    "teacherUid" to assignment.userId.trim().takeIf { it.isNotEmpty() },
                    "teacherUsername" to assignment.teacherUsername?.trim()?.takeIf { it.isNotEmpty() }?.take(120),
                    "assignmentTitle" to assignment.title.trim().ifBlank { "Tugas LMS" }.take(200),
                    "studentName" to cleanStudent,
                    "gradeClass" to cleanGrade,
                    "submissionType" to submissionType.name,
                    "attachmentUrl" to cleanUrl,
                    "note" to cleanNote,
                    "status" to "SUBMITTED",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null } as Map<String, Any>

                docRef.set(createPayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    data class QuizAttemptResult(
        val score: Int,
        val correctCount: Int,
        val total: Int
    )

    suspend fun submitQuizAttempt(
        assignment: CloudLmsAssignment,
        studentName: String,
        gradeClass: String,
        selectedIndices: List<Int>
    ): Result<QuizAttemptResult> {
        var docPath = "lms_submissions"
        return try {
            val uid = requireUserId()
            val cleanAssignmentId = assignment.id.trim()
            require(VALID_ID_REGEX.matches(cleanAssignmentId)) { "ID kuis tidak valid." }

            val questions = assignment.quizQuestions.filter {
                it.question.isNotBlank() && it.options.size >= 4 && it.options.take(4).all { opt -> opt.isNotBlank() }
            }
            require(questions.isNotEmpty()) { "Soal kuis tidak ditemukan." }

            val cleanStudent = studentName.trim().ifBlank {
                auth.currentUser?.displayName ?: "Siswa MTs Al-Khairaat"
            }.take(120)
            val cleanGrade = gradeClass.trim().ifBlank { "Kelas VII" }.take(60)
            val studentSlug = cleanStudent.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(30).ifBlank { "std" }
            val docId = "${uid}_${studentSlug}_${cleanAssignmentId}".take(128)
            require(VALID_ID_REGEX.matches(docId)) { "ID pengumpulan tidak valid." }

            val docRef = db.collection("lms_submissions").document(docId)
            docPath = docRef.path
            val existing = docRef.get().await()
            if (existing.exists() && existing.getString("status") == "GRADED") {
                return Result.failure(
                    IllegalStateException("Kuis ini sudah Anda kerjakan dan nilainya sudah tersimpan.")
                )
            }

            val letters = listOf("A", "B", "C", "D")
            var correctCount = 0
            val summaryParts = questions.mapIndexed { idx, q ->
                val chosen = selectedIndices.getOrNull(idx) ?: -1
                val isCorrect = chosen == q.correctIndex.coerceIn(0, 3)
                if (isCorrect) correctCount++
                val letter = if (chosen in 0..3) letters[chosen] else "-"
                "${idx + 1}:$letter(${if (isCorrect) "✓" else "✗"})"
            }

            val total = questions.size
            val score = ((correctCount.toDouble() / total.toDouble()) * 100.0).let { kotlin.math.round(it).toInt() }.coerceIn(0, 100)
            val feedback = "Skor Otomatis Kuis: $correctCount/$total benar"
            val note = summaryParts.joinToString(", ").take(2000)

            @Suppress("UNCHECKED_CAST")
            val createPayload = mapOf(
                "userId" to uid,
                "assignmentId" to cleanAssignmentId,
                "teacherUid" to assignment.userId.trim().takeIf { it.isNotEmpty() },
                "teacherUsername" to assignment.teacherUsername?.trim()?.takeIf { it.isNotEmpty() }?.take(120),
                "assignmentTitle" to assignment.title.trim().ifBlank { "Kuis Interaktif" }.take(200),
                "studentName" to cleanStudent,
                "gradeClass" to cleanGrade,
                "submissionType" to SubmissionType.QUIZ.name,
                "attachmentUrl" to "quiz://selesai/$cleanAssignmentId",
                "note" to note,
                "status" to "GRADED",
                "score" to score,
                "feedback" to feedback,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>

            docRef.set(createPayload).await()
            Result.success(QuizAttemptResult(score = score, correctCount = correctCount, total = total))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createAssignmentForAdmin(
        title: String,
        subject: String,
        gradeClass: String,
        description: String,
        teacherName: String,
        assignmentType: String = "TASK",
        durationMinutes: Int = 0,
        quizQuestions: List<QuizQuestion> = emptyList(),
        attachmentUrl: String? = null,
        youtubeUrl: String? = null,
        dueDateText: String? = null,
        isTeacherAuthorized: Boolean = false
    ): Result<Unit> {
        var docPath = "lms_assignments"
        return try {
            val uid = requireUserId()
            check(isVerifiedAdmin() || isTeacherAuthorized) { "Hanya Admin atau Guru Pengelola terdaftar yang dapat membuat tugas LMS." }
            val cleanTitle = title.trim().take(200)
            val cleanSubject = subject.trim().take(100)
            val cleanGrade = gradeClass.trim().ifBlank { "Semua Kelas" }.take(60)
            val cleanDesc = description.trim().take(50000)
            val cleanTeacher = teacherName.trim().ifBlank { "Guru MTs Al-Khairaat" }.take(120)
            val safeType = if (assignmentType.equals("QUIZ", ignoreCase = true)) "QUIZ" else "TASK"
            val safeDuration = durationMinutes.coerceIn(0, 180)
            val normalizedQuestions = if (safeType == "QUIZ") {
                quizQuestions.take(100).mapNotNull { q ->
                    val qText = q.question.trim().take(500)
                    val opts = (0..3).map { i -> q.options.getOrNull(i).orEmpty().trim().take(250) }
                    if (qText.isEmpty() || opts.any { it.isEmpty() }) null
                    else mapOf(
                        "question" to qText,
                        "options" to opts,
                        "correctIndex" to q.correctIndex.coerceIn(0, 3)
                    )
                }
            } else {
                emptyList()
            }

            require(cleanTitle.isNotEmpty() && cleanSubject.isNotEmpty() && cleanDesc.isNotEmpty()) {
                "Judul, mata pelajaran, dan deskripsi tugas wajib diisi."
            }
            if (safeType == "QUIZ") {
                require(normalizedQuestions.isNotEmpty()) {
                    "Kuis Interaktif minimal harus memiliki 1 soal lengkap (pertanyaan dan 4 pilihan A/B/C/D)."
                }
            }

            val docRef = db.collection("lms_assignments").document()
            docPath = docRef.path

            @Suppress("UNCHECKED_CAST")
            val payload = mapOf(
                "userId" to uid,
                "title" to cleanTitle,
                "subject" to cleanSubject,
                "gradeClass" to cleanGrade,
                "description" to cleanDesc,
                "assignmentType" to safeType,
                "durationMinutes" to if (safeType == "QUIZ") safeDuration else null,
                "quizQuestions" to if (safeType == "QUIZ") normalizedQuestions else null,
                "attachmentUrl" to attachmentUrl?.trim()?.takeIf { it.isNotEmpty() }?.take(1000),
                "youtubeUrl" to youtubeUrl?.trim()?.takeIf { it.isNotEmpty() }?.take(1000),
                "dueDateText" to dueDateText?.trim()?.takeIf { it.isNotEmpty() }?.take(80),
                "teacherName" to cleanTeacher,
                "published" to true,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>

            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun gradeSubmissionForAdmin(
        submissionId: String,
        score: Int,
        feedback: String?,
        isTeacherAuthorized: Boolean = false
    ): Result<Unit> {
        var docPath = "lms_submissions/$submissionId"
        return try {
            requireUserId()
            check(isVerifiedAdmin() || isTeacherAuthorized) { "Hanya Admin atau Guru Pengelola terdaftar yang dapat memberi nilai tugas." }
            require(VALID_ID_REGEX.matches(submissionId)) { "ID pengumpulan tidak valid." }

            val docRef = db.collection("lms_submissions").document(submissionId)
            docPath = docRef.path
            val updatePayload = mutableMapOf<String, Any>(
                "status" to "GRADED",
                "score" to score.coerceIn(0, 100),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val cleanFeedback = feedback?.trim()?.takeIf { it.isNotEmpty() }?.take(1000)
            if (cleanFeedback != null) {
                updatePayload["feedback"] = cleanFeedback
            }
            docRef.update(updatePayload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun upsertAndroidAccessSession(
        context: Context,
        roleLabel: String,
        identityName: String,
        username: String,
        gradeOrSubject: String,
        registeredInAdmin: Boolean
    ): Result<Pair<String, Boolean>> {
        var docPath = "access_sessions"
        return try {
            val uid = requireUserId()
            val prefs = context.applicationContext.getSharedPreferences("school_ebook_prefs", Context.MODE_PRIVATE)
            val savedDev = prefs.getString("android_access_device_key", null)
            val devKey = if (!savedDev.isNullOrBlank() && savedDev.matches(Regex("^[a-zA-Z0-9]{6,24}$"))) {
                savedDev
            } else {
                val generated = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
                prefs.edit().putString("android_access_device_key", generated).apply()
                generated
            }
            val uidPart = uid.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(12).ifBlank { "u" }
            val sessionId = "sess_${uidPart}_${devKey}_aplikasi_android".take(120)

            val docRef = db.collection("access_sessions").document(sessionId)
            docPath = docRef.path
            val existing = docRef.get().await()
            if (existing.exists() && existing.getString("status") == "REVOKED") {
                return Result.success(sessionId to true)
            }

            val safeRole = when (roleLabel.uppercase()) {
                "ADMIN" -> "ADMIN"
                "TEACHER" -> "TEACHER"
                "STUDENT" -> "STUDENT"
                else -> "UNVERIFIED"
            }
            val safeEmail = (auth.currentUser?.email ?: "unknown@gmail.com").trim().take(150).ifBlank { "unknown@gmail.com" }
            val safeIdentity = identityName.trim().take(120).ifBlank { "Pengguna Android" }
            val safeUsername = username.trim().take(120).ifBlank { "-" }
            val safeGradeOrSubj = gradeOrSubject.trim().takeIf { it.isNotEmpty() }?.take(120)
            val safeDevice = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim().take(150).ifBlank { "Android App" }

            @Suppress("UNCHECKED_CAST")
            val basePayload = mapOf(
                "googleEmail" to safeEmail,
                "identityName" to safeIdentity,
                "username" to safeUsername,
                "portalArea" to "APLIKASI_ANDROID",
                "roleLabel" to safeRole,
                "gradeOrSubject" to safeGradeOrSubj,
                "registeredInAdmin" to registeredInAdmin,
                "deviceInfo" to safeDevice,
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>

            if (existing.exists()) {
                docRef.update(basePayload).await()
            } else {
                val createPayload = basePayload.toMutableMap().apply {
                    put("userId", uid)
                    put("status", "ACTIVE")
                    put("createdAt", FieldValue.serverTimestamp())
                }
                docRef.set(createPayload).await()
            }
            Result.success(sessionId to false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun touchAndroidAccessSession(sessionId: String): String {
        if (sessionId.isBlank() || auth.currentUser == null) return "SKIPPED"
        return try {
            db.collection("access_sessions").document(sessionId)
                .update("updatedAt", FieldValue.serverTimestamp())
                .await()
            "OK"
        } catch (e: CancellationException) {
            throw e
        } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
            when (e.code) {
                com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND -> "MISSING"
                com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED -> "DENIED"
                else -> "ERROR"
            }
        } catch (_: Exception) {
            "ERROR"
        }
    }

    suspend fun deleteAndroidAccessSession(sessionId: String): Boolean {
        if (sessionId.isBlank() || auth.currentUser == null) return false
        return try {
            db.collection("access_sessions").document(sessionId)
                .delete()
                .await()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    fun observeMyAccessSessionRevoked(uid: String, sessionId: String): Flow<Boolean> {
        if (uid.isBlank() || sessionId.isBlank() || auth.currentUser?.uid != uid) {
            return flowOf(false)
        }
        val path = "access_sessions/$sessionId"
        return db.collection("access_sessions").document(sessionId)
            .snapshots()
            .map { snapshot ->
                snapshot.exists() && snapshot.getString("status") == "REVOKED"
            }
            .catch { error ->
                logAndRethrowSnapshotError(error, OperationType.GET, path, uid)
            }
    }

    private fun logAndRethrowSnapshotError(
        error: Throwable,
        operationType: OperationType,
        path: String,
        expectedUid: String
    ): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: error
        if (auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }
}
