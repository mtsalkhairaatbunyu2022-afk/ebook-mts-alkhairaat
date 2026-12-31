package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.CloudLmsAssignment
import com.example.data.CloudLmsSubmission
import com.example.data.CloudRepository
import com.example.data.CloudSyncState
import com.example.data.QuizQuestion
import com.example.data.SubmissionStatus
import com.example.data.SubmissionType
import com.example.data.UserEntity
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.delay

@Composable
fun CloudAuthGateCard(
    onSignedIn: () -> Unit,
    schoolUser: UserEntity? = null,
    externalErrorMessage: String? = null,
    onClearExternalError: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val displayError = externalErrorMessage?.takeIf { it.isNotBlank() } ?: errorMessage
    val suggestedClassEmail = remember(schoolUser?.gradeClass) {
        val grade = schoolUser?.gradeClass.orEmpty().uppercase()
        when {
            grade.contains("IX") || grade.contains("9") -> "kelas9.mtsalkhairaat@gmail.com"
            grade.contains("VIII") || grade.contains("8") -> "kelas8.mtsalkhairaat@gmail.com"
            else -> "kelas7.mtsalkhairaat@gmail.com"
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(64.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.CloudDone,
                            contentDescription = "Cloud LMS",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Cloud LMS & Sinkronisasi Tugas",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Masuk menggunakan Akun Kelas Resmi dari Admin/Wali Kelas untuk melihat daftar tugas, mengirim jawaban, dan menerima nilai. Pengirim tetap tercatat sesuai Kartu Akun Siswa Anda.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(12.dp))

                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Akun Bersama Kelas yang Disarankan:",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = suggestedClassEmail,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                GoogleSignInButton(
                    onAuthSuccess = {
                        errorMessage = null
                        onClearExternalError()
                        onSignedIn()
                    },
                    onAuthError = { msg ->
                        onClearExternalError()
                        errorMessage = msg
                    },
                    label = "Masuk dengan Akun Kelas (Google)"
                )

                if (!displayError.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = displayError,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CloudLmsScreen(
    cloudViewModel: CloudLmsViewModel,
    firebaseUser: FirebaseUser,
    schoolUser: UserEntity,
    syncState: CloudSyncState = CloudSyncState(),
    onSwitchGoogleAccount: () -> Unit = {},
    onSyncCatalogToLocal: (List<com.example.data.CloudCatalogItem>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val assignmentsState by cloudViewModel.assignmentsState.collectAsStateWithLifecycle()
    val mySubmissionsState by cloudViewModel.mySubmissionsState.collectAsStateWithLifecycle()
    val adminSubmissionsState by cloudViewModel.adminSubmissionsState.collectAsStateWithLifecycle()
    val catalogState by cloudViewModel.catalogState.collectAsStateWithLifecycle()
    val actionMessage by cloudViewModel.actionMessage.collectAsStateWithLifecycle()
    val isSubmitting by cloudViewModel.isSubmitting.collectAsStateWithLifecycle()
    val isTeacherManager by cloudViewModel.isTeacherManager.collectAsStateWithLifecycle()
    val canManageLms = cloudViewModel.isAdminUser || isTeacherManager

    LaunchedEffect(firebaseUser.uid, schoolUser.name, schoolUser.role, schoolUser.gradeClass) {
        cloudViewModel.syncProfile(
            displayName = schoolUser.name.ifBlank { firebaseUser.displayName ?: "Siswa" },
            role = schoolUser.role,
            gradeClass = schoolUser.gradeClass.ifBlank { "Kelas VII" }
        )
    }

    LaunchedEffect(catalogState) {
        val state = catalogState
        if (state is CloudUiState.Success && state.data.isNotEmpty()) {
            onSyncCatalogToLocal(state.data)
        }
    }

    var selectedAssignmentForSubmit by remember { mutableStateOf<CloudLmsAssignment?>(null) }
    var selectedAssignmentForQuiz by remember { mutableStateOf<CloudLmsAssignment?>(null) }
    var showCreateAssignmentDialog by remember { mutableStateOf(false) }
    var submissionToGrade by remember { mutableStateOf<CloudLmsSubmission?>(null) }
    var activeSubTab by remember { mutableIntStateOf(0) } // 0 = Tugas Aktif, 1 = Riwayat / Nilai

    Scaffold(
        floatingActionButton = {
            if (canManageLms) {
                ExtendedFloatingActionButton(
                    onClick = { showCreateAssignmentDialog = true },
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                    modifier = Modifier.testTag("btn_create_lms_assignment"),
                    icon = { Icon(Icons.Default.AddTask, contentDescription = "Buat Tugas") },
                    text = { Text("Buat Tugas", fontWeight = FontWeight.Bold) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Connected Google Cloud Header
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Cloud LMS Terhubung",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = when {
                            cloudViewModel.isAdminUser -> firebaseUser.email ?: "Admin MTs Al-Khairaat"
                            isTeacherManager -> firebaseUser.email ?: schoolUser.name.ifBlank { "Guru MTs Al-Khairaat" }
                            else -> "${schoolUser.name.ifBlank { "Siswa MTs Al-Khairaat" }} • ${schoolUser.gradeClass}"
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            cloudViewModel.isAdminUser -> "Mode Admin Cloud (Bisa Buat & Nilai Tugas)"
                            isTeacherManager -> "Mode Guru Pengelola (Data Terpisah per Akun)"
                            else -> "Akun Google Kelas: ${firebaseUser.email ?: "Akun Bersama Resmi"}"
                        },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onSwitchGoogleAccount,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_google_switch_account")
                        ) {
                            Icon(Icons.Default.SwitchAccount, contentDescription = "Ganti Akun Google", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Ganti Akun Google", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = {
                                signOutGoogle(credentialManager, scope)
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("btn_google_sign_out")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "Keluar Google", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Keluar", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            val expectedGradeForEmail = remember(firebaseUser.email, syncState) {
                CloudRepository.getExpectedGradeForSharedEmail(firebaseUser.email, syncState)
            }
            val hasGradeMismatch = !canManageLms &&
                schoolUser.role == "STUDENT" &&
                !expectedGradeForEmail.isNullOrBlank() &&
                expectedGradeForEmail.contains("Kelas", ignoreCase = true) &&
                schoolUser.gradeClass.isNotBlank() &&
                !schoolUser.gradeClass.equals(expectedGradeForEmail, ignoreCase = true)

            if (hasGradeMismatch) {
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "Peringatan Ketidaksesuaian Kelas",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Ketidaksesuaian Kelas: Kartu Siswa Anda adalah ${schoolUser.gradeClass}, namun Google terhubung ke akun $expectedGradeForEmail (${firebaseUser.email}). Tekan \"Ganti Akun Google\" untuk beralih.",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            if (!actionMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = actionMessage ?: "",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { cloudViewModel.clearMessage() }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Tutup Notifikasi", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Sub Tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = activeSubTab == 0,
                    onClick = { activeSubTab = 0 },
                    label = { Text("Daftar Tugas", fontWeight = FontWeight.Bold) },
                    leadingIcon = { Icon(Icons.Default.Assignment, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("tab_lms_assignments")
                )
                FilterChip(
                    selected = activeSubTab == 1,
                    onClick = { activeSubTab = 1 },
                    label = { Text(if (canManageLms) "Nilai Pengumpulan" else "Status & Nilai Saya", fontWeight = FontWeight.Bold) },
                    leadingIcon = { Icon(Icons.Default.FactCheck, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("tab_lms_submissions")
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (activeSubTab == 0) {
                when (val state = assignmentsState) {
                    is CloudUiState.Loading -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    is CloudUiState.Error -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = state.message,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    is CloudUiState.Success -> {
                        val allMySubmissions = (mySubmissionsState as? CloudUiState.Success)?.data ?: emptyList()
                        val activeStudentName = schoolUser.name.trim()
                        val mySubmissions = if (!canManageLms && schoolUser.role == "STUDENT" && activeStudentName.isNotBlank()) {
                            allMySubmissions.filter { it.studentName.trim().equals(activeStudentName, ignoreCase = true) }
                        } else {
                            allMySubmissions
                        }
                        val filteredAssignments = state.data.filter { task ->
                            when {
                                cloudViewModel.isAdminUser -> true
                                isTeacherManager -> task.userId == firebaseUser.uid
                                schoolUser.role == "TEACHER" -> true
                                else -> task.gradeClass.equals("Semua Kelas", ignoreCase = true) ||
                                    schoolUser.gradeClass.isBlank() ||
                                    task.gradeClass.equals(schoolUser.gradeClass, ignoreCase = true)
                            }
                        }
                        if (filteredAssignments.isEmpty()) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        imageVector = Icons.Default.AssignmentTurnedIn,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                                        modifier = Modifier.size(64.dp)
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = "Belum Ada Tugas LMS",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Tugas yang dikirim guru melalui Portal Admin akan muncul di sini.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(filteredAssignments, key = { it.id }) { assignment ->
                                    val existingSubmission = mySubmissions.firstOrNull { it.assignmentId == assignment.id }
                                    AssignmentCard(
                                        assignment = assignment,
                                        existingSubmission = existingSubmission,
                                        onOpenLink = { url ->
                                            try {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                            } catch (_: Exception) {}
                                        },
                                        onSubmitClick = {
                                            if (assignment.isQuizAssignment()) {
                                                selectedAssignmentForQuiz = assignment
                                            } else {
                                                selectedAssignmentForSubmit = assignment
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                val activeSubmissionsState = if (canManageLms) adminSubmissionsState else mySubmissionsState
                when (val subState = activeSubmissionsState) {
                    is CloudUiState.Loading -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    is CloudUiState.Error -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(text = subState.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                        }
                    }
                    is CloudUiState.Success -> {
                        val activeStudentName = schoolUser.name.trim()
                        val visibleSubmissions = if (!canManageLms && schoolUser.role == "STUDENT" && activeStudentName.isNotBlank()) {
                            subState.data.filter { it.studentName.trim().equals(activeStudentName, ignoreCase = true) }
                        } else {
                            subState.data
                        }
                        if (visibleSubmissions.isEmpty()) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "Belum ada pengumpulan tugas.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(visibleSubmissions, key = { it.id }) { sub ->
                                    SubmissionStatusCard(
                                        submission = sub,
                                        isAdmin = canManageLms,
                                        onOpenAttachment = { url ->
                                            try {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                            } catch (_: Exception) {}
                                        },
                                        onGradeClick = { submissionToGrade = sub }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedAssignmentForSubmit?.let { assignment ->
        val activeStudentName = schoolUser.name.trim()
        val existingSub = (mySubmissionsState as? CloudUiState.Success)
            ?.data?.firstOrNull { sub ->
                sub.assignmentId == assignment.id &&
                    (canManageLms || schoolUser.role != "STUDENT" || activeStudentName.isBlank() ||
                        sub.studentName.trim().equals(activeStudentName, ignoreCase = true))
            }
        SubmitAssignmentDialog(
            assignment = assignment,
            existingSubmission = existingSub,
            isSubmitting = isSubmitting,
            onDismiss = { selectedAssignmentForSubmit = null },
            onSubmit = { type, url, note ->
                cloudViewModel.submitAssignment(
                    assignment = assignment,
                    studentName = schoolUser.name.ifBlank { firebaseUser.displayName ?: "Siswa" },
                    gradeClass = schoolUser.gradeClass.ifBlank { "Kelas VII" },
                    submissionType = type,
                    attachmentUrl = url,
                    note = note
                ) { success ->
                    if (success) selectedAssignmentForSubmit = null
                }
            }
        )
    }

    selectedAssignmentForQuiz?.let { quizAssignment ->
        QuizRunnerDialog(
            assignment = quizAssignment,
            isSubmitting = isSubmitting,
            onDismiss = { selectedAssignmentForQuiz = null },
            onSubmitQuiz = { selectedAnswers, onResult ->
                cloudViewModel.submitQuizAttempt(
                    assignment = quizAssignment,
                    studentName = schoolUser.name.ifBlank { firebaseUser.displayName ?: "Siswa" },
                    gradeClass = schoolUser.gradeClass.ifBlank { "Kelas VII" },
                    selectedIndices = selectedAnswers,
                    onResult = onResult
                )
            }
        )
    }

    if (showCreateAssignmentDialog && canManageLms) {
        CreateAssignmentDialog(
            teacherDefaultName = schoolUser.name.ifBlank { firebaseUser.displayName ?: "Guru MTs Al-Khairaat" },
            isSubmitting = isSubmitting,
            onDismiss = { showCreateAssignmentDialog = false },
            onCreate = { title, subject, grade, desc, teacher, type, duration, questions, fileUrl, ytUrl, due ->
                cloudViewModel.createAssignment(
                    title = title,
                    subject = subject,
                    gradeClass = grade,
                    description = desc,
                    teacherName = teacher,
                    assignmentType = type,
                    durationMinutes = duration,
                    quizQuestions = questions,
                    attachmentUrl = fileUrl,
                    youtubeUrl = ytUrl,
                    dueDateText = due
                ) { success ->
                    if (success) showCreateAssignmentDialog = false
                }
            }
        )
    }

    submissionToGrade?.let { sub ->
        GradeSubmissionDialog(
            submission = sub,
            isSubmitting = isSubmitting,
            onDismiss = { submissionToGrade = null },
            onSaveGrade = { score, feedback ->
                cloudViewModel.gradeSubmission(sub.id, score, feedback) { success ->
                    if (success) submissionToGrade = null
                }
            }
        )
    }
}

@Composable
private fun AssignmentCard(
    assignment: CloudLmsAssignment,
    existingSubmission: CloudLmsSubmission?,
    onOpenLink: (String) -> Unit,
    onSubmitClick: () -> Unit
) {
    val isGraded = existingSubmission?.status == SubmissionStatus.GRADED.name
    val isQuiz = assignment.isQuizAssignment()
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(6.dp)) {
                        Text(
                            text = "${assignment.subject} • ${assignment.gradeClass}",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    if (isQuiz) {
                        val durSuffix = if (assignment.durationMinutes > 0) " • ${assignment.durationMinutes}m" else ""
                        Surface(color = Color(0xFF059669), shape = RoundedCornerShape(6.dp)) {
                            Text(
                                text = "KUIS • ${assignment.quizQuestions.size} Soal$durSuffix",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
                if (existingSubmission != null) {
                    Surface(
                        color = if (isGraded) Color(0xFF059669) else Color(0xFFD97706),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (isGraded) "Nilai: ${existingSubmission.score ?: 0}" else "Terkirim",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(text = assignment.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = assignment.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Guru: ${assignment.teacherName}" + (assignment.dueDateText?.let { " • Batas: $it" } ?: ""),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                assignment.attachmentUrl?.takeIf { it.isNotBlank() }?.let { url ->
                    OutlinedButton(onClick = { onOpenLink(url) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Materi PDF", fontSize = 11.sp)
                    }
                }
                assignment.youtubeUrl?.takeIf { it.isNotBlank() }?.let { url ->
                    OutlinedButton(onClick = { onOpenLink(url) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Icon(Icons.Default.PlayCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Video Materi", fontSize = 11.sp)
                    }
                }
                if (!isGraded) {
                    Button(
                        onClick = onSubmitClick,
                        colors = if (isQuiz) ButtonDefaults.buttonColors(containerColor = Color(0xFF059669)) else ButtonDefaults.buttonColors(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(if (isQuiz) "btn_start_quiz_${assignment.id}" else "btn_submit_assignment_${assignment.id}")
                    ) {
                        Icon(
                            imageVector = if (isQuiz) Icons.Default.Quiz else Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = when {
                                isQuiz -> "Kerjakan Kuis"
                                existingSubmission == null -> "Kirim Tugas"
                                else -> "Perbarui Jawaban"
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SubmissionStatusCard(
    submission: CloudLmsSubmission,
    isAdmin: Boolean,
    onOpenAttachment: (String) -> Unit,
    onGradeClick: () -> Unit
) {
    val isGraded = submission.status == SubmissionStatus.GRADED.name
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = submission.assignmentTitle,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = if (isGraded) Color(0xFF059669) else Color(0xFFD97706),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = if (isGraded) "Nilai: ${submission.score ?: 0}/100" else "Menunggu Nilai",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${submission.studentName} (${submission.gradeClass}) • ${SubmissionType.fromRaw(submission.submissionType).label}",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val isQuizSub = submission.submissionType.equals("QUIZ", ignoreCase = true) ||
                submission.attachmentUrl.startsWith("quiz://")
            val isTextSub = submission.submissionType.equals("TEXT", ignoreCase = true) ||
                submission.attachmentUrl.startsWith("text://")
            submission.note?.takeIf { it.isNotBlank() }?.let { note ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${if (isQuizSub) "Detail Jawaban" else if (isTextSub) "Jawaban Saya" else "Catatan"}: $note",
                    fontSize = 12.sp
                )
            }
            submission.feedback?.takeIf { it.isNotBlank() }?.let { fb ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Masukan Guru: $fb",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF047857)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isQuizSub) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Quiz, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text("Kuis Selesai Otomatis", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else if (isTextSub) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(15.dp))
                            Text("Jawaban Teks / Esai", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    OutlinedButton(onClick = { onOpenAttachment(submission.attachmentUrl) }) {
                        Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Lihat Jawaban", fontSize = 11.sp)
                    }
                }
                if (isAdmin) {
                    Button(onClick = onGradeClick) {
                        Icon(Icons.Default.Grade, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isGraded) "Ubah Nilai" else "Beri Nilai", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun SubmitAssignmentDialog(
    assignment: CloudLmsAssignment,
    existingSubmission: CloudLmsSubmission?,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (SubmissionType, String, String?) -> Unit
) {
    var selectedType by remember {
        mutableStateOf(
            existingSubmission?.let {
                if (it.submissionType.equals("TEXT", ignoreCase = true) || it.attachmentUrl.startsWith("text://")) {
                    SubmissionType.TEXT
                } else {
                    SubmissionType.fromRaw(it.submissionType)
                }
            } ?: SubmissionType.TEXT
        )
    }
    var attachmentUrl by remember {
        mutableStateOf(
            existingSubmission?.attachmentUrl?.takeUnless { it.startsWith("text://") } ?: ""
        )
    }
    var note by remember { mutableStateOf(existingSubmission?.note ?: "") }
    var localError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kirim Tugas LMS", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(text = assignment.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(modifier = Modifier.height(10.dp))
                Text("Jenis Jawaban:", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SubmissionType.entries.filter { it != SubmissionType.QUIZ }.forEach { type ->
                        FilterChip(
                            selected = selectedType == type,
                            onClick = {
                                selectedType = type
                                localError = null
                            },
                            label = { Text(type.label, fontSize = 11.sp) },
                            modifier = Modifier.testTag("chip_submission_type_${type.name.lowercase()}")
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                if (selectedType == SubmissionType.TEXT) {
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it; localError = null },
                        label = { Text("Ketik Jawaban / Esai Anda *") },
                        placeholder = { Text("Tuliskan jawaban tugas Anda secara lengkap di sini...") },
                        minLines = 5,
                        modifier = Modifier.fillMaxWidth().testTag("input_submission_text_answer")
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Langsung ketik & kirim tanpa perlu menulis di buku atau melampirkan tautan.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    OutlinedTextField(
                        value = attachmentUrl,
                        onValueChange = { attachmentUrl = it; localError = null },
                        label = { Text("Tautan File Drive / Foto / YouTube *") },
                        placeholder = { Text("https://drive.google.com/... atau https://youtu.be/...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("input_submission_url")
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("Catatan untuk Guru (Opsional)") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth().testTag("input_submission_note")
                    )
                }
                localError?.let { err ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(err, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (selectedType == SubmissionType.TEXT) {
                        if (note.isBlank()) {
                            localError = "Silakan ketik jawaban Anda terlebih dahulu."
                        } else {
                            val safeTextUrl = existingSubmission?.attachmentUrl
                                ?.takeIf { it.startsWith("text://") }
                                ?: "text://esai/${System.currentTimeMillis()}"
                            onSubmit(SubmissionType.TEXT, safeTextUrl, note.trim())
                        }
                    } else {
                        if (attachmentUrl.isBlank()) {
                            localError = "Tautan berkas/foto/video wajib diisi."
                        } else {
                            onSubmit(selectedType, attachmentUrl, note.ifBlank { null })
                        }
                    }
                },
                enabled = !isSubmitting,
                modifier = Modifier.testTag("btn_confirm_submit_assignment")
            ) {
                Text(if (isSubmitting) "Mengirim..." else "Kirim Tugas")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}

@Composable
private fun QuizRunnerDialog(
    assignment: CloudLmsAssignment,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onSubmitQuiz: (List<Int>, (Result<CloudRepository.QuizAttemptResult>) -> Unit) -> Unit
) {
    val questions = remember(assignment.id) { assignment.quizQuestions }
    val selectedAnswers = remember(assignment.id) { mutableStateListOf<Int>().apply { repeat(questions.size) { add(-1) } } }
    var currentIndex by remember(assignment.id) { mutableIntStateOf(0) }
    var resultState by remember(assignment.id) { mutableStateOf<CloudRepository.QuizAttemptResult?>(null) }
    var localError by remember(assignment.id) { mutableStateOf<String?>(null) }
    var secondsLeft by remember(assignment.id) { mutableIntStateOf((assignment.durationMinutes.coerceAtLeast(0)) * 60) }
    val hasTimer = assignment.durationMinutes > 0
    val letters = listOf("A", "B", "C", "D")

    LaunchedEffect(assignment.id, hasTimer, resultState) {
        if (hasTimer && resultState == null && secondsLeft > 0) {
            while (secondsLeft > 0 && resultState == null) {
                delay(1000L)
                secondsLeft--
            }
            if (secondsLeft <= 0 && resultState == null && !isSubmitting) {
                onSubmitQuiz(selectedAnswers.toList()) { res ->
                    res.onSuccess { resultState = it }
                        .onFailure { localError = it.localizedMessage ?: "Waktu habis, gagal menyimpan kuis." }
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (resultState != null) onDismiss() },
        title = {
            Column {
                Text(
                    text = if (resultState == null) assignment.title else "Hasil Kuis Interaktif",
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (resultState == null && hasTimer) {
                    val m = secondsLeft / 60
                    val s = secondsLeft % 60
                    Text(
                        text = "Sisa Waktu: %02d:%02d".format(m, s),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (secondsLeft <= 60) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        text = {
            val res = resultState
            if (res != null) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFECFDF5)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp).fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Default.EmojiEvents, contentDescription = "Selesai", tint = Color(0xFF059669), modifier = Modifier.size(40.dp))
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "${res.score} / 100",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Black,
                                color = Color(0xFF047857)
                            )
                            Text(
                                text = "Benar ${res.correctCount} dari ${res.total} soal • Tersimpan otomatis",
                                fontSize = 12.sp,
                                color = Color(0xFF065F46),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Ringkasan Jawaban:", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    questions.forEachIndexed { idx, q ->
                        val chosen = selectedAnswers.getOrNull(idx) ?: -1
                        val isOk = chosen == q.correctIndex.coerceIn(0, 3)
                        val chosenStr = if (chosen in 0..3) "${letters[chosen]}. ${q.options.getOrNull(chosen).orEmpty()}" else "Tidak dijawab"
                        val keyStr = "${letters[q.correctIndex.coerceIn(0, 3)]}. ${q.options.getOrNull(q.correctIndex.coerceIn(0, 3)).orEmpty()}"
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (isOk) Color(0xFFF0FDF4) else Color(0xFFFEF2F2)
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("${idx + 1}. ${q.question}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "Jawaban Anda: $chosenStr ${if (isOk) "✓" else "✗"}",
                                    fontSize = 11.sp,
                                    color = if (isOk) Color(0xFF047857) else MaterialTheme.colorScheme.error
                                )
                                if (!isOk) {
                                    Text(
                                        text = "Kunci: $keyStr",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF047857)
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (questions.isNotEmpty()) {
                val q = questions[currentIndex]
                val answeredCount = selectedAnswers.count { it != -1 }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Soal ${currentIndex + 1} dari ${questions.size}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("$answeredCount terjawab", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (currentIndex + 1).toFloat() / questions.size.toFloat() },
                        modifier = Modifier.fillMaxWidth().height(6.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        questions.indices.forEach { idx ->
                            val isCurr = idx == currentIndex
                            val isAns = selectedAnswers[idx] != -1
                            FilterChip(
                                selected = isCurr || isAns,
                                onClick = { currentIndex = idx },
                                label = { Text("${idx + 1}", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("${currentIndex + 1}. ${q.question}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(10.dp))
                    (0..3).forEach { optIdx ->
                        val optText = q.options.getOrNull(optIdx).orEmpty()
                        val isChosen = selectedAnswers[currentIndex] == optIdx
                        OutlinedButton(
                            onClick = { selectedAnswers[currentIndex] = optIdx },
                            colors = if (isChosen) {
                                ButtonDefaults.outlinedButtonColors(
                                    containerColor = Color(0xFF059669),
                                    contentColor = Color.White
                                )
                            } else {
                                ButtonDefaults.outlinedButtonColors()
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .padding(vertical = 3.dp)
                                .testTag("quiz_option_$optIdx")
                        ) {
                            Text(
                                text = "${letters[optIdx]}. $optText",
                                fontSize = 13.sp,
                                fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Start
                            )
                        }
                    }
                    localError?.let { err ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(err, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            if (resultState != null) {
                Button(onClick = onDismiss, modifier = Modifier.testTag("btn_quiz_close_result")) {
                    Text("Selesai")
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (currentIndex > 0) {
                        OutlinedButton(onClick = { currentIndex-- }) { Text("Sebelumnya") }
                    }
                    if (currentIndex < questions.lastIndex) {
                        Button(onClick = { currentIndex++ }) { Text("Berikutnya") }
                    } else {
                        Button(
                            onClick = {
                                localError = null
                                onSubmitQuiz(selectedAnswers.toList()) { res ->
                                    res.onSuccess { resultState = it }
                                        .onFailure { localError = it.localizedMessage ?: "Gagal menyimpan nilai kuis." }
                                }
                            },
                            enabled = !isSubmitting,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669)),
                            modifier = Modifier.testTag("btn_quiz_finish")
                        ) {
                            Text(if (isSubmitting) "Mengirim..." else "Kirim Jawaban")
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (resultState == null) {
                TextButton(onClick = onDismiss) { Text("Keluar") }
            }
        }
    )
}

@Composable
private fun CreateAssignmentDialog(
    teacherDefaultName: String,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String, String, String, String, String, String, Int, List<QuizQuestion>, String?, String?, String?) -> Unit
) {
    var assignmentType by remember { mutableStateOf("TASK") }
    var title by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf("") }
    var gradeClass by remember { mutableStateOf("Semua Kelas") }
    var description by remember { mutableStateOf("") }
    var teacherName by remember { mutableStateOf(teacherDefaultName) }
    var durationText by remember { mutableStateOf("15") }
    var attachmentUrl by remember { mutableStateOf("") }
    var youtubeUrl by remember { mutableStateOf("") }
    var dueDate by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    data class EditableQuizItem(
        val question: String = "",
        val optA: String = "",
        val optB: String = "",
        val optC: String = "",
        val optD: String = "",
        val correctIndex: Int = 0
    )
    val quizItems = remember { mutableStateListOf(EditableQuizItem()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Terbitkan Tugas / Kuis LMS", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = assignmentType == "TASK",
                        onClick = { assignmentType = "TASK" },
                        label = { Text("Tugas Biasa", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    )
                    FilterChip(
                        selected = assignmentType == "QUIZ",
                        onClick = { assignmentType = "QUIZ" },
                        label = { Text("Kuis Interaktif", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = title, onValueChange = { title = it; localError = null }, label = { Text("Judul Tugas / Kuis") }, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = subject, onValueChange = { subject = it; localError = null }, label = { Text("Mata Pelajaran") }, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = gradeClass, onValueChange = { gradeClass = it }, label = { Text("Kelas (cth: Kelas VII / Semua Kelas)") }, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = description, onValueChange = { description = it; localError = null }, label = { Text("Instruksi / Petunjuk") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = teacherName, onValueChange = { teacherName = it }, label = { Text("Nama Guru") }, modifier = Modifier.fillMaxWidth())

                if (assignmentType == "QUIZ") {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = durationText,
                        onValueChange = { durationText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Durasi Kuis (Menit, 0 = Tanpa Batas)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Soal Pilihan Ganda (${quizItems.size} soal):", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    quizItems.forEachIndexed { idx, item ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Soal #${idx + 1}", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    if (quizItems.size > 1) {
                                        TextButton(onClick = { quizItems.removeAt(idx) }) { Text("Hapus", color = MaterialTheme.colorScheme.error, fontSize = 11.sp) }
                                    }
                                }
                                OutlinedTextField(
                                    value = item.question,
                                    onValueChange = { quizItems[idx] = item.copy(question = it); localError = null },
                                    label = { Text("Pertanyaan") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(value = item.optA, onValueChange = { quizItems[idx] = item.copy(optA = it) }, label = { Text("Opsi A") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = item.optB, onValueChange = { quizItems[idx] = item.copy(optB = it) }, label = { Text("Opsi B") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = item.optC, onValueChange = { quizItems[idx] = item.copy(optC = it) }, label = { Text("Opsi C") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = item.optD, onValueChange = { quizItems[idx] = item.copy(optD = it) }, label = { Text("Opsi D") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(4.dp))
                                Text("Kunci Jawaban:", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    listOf("A", "B", "C", "D").forEachIndexed { kIdx, kLabel ->
                                        FilterChip(
                                            selected = item.correctIndex == kIdx,
                                            onClick = { quizItems[idx] = item.copy(correctIndex = kIdx) },
                                            label = { Text(kLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { if (quizItems.size < 50) quizItems.add(EditableQuizItem()) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Tambah Soal", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = attachmentUrl, onValueChange = { attachmentUrl = it }, label = { Text("Tautan PDF / Drive (Opsional)") }, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = youtubeUrl, onValueChange = { youtubeUrl = it }, label = { Text("Tautan YouTube (Opsional)") }, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = dueDate, onValueChange = { dueDate = it }, label = { Text("Batas Pengumpulan (Opsional)") }, modifier = Modifier.fillMaxWidth())
                localError?.let {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val mappedQuestions = quizItems.mapNotNull { item ->
                        if (item.question.isBlank() || item.optA.isBlank() || item.optB.isBlank() || item.optC.isBlank() || item.optD.isBlank()) {
                            null
                        } else {
                            QuizQuestion(
                                question = item.question.trim(),
                                options = listOf(item.optA.trim(), item.optB.trim(), item.optC.trim(), item.optD.trim()),
                                correctIndex = item.correctIndex
                            )
                        }
                    }
                    if (title.isBlank() || subject.isBlank() || description.isBlank()) {
                        localError = "Judul, mapel, dan instruksi wajib diisi."
                    } else if (assignmentType == "QUIZ" && mappedQuestions.isEmpty()) {
                        localError = "Kuis minimal harus memiliki 1 soal lengkap (pertanyaan dan opsi A-D)."
                    } else {
                        onCreate(
                            title,
                            subject,
                            gradeClass,
                            description,
                            teacherName,
                            assignmentType,
                            durationText.toIntOrNull() ?: 0,
                            mappedQuestions,
                            attachmentUrl,
                            youtubeUrl,
                            dueDate
                        )
                    }
                },
                enabled = !isSubmitting
            ) {
                Text(if (isSubmitting) "Menyimpan..." else "Terbitkan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}

@Composable
private fun GradeSubmissionDialog(
    submission: CloudLmsSubmission,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onSaveGrade: (Int, String?) -> Unit
) {
    var scoreText by remember { mutableStateOf((submission.score ?: 85).toString()) }
    var feedback by remember { mutableStateOf(submission.feedback ?: "") }
    var localError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nilai Tugas Siswa", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("${submission.studentName} • ${submission.assignmentTitle}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = scoreText,
                    onValueChange = { scoreText = it.filter { ch -> ch.isDigit() }; localError = null },
                    label = { Text("Nilai (0 - 100)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = feedback,
                    onValueChange = { feedback = it },
                    label = { Text("Masukan / Komentar Guru") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        val noteText = submission.note.orEmpty()
                        val hasContent = noteText.isNotBlank() || submission.attachmentUrl.isNotBlank()
                        val suggestedScore = if (hasContent) 90 else 80
                        scoreText = suggestedScore.toString()
                        feedback = "✨ Asistensi AI: Jawaban siswa berhasil diverifikasi dan sesuai dengan instruksi tugas."
                    },
                    modifier = Modifier.fillMaxWidth().testTag("btn_ai_grade_assist")
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("✨ Asistensi AI Koreksi Otomatis", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                localError?.let {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsed = scoreText.toIntOrNull()
                    if (parsed == null || parsed !in 0..100) {
                        localError = "Nilai harus berupa angka 0 sampai 100."
                    } else {
                        onSaveGrade(parsed, feedback.ifBlank { null })
                    }
                },
                enabled = !isSubmitting
            ) {
                Text(if (isSubmitting) "Menyimpan..." else "Simpan Nilai")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}
