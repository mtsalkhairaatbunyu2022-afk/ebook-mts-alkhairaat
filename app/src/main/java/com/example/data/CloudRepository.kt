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
        const val ADMIN_EMAIL = "mtsalkhairaatbunyu2022@gmail.com"
        private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")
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

            val cleanUrl = attachmentUrl.trim().take(2000)
            require(cleanUrl.isNotEmpty()) { "Tautan berkas/foto/YouTube tugas wajib diisi." }

            val cleanStudent = studentName.trim().ifBlank {
                auth.currentUser?.displayName ?: "Siswa MTs Al-Khairaat"
            }.take(120)
            val cleanGrade = gradeClass.trim().ifBlank { "Kelas VII" }.take(60)
            val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }?.take(2000)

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

    suspend fun createAssignmentForAdmin(
        title: String,
        subject: String,
        gradeClass: String,
        description: String,
        teacherName: String,
        attachmentUrl: String? = null,
        youtubeUrl: String? = null,
        dueDateText: String? = null
    ): Result<Unit> {
        var docPath = "lms_assignments"
        return try {
            val uid = requireUserId()
            check(isVerifiedAdmin()) { "Hanya Admin terverifikasi yang dapat membuat tugas LMS." }
            val cleanTitle = title.trim().take(200)
            val cleanSubject = subject.trim().take(100)
            val cleanGrade = gradeClass.trim().ifBlank { "Semua Kelas" }.take(60)
            val cleanDesc = description.trim().take(2500)
            val cleanTeacher = teacherName.trim().ifBlank { "Guru MTs Al-Khairaat" }.take(120)
            require(cleanTitle.isNotEmpty() && cleanSubject.isNotEmpty() && cleanDesc.isNotEmpty()) {
                "Judul, mata pelajaran, dan deskripsi tugas wajib diisi."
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
        feedback: String?
    ): Result<Unit> {
        var docPath = "lms_submissions/$submissionId"
        return try {
            requireUserId()
            check(isVerifiedAdmin()) { "Hanya Admin terverifikasi yang dapat memberi nilai tugas." }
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
