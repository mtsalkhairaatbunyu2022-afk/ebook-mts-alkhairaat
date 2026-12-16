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
import com.example.data.SubmissionStatus
import com.example.data.SubmissionType
import com.example.data.UserEntity
import com.google.firebase.auth.FirebaseUser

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
                                        onSubmitClick = { selectedAssignmentForSubmit = assignment }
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

    if (showCreateAssignmentDialog && canManageLms) {
        CreateAssignmentDialog(
            teacherDefaultName = schoolUser.name.ifBlank { firebaseUser.displayName ?: "Guru MTs Al-Khairaat" },
            isSubmitting = isSubmitting,
            onDismiss = { showCreateAssignmentDialog = false },
            onCreate = { title, subject, grade, desc, teacher, fileUrl, ytUrl, due ->
                cloudViewModel.createAssignment(
                    title = title,
                    subject = subject,
                    gradeClass = grade,
                    description = desc,
                    teacherName = teacher,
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
                Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(6.dp)) {
                    Text(
                        text = "${assignment.subject} • ${assignment.gradeClass}",
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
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
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("btn_submit_assignment_${assignment.id}")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (existingSubmission == null) "Kirim Tugas" else "Perbarui Jawaban", fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
            submission.note?.takeIf { it.isNotBlank() }?.let { note ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(text = "Catatan: $note", fontSize = 12.sp)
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onOpenAttachment(submission.attachmentUrl) }) {
                    Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Lihat Jawaban", fontSize = 11.sp)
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
            existingSubmission?.let { SubmissionType.fromRaw(it.submissionType) } ?: SubmissionType.FILE
        )
    }
    var attachmentUrl by remember { mutableStateOf(existingSubmission?.attachmentUrl ?: "") }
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
                    SubmissionType.entries.forEach { type ->
                        FilterChip(
                            selected = selectedType == type,
                            onClick = { selectedType = type },
                            label = { Text(type.label, fontSize = 11.sp) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = attachmentUrl,
                    onValueChange = { attachmentUrl = it; localError = null },
                    label = { Text("Tautan File Drive / Foto / YouTube") },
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
                localError?.let { err ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(err, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (attachmentUrl.isBlank()) {
                        localError = "Tautan berkas/foto/video wajib diisi."
                    } else {
                        onSubmit(selectedType, attachmentUrl, note.ifBlank { null })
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
private fun CreateAssignmentDialog(
    teacherDefaultName: String,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String, String, String, String, String, String?, String?, String?) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf("") }
    var gradeClass by remember { mutableStateOf("Semua Kelas") }
    var description by remember { mutableStateOf("") }
    var teacherName by remember { mutableStateOf(teacherDefaultName) }
    var attachmentUrl by remember { mutableStateOf("") }
    var youtubeUrl by remember { mutableStateOf("") }
    var dueDate by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Terbitkan Tugas LMS Baru", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = title, onValueChange = { title = it; localError = null }, label = { Text("Judul Tugas") }, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = subject, onValueChange = { subject = it; localError = null }, label = { Text("Mata Pelajaran") }, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = gradeClass, onValueChange = { gradeClass = it }, label = { Text("Kelas (cth: Kelas VII / Semua Kelas)") }, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = description, onValueChange = { description = it; localError = null }, label = { Text("Instruksi Tugas") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = teacherName, onValueChange = { teacherName = it }, label = { Text("Nama Guru") }, modifier = Modifier.fillMaxWidth())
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
                    if (title.isBlank() || subject.isBlank() || description.isBlank()) {
                        localError = "Judul, mapel, dan instruksi wajib diisi."
                    } else {
                        onCreate(title, subject, gradeClass, description, teacherName, attachmentUrl, youtubeUrl, dueDate)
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
