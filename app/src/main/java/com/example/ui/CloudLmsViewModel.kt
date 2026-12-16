package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CloudCatalogItem
import com.example.data.CloudLmsAssignment
import com.example.data.CloudLmsSubmission
import com.example.data.CloudRepository
import com.example.data.CloudUserNote
import com.example.data.QuizQuestion
import com.example.data.SubmissionType
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface CloudUiState<out T> {
    data object Loading : CloudUiState<Nothing>
    data class Success<T>(val data: T) : CloudUiState<T>
    data class Error(val message: String) : CloudUiState<Nothing>
}

@OptIn(ExperimentalCoroutinesApi::class)
class CloudLmsViewModel(
    private val cloudRepository: CloudRepository,
    val currentUserId: String
) : ViewModel() {

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _isSubmitting = MutableStateFlow(false)
    val isSubmitting: StateFlow<Boolean> = _isSubmitting.asStateFlow()

    val isAdminUser: Boolean
        get() = cloudRepository.isVerifiedAdmin()

    val isTeacherManager: StateFlow<Boolean> =
        cloudRepository.observeSyncState(currentUserId)
            .map { syncState -> !isAdminUser && cloudRepository.isVerifiedTeacher(syncState) }
            .catch { emit(false) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)

    val catalogState: StateFlow<CloudUiState<List<CloudCatalogItem>>> =
        cloudRepository.observePublishedCatalog(currentUserId)
            .map<List<CloudCatalogItem>, CloudUiState<List<CloudCatalogItem>>> { CloudUiState.Success(it) }
            .catch { error -> emit(unwrapFirestoreError(error, "Gagal memuat katalog cloud")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), CloudUiState.Loading)

    val assignmentsState: StateFlow<CloudUiState<List<CloudLmsAssignment>>> =
        cloudRepository.observePublishedAssignments(currentUserId)
            .map<List<CloudLmsAssignment>, CloudUiState<List<CloudLmsAssignment>>> { CloudUiState.Success(it) }
            .catch { error -> emit(unwrapFirestoreError(error, "Gagal memuat daftar tugas LMS")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), CloudUiState.Loading)

    val mySubmissionsState: StateFlow<CloudUiState<List<CloudLmsSubmission>>> =
        cloudRepository.observeMySubmissions(currentUserId)
            .map<List<CloudLmsSubmission>, CloudUiState<List<CloudLmsSubmission>>> { CloudUiState.Success(it) }
            .catch { error -> emit(unwrapFirestoreError(error, "Gagal memuat riwayat pengumpulan tugas")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), CloudUiState.Loading)

    val adminSubmissionsState: StateFlow<CloudUiState<List<CloudLmsSubmission>>> =
        isTeacherManager.flatMapLatest { isTeacher ->
            when {
                isAdminUser -> cloudRepository.observeAllSubmissionsForAdmin(currentUserId)
                isTeacher -> cloudRepository.observeSubmissionsForTeacher(currentUserId)
                else -> flowOf(emptyList())
            }
        }
            .map<List<CloudLmsSubmission>, CloudUiState<List<CloudLmsSubmission>>> { CloudUiState.Success(it) }
            .catch { error -> emit(unwrapFirestoreError(error, "Gagal memuat pengumpulan siswa")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), CloudUiState.Loading)

    val cloudNotesState: StateFlow<CloudUiState<List<CloudUserNote>>> =
        cloudRepository.observeUserNotes(currentUserId)
            .map<List<CloudUserNote>, CloudUiState<List<CloudUserNote>>> { CloudUiState.Success(it) }
            .catch { error -> emit(unwrapFirestoreError(error, "Gagal memuat catatan cloud")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), CloudUiState.Loading)

    fun syncProfile(displayName: String, role: String, gradeClass: String) {
        viewModelScope.launch {
            cloudRepository.syncUserProfile(displayName, role, gradeClass)
        }
    }

    fun submitAssignment(
        assignment: CloudLmsAssignment,
        studentName: String,
        gradeClass: String,
        submissionType: SubmissionType,
        attachmentUrl: String,
        note: String?,
        onDone: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isSubmitting.value = true
            val res = cloudRepository.submitAssignment(
                assignment = assignment,
                studentName = studentName,
                gradeClass = gradeClass,
                submissionType = submissionType,
                attachmentUrl = attachmentUrl,
                note = note
            )
            _isSubmitting.value = false
            res.onSuccess {
                _actionMessage.value = "Tugas '${assignment.title}' berhasil dikirim ke Cloud LMS!"
                onDone(true)
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Gagal mengirim tugas."
                onDone(false)
            }
        }
    }

    fun submitQuizAttempt(
        assignment: CloudLmsAssignment,
        studentName: String,
        gradeClass: String,
        selectedIndices: List<Int>,
        onResult: (Result<CloudRepository.QuizAttemptResult>) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isSubmitting.value = true
            val res = cloudRepository.submitQuizAttempt(
                assignment = assignment,
                studentName = studentName,
                gradeClass = gradeClass,
                selectedIndices = selectedIndices
            )
            _isSubmitting.value = false
            res.onSuccess { result ->
                _actionMessage.value = "Kuis '${assignment.title}' selesai! Nilai Anda: ${result.score}/100 (${result.correctCount}/${result.total} benar)"
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Gagal menyimpan hasil kuis."
            }
            onResult(res)
        }
    }

    fun createAssignment(
        title: String,
        subject: String,
        gradeClass: String,
        description: String,
        teacherName: String,
        assignmentType: String = "TASK",
        durationMinutes: Int = 0,
        quizQuestions: List<QuizQuestion> = emptyList(),
        attachmentUrl: String?,
        youtubeUrl: String?,
        dueDateText: String?,
        onDone: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isSubmitting.value = true
            val res = cloudRepository.createAssignmentForAdmin(
                title = title,
                subject = subject,
                gradeClass = gradeClass,
                description = description,
                teacherName = teacherName,
                assignmentType = assignmentType,
                durationMinutes = durationMinutes,
                quizQuestions = quizQuestions,
                attachmentUrl = attachmentUrl,
                youtubeUrl = youtubeUrl,
                dueDateText = dueDateText,
                isTeacherAuthorized = isTeacherManager.value
            )
            _isSubmitting.value = false
            res.onSuccess {
                _actionMessage.value = if (assignmentType.equals("QUIZ", ignoreCase = true)) {
                    "Kuis Interaktif baru berhasil diterbitkan ke Cloud LMS!"
                } else {
                    "Tugas baru berhasil diterbitkan ke Cloud LMS!"
                }
                onDone(true)
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Gagal menerbitkan tugas."
                onDone(false)
            }
        }
    }

    fun gradeSubmission(
        submissionId: String,
        score: Int,
        feedback: String?,
        onDone: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isSubmitting.value = true
            val res = cloudRepository.gradeSubmissionForAdmin(
                submissionId = submissionId,
                score = score,
                feedback = feedback,
                isTeacherAuthorized = isTeacherManager.value
            )
            _isSubmitting.value = false
            res.onSuccess {
                _actionMessage.value = "Nilai tugas ($score) berhasil disimpan!"
                onDone(true)
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Gagal menyimpan nilai."
                onDone(false)
            }
        }
    }

    fun clearMessage() {
        _actionMessage.value = null
    }

    private fun unwrapFirestoreError(error: Throwable, fallbackMsg: String): CloudUiState.Error {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w("CloudLmsViewModel", "Firestore stream error", rootError)
        return CloudUiState.Error(rootError.localizedMessage ?: fallbackMsg)
    }
}
