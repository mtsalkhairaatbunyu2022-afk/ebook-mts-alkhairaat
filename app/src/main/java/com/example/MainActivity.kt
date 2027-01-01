package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import com.example.ui.theme.tactileBounce
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.BookEntity
import com.example.data.CloudRepository
import com.example.ui.*
import com.example.ui.theme.MyApplicationTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val context = androidx.compose.ui.platform.LocalContext.current
            val scope = rememberCoroutineScope()
            val credentialManager = remember(context) { CredentialManager.create(context) }
            val topLevelFirebaseUser by Firebase.auth.authStateFlow()
                .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

            LaunchedEffect(Unit) {
                attemptAutoSignIn(
                    context = context,
                    credentialManager = credentialManager,
                    onAuthSuccess = {},
                    onUnauthenticated = {},
                    scope = scope
                )
            }

            val activeCloudUid = topLevelFirebaseUser?.uid
            val activeCardUser by viewModel.loggedInUser.collectAsState()
            var cloudAuthLockError by remember { mutableStateOf<String?>(null) }
            var activeSyncState by remember { mutableStateOf(com.example.data.CloudSyncState()) }
            var activeAccessSessionId by remember(activeCloudUid) { mutableStateOf<String?>(null) }
            var schoolAccountsAuthoritativeLoaded by remember(activeCloudUid) { mutableStateOf(false) }

            LaunchedEffect(activeCloudUid) {
                if (activeCloudUid != null) {
                    val cloudRepo = CloudRepository(context)
                    val initialSync = cloudRepo.fetchSyncStateOnce()
                    activeSyncState = initialSync
                    val currentEmail = topLevelFirebaseUser?.email
                    if (!CloudRepository.isEmailAllowedForStudentApp(currentEmail, initialSync)) {
                        cloudAuthLockError = "Akses Ditolak: Akun pribadi (${currentEmail ?: "tidak diketahui"}) tidak diizinkan. Gunakan Akun Bersama Kelas resmi (contoh: kelas7.mtsalkhairaat@gmail.com, kelas8.mtsalkhairaat@gmail.com, atau kelas9.mtsalkhairaat@gmail.com)."
                        signOutGoogle(credentialManager, scope)
                        return@LaunchedEffect
                    }
                    cloudAuthLockError = null

                    val syncStateFlow = cloudRepo.observeSyncState(activeCloudUid)
                        .catch { emit(initialSync) }
                    val catalogFlow = cloudRepo.observePublishedCatalog(activeCloudUid)
                        .catch { emit(emptyList()) }
                    val accountsFlow = cloudRepo.observeActiveSchoolAccounts(activeCloudUid)
                        .catch { emit(emptyList()) }
                    combine(
                        syncStateFlow,
                        catalogFlow,
                        accountsFlow
                    ) { syncState, catalogItems, schoolAccounts ->
                        Triple(syncState, catalogItems, schoolAccounts)
                    }.collect { (syncState, catalogItems, schoolAccounts) ->
                        activeSyncState = syncState
                        val liveEmail = Firebase.auth.currentUser?.email
                        if (liveEmail != null && !CloudRepository.isEmailAllowedForStudentApp(liveEmail, syncState)) {
                            cloudAuthLockError = "Akses Ditolak: Admin mengunci aplikasi hanya untuk Akun Bersama Kelas resmi. Akun ($liveEmail) dikeluarkan otomatis."
                            signOutGoogle(credentialManager, scope)
                            return@collect
                        }
                        if (syncState.accountsAuthoritative || schoolAccounts.isNotEmpty()) {
                            schoolAccountsAuthoritativeLoaded = true
                        }
                        viewModel.applyCloudCatalog(catalogItems, syncState.catalogAuthoritative)
                        viewModel.applyCloudAccounts(schoolAccounts, syncState.accountsAuthoritative)
                    }
                }
            }

            LaunchedEffect(
                activeCloudUid,
                activeCardUser?.id,
                activeCardUser?.name,
                activeCardUser?.role,
                activeCardUser?.gradeClass,
                schoolAccountsAuthoritativeLoaded
            ) {
                val uid = activeCloudUid ?: return@LaunchedEffect
                val fbUser = topLevelFirebaseUser ?: return@LaunchedEffect
                if (!CloudRepository.isEmailAllowedForStudentApp(fbUser.email, activeSyncState)) return@LaunchedEffect

                val cloudRepo = CloudRepository(context)
                val cardUser = activeCardUser
                val roleLabel = when {
                    cloudRepo.isVerifiedAdmin() -> "ADMIN"
                    cardUser?.role.equals("TEACHER", ignoreCase = true) -> "TEACHER"
                    cardUser?.role.equals("STUDENT", ignoreCase = true) -> "STUDENT"
                    else -> "UNVERIFIED"
                }
                val identityName = cardUser?.name?.takeIf { it.isNotBlank() }
                    ?: fbUser.displayName?.takeIf { it.isNotBlank() }
                    ?: fbUser.email
                    ?: "Pengguna Android"
                val cardUsername = cardUser?.email?.takeIf { it.isNotBlank() && !it.contains("@") }
                    ?: cardUser?.name?.takeIf { it.isNotBlank() }
                    ?: "-"
                val gradeOrSubject = cardUser?.gradeClass?.takeIf { it.isNotBlank() } ?: "Menunggu Login Kartu"
                val registeredInAdmin = cardUser != null

                cloudRepo.upsertAndroidAccessSession(
                    context = context,
                    roleLabel = roleLabel,
                    identityName = identityName,
                    username = cardUsername,
                    gradeOrSubject = gradeOrSubject,
                    registeredInAdmin = registeredInAdmin
                ).onSuccess { (sessionId, revoked) ->
                    if (revoked) {
                        cloudAuthLockError = "Akses perangkat Anda telah dikeluarkan dan diblokir oleh Admin Utama."
                        viewModel.performLogout()
                        signOutGoogle(credentialManager, scope)
                    } else {
                        activeAccessSessionId = sessionId
                    }
                }
            }

            val lifecycleOwner = LocalLifecycleOwner.current
            LaunchedEffect(activeCloudUid, activeAccessSessionId, lifecycleOwner) {
                val uid = activeCloudUid ?: return@LaunchedEffect
                val sid = activeAccessSessionId ?: return@LaunchedEffect
                val cloudRepo = CloudRepository(context)
                lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    launch {
                        cloudRepo.observeMyAccessSessionRevoked(uid, sid)
                            .catch { emit(false) }
                            .collect { revoked ->
                                if (revoked) {
                                    cloudAuthLockError = "Sesi Anda baru saja dikeluarkan atau dihapus dari sistem oleh Admin Utama."
                                    viewModel.performLogout()
                                    signOutGoogle(credentialManager, scope)
                                }
                            }
                    }
                    launch {
                        while (true) {
                            val status = cloudRepo.touchAndroidAccessSession(sid)
                            if (status == "MISSING") {
                                val fbUser = topLevelFirebaseUser
                                val cardUser = activeCardUser
                                if (fbUser != null && CloudRepository.isEmailAllowedForStudentApp(fbUser.email, activeSyncState)) {
                                    val roleLabel = when {
                                        cloudRepo.isVerifiedAdmin() -> "ADMIN"
                                        cardUser?.role.equals("TEACHER", ignoreCase = true) -> "TEACHER"
                                        cardUser?.role.equals("STUDENT", ignoreCase = true) -> "STUDENT"
                                        else -> "UNVERIFIED"
                                    }
                                    val identityName = cardUser?.name?.takeIf { it.isNotBlank() }
                                        ?: fbUser.displayName?.takeIf { it.isNotBlank() }
                                        ?: fbUser.email
                                        ?: "Pengguna Android"
                                    val cardUsername = cardUser?.email?.takeIf { it.isNotBlank() && !it.contains("@") }
                                        ?: cardUser?.name?.takeIf { it.isNotBlank() }
                                        ?: "-"
                                    val gradeOrSubject = cardUser?.gradeClass?.takeIf { it.isNotBlank() } ?: "Menunggu Login Kartu"
                                    cloudRepo.upsertAndroidAccessSession(
                                        context = context,
                                        roleLabel = roleLabel,
                                        identityName = identityName,
                                        username = cardUsername,
                                        gradeOrSubject = gradeOrSubject,
                                        registeredInAdmin = cardUser != null
                                    )
                                }
                            }
                            delay(45_000L)
                        }
                    }
                }
            }

            // Bind system theme & VM dark mode states
            MyApplicationTheme(darkTheme = viewModel.isAppDarkMode) {
                val authState by viewModel.authState.collectAsState()
                var showLoginModalFromWelcome by remember { mutableStateOf(false) }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    when (val state = authState) {
                        is AuthState.Loading, is AuthState.Unauthenticated -> {
                            com.example.ui.WelcomeDashboardScreen(
                                viewModel = viewModel,
                                onStartApp = {
                                    showLoginModalFromWelcome = true
                                },
                                onLoginWithCard = {
                                    showLoginModalFromWelcome = true
                                }
                            )
                            if (showLoginModalFromWelcome) {
                                com.example.ui.StudentLoginDialog(
                                    viewModel = viewModel,
                                    onDismiss = { showLoginModalFromWelcome = false },
                                    onLoginSuccess = { showLoginModalFromWelcome = false }
                                )
                            }
                        }
                        is AuthState.Authenticated -> {
                            MainAppContent(
                                viewModel = viewModel,
                                user = state.user,
                                syncState = activeSyncState,
                                cloudAuthLockError = cloudAuthLockError,
                                onClearCloudAuthLockError = { cloudAuthLockError = null },
                                onSwitchGoogleAccount = {
                                    cloudAuthLockError = null
                                    val sidToDelete = activeAccessSessionId
                                    activeAccessSessionId = null
                                    scope.launch {
                                        if (!sidToDelete.isNullOrBlank()) {
                                            CloudRepository(context).deleteAndroidAccessSession(sidToDelete)
                                        }
                                        signOutGoogle(credentialManager, scope) {
                                            onGoogleSignInClicked(
                                                context = context,
                                                credentialManager = credentialManager,
                                                onAuthSuccess = { cloudAuthLockError = null },
                                                onAuthError = { msg -> cloudAuthLockError = msg },
                                                scope = scope
                                            )
                                        }
                                    }
                                },
                                onBackToWelcome = {
                                    viewModel.performLogout()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

enum class SchoolAppNavigator {
    DASHBOARD,
    VIDEOS,
    LMS,
    NOTES
}

enum class LayoutState {
    MAIN_SHELL,
    BOOK_DETAIL,
    PDF_READER
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainAppContent(
    viewModel: AppViewModel,
    user: com.example.data.UserEntity,
    syncState: com.example.data.CloudSyncState = com.example.data.CloudSyncState(),
    cloudAuthLockError: String? = null,
    onClearCloudAuthLockError: () -> Unit = {},
    onSwitchGoogleAccount: () -> Unit = {},
    requestOpenLogin: Boolean = false,
    onResetOpenLogin: () -> Unit = {},
    onBackToWelcome: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var activeLayoutState by rememberSaveable { mutableStateOf(LayoutState.MAIN_SHELL) }
    var currentTabSelected by rememberSaveable { mutableStateOf(SchoolAppNavigator.DASHBOARD) }
    var selectedBookDetail by remember { mutableStateOf<BookEntity?>(null) }
    var showTeacherPinDialog by remember { mutableStateOf(false) }
    var showChangePinDialog by remember { mutableStateOf(false) }
    var showStudentLoginDialog by remember { mutableStateOf(false) }
    var showStudentChangePasswordDialog by remember { mutableStateOf(false) }
    val isTeacher = user.role == "TEACHER" || user.role == "ADMIN"
    val isNamedStudent = !isTeacher
    val firebaseUser by Firebase.auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

    LaunchedEffect(requestOpenLogin) {
        if (requestOpenLogin) {
            showStudentLoginDialog = true
            onResetOpenLogin()
        }
    }

    // Dynamic edge-to-edge layout styling
    AnimatedContent(
        targetState = activeLayoutState,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "LayerTransitions"
    ) { layout ->
        when (layout) {
            LayoutState.MAIN_SHELL -> {
                BackHandler(enabled = currentTabSelected != SchoolAppNavigator.DASHBOARD) {
                    currentTabSelected = SchoolAppNavigator.DASHBOARD
                }
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable {
                                        currentTabSelected = SchoolAppNavigator.DASHBOARD
                                    }
                                ) {
                                    Image(
                                        painter = painterResource(id = R.drawable.logo_alkhairaat),
                                        contentDescription = "Logo",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .padding(end = 10.dp)
                                            .size(28.dp)
                                            .clip(CircleShape)
                                    )
                                    Text(
                                        text = "E-Book MTs Al-Khairaat Bunyu",
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .basicMarquee()
                                            .weight(1f, fill = false),
                                        fontWeight = FontWeight.Black,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            actions = {
                                // Mode Indicator & Switcher Button
                                if (isTeacher) {
                                    val teacherModeInteraction = remember { MutableInteractionSource() }
                                    FilledTonalButton(
                                        onClick = { viewModel.activateStudentMode() },
                                        interactionSource = teacherModeInteraction,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .padding(end = 4.dp)
                                            .tactileBounce(teacherModeInteraction)
                                            .testTag("btn_mode_teacher")
                                    ) {
                                        Icon(Icons.Default.School, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Mode Guru", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                } else {
                                    val switchTeacherInteraction = remember { MutableInteractionSource() }
                                    OutlinedButton(
                                        onClick = { showTeacherPinDialog = true },
                                        interactionSource = switchTeacherInteraction,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .padding(end = 4.dp)
                                            .tactileBounce(switchTeacherInteraction)
                                            .testTag("btn_switch_to_teacher")
                                    ) {
                                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(13.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Mode Guru", fontSize = 11.sp)
                                    }
                                }

                                // Dynamic theme toggle button
                                val themeBtnInteraction = remember { MutableInteractionSource() }
                                IconButton(
                                    onClick = { viewModel.isAppDarkMode = !viewModel.isAppDarkMode },
                                    interactionSource = themeBtnInteraction,
                                    modifier = Modifier
                                        .tactileBounce(themeBtnInteraction, hoverScale = 1.12f, pressScale = 0.88f, hoverLift = (-1).dp)
                                        .testTag("theme_toggle")
                                ) {
                                    Icon(
                                        imageVector = if (viewModel.isAppDarkMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                                        contentDescription = "Toggle Theme"
                                    )
                                }
                                
                                var userMenuExpanded by remember { mutableStateOf(false) }
                                val menuBtnInteraction = remember { MutableInteractionSource() }

                                IconButton(
                                    onClick = { userMenuExpanded = true },
                                    interactionSource = menuBtnInteraction,
                                    modifier = Modifier.tactileBounce(menuBtnInteraction, hoverScale = 1.12f, pressScale = 0.88f, hoverLift = (-1).dp)
                                ) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "Menu Opsi")
                                }

                                DropdownMenu(
                                    expanded = userMenuExpanded,
                                    onDismissRequest = { userMenuExpanded = false }
                                ) {
                                    if (isTeacher) {
                                        DropdownMenuItem(
                                            text = { Text("Kunci & Mode Siswa") },
                                            onClick = {
                                                userMenuExpanded = false
                                                viewModel.activateStudentMode()
                                            },
                                            leadingIcon = {
                                                Icon(Icons.Default.Lock, contentDescription = null)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Ubah PIN Guru") },
                                            onClick = {
                                                userMenuExpanded = false
                                                showChangePinDialog = true
                                            },
                                            leadingIcon = {
                                                Icon(Icons.Default.Password, contentDescription = null)
                                            }
                                        )
                                    } else {
                                        DropdownMenuItem(
                                            text = { Text("Buka Mode Guru (PIN)") },
                                            onClick = {
                                                userMenuExpanded = false
                                                showTeacherPinDialog = true
                                            },
                                            leadingIcon = {
                                                Icon(Icons.Default.LockOpen, contentDescription = null)
                                            }
                                        )
                                    }

                                    DropdownMenuItem(
                                        text = { Text("Ganti Akun (${user.name})") },
                                        onClick = {
                                            userMenuExpanded = false
                                            showStudentLoginDialog = true
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Default.Person, contentDescription = null)
                                        }
                                    )

                                    if (isNamedStudent) {
                                        DropdownMenuItem(
                                            text = { Text("Keluar Akun") },
                                            onClick = {
                                                userMenuExpanded = false
                                                viewModel.performLogout()
                                            },
                                            leadingIcon = {
                                                Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null)
                                            }
                                        )
                                    }

                                    DropdownMenuItem(
                                        text = { Text("Dashboard Awal") },
                                        onClick = {
                                            userMenuExpanded = false
                                            onBackToWelcome()
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.Home,
                                                contentDescription = null
                                            )
                                        }
                                    )
                                }
                            }
                        )
                    },
                    bottomBar = {
                        val orderedTabs = remember(isTeacher) {
                            if (isTeacher) {
                                listOf(
                                    SchoolAppNavigator.DASHBOARD,
                                    SchoolAppNavigator.VIDEOS,
                                    SchoolAppNavigator.LMS,
                                    SchoolAppNavigator.NOTES
                                )
                            } else {
                                listOf(
                                    SchoolAppNavigator.DASHBOARD,
                                    SchoolAppNavigator.LMS,
                                    SchoolAppNavigator.NOTES
                                )
                            }
                        }
                        val navigateToTab: (SchoolAppNavigator) -> Unit = { target ->
                            when (target) {
                                SchoolAppNavigator.DASHBOARD -> viewModel.selectedCategoryFilter = "Buku"
                                SchoolAppNavigator.VIDEOS -> viewModel.selectedCategoryFilter = "Video"
                                else -> {}
                            }
                            currentTabSelected = target
                        }
                        val currentTabIndex = orderedTabs.indexOf(currentTabSelected).coerceAtLeast(0)

                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Quick Back / Dashboard / Next bar matching Desktop Portal Guru
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 3.dp,
                                shadowElevation = 4.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("quick_nav_bar")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val backInteraction = remember { MutableInteractionSource() }
                                    OutlinedButton(
                                        onClick = {
                                            val prevIdx = (currentTabIndex - 1 + orderedTabs.size) % orderedTabs.size
                                            navigateToTab(orderedTabs[prevIdx])
                                        },
                                        interactionSource = backInteraction,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .tactileBounce(backInteraction)
                                            .testTag("btn_quick_back")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                            contentDescription = "Back",
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Back", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                    }

                                    val dashInteraction = remember { MutableInteractionSource() }
                                    FilledTonalButton(
                                        onClick = {
                                            if (isTeacher) {
                                                viewModel.selectedGradeFilter = ""
                                            }
                                            navigateToTab(SchoolAppNavigator.DASHBOARD)
                                        },
                                        interactionSource = dashInteraction,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1.15f)
                                            .height(48.dp)
                                            .tactileBounce(dashInteraction)
                                            .testTag("btn_quick_dashboard")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Home,
                                            contentDescription = "Dashboard",
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Dashboard", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                    }

                                    val nextInteraction = remember { MutableInteractionSource() }
                                    Button(
                                        onClick = {
                                            val nextIdx = (currentTabIndex + 1) % orderedTabs.size
                                            navigateToTab(orderedTabs[nextIdx])
                                        },
                                        interactionSource = nextInteraction,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .tactileBounce(nextInteraction)
                                            .testTag("btn_quick_next")
                                    ) {
                                        Text("Next", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = "Next",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }

                            // Standard interactive M3 navigation bar with active pills
                            NavigationBar(
                                modifier = Modifier.testTag("bottom_nav")
                            ) {
                                NavigationBarItem(
                                    selected = currentTabSelected == SchoolAppNavigator.DASHBOARD,
                                    onClick = { navigateToTab(SchoolAppNavigator.DASHBOARD) },
                                    icon = {
                                        Icon(
                                            imageVector = if (currentTabSelected == SchoolAppNavigator.DASHBOARD) Icons.Default.Dashboard else Icons.Outlined.Dashboard,
                                            contentDescription = if (isTeacher) "Kelola Buku" else "Dashboard"
                                        )
                                    },
                                    label = { Text(if (isTeacher) "Kelola Buku" else "Dashboard", maxLines = 1) },
                                    modifier = Modifier.testTag("nav_dashboard")
                                )

                                if (isTeacher) {
                                    NavigationBarItem(
                                        selected = currentTabSelected == SchoolAppNavigator.VIDEOS,
                                        onClick = { navigateToTab(SchoolAppNavigator.VIDEOS) },
                                        icon = {
                                            Icon(
                                                imageVector = if (currentTabSelected == SchoolAppNavigator.VIDEOS) Icons.Default.VideoLibrary else Icons.Outlined.VideoLibrary,
                                                contentDescription = "Kelola Video"
                                            )
                                        },
                                        label = { Text("Kelola Video", maxLines = 1) },
                                        modifier = Modifier.testTag("nav_videos")
                                    )
                                }

                                NavigationBarItem(
                                    selected = currentTabSelected == SchoolAppNavigator.LMS,
                                    onClick = { navigateToTab(SchoolAppNavigator.LMS) },
                                    icon = {
                                        Icon(
                                            imageVector = if (currentTabSelected == SchoolAppNavigator.LMS) Icons.Default.Assignment else Icons.Outlined.Assignment,
                                            contentDescription = if (isTeacher) "Kelola LMS" else "LMS & Tugas"
                                        )
                                    },
                                    label = { Text(if (isTeacher) "Kelola LMS" else "LMS & Tugas", maxLines = 1) },
                                    modifier = Modifier.testTag("nav_lms")
                                )

                                NavigationBarItem(
                                    selected = currentTabSelected == SchoolAppNavigator.NOTES,
                                    onClick = { navigateToTab(SchoolAppNavigator.NOTES) },
                                    icon = {
                                        Icon(
                                            imageVector = if (currentTabSelected == SchoolAppNavigator.NOTES) Icons.Default.EditNote else Icons.Outlined.EditNote,
                                            contentDescription = "Catatan"
                                        )
                                    },
                                    label = { Text("Catatan", maxLines = 1) },
                                    modifier = Modifier.testTag("nav_notes")
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (currentTabSelected) {
                            SchoolAppNavigator.DASHBOARD, SchoolAppNavigator.VIDEOS -> {
                                BookDashboard(
                                    viewModel = viewModel,
                                    user = user,
                                    isVideoTabActive = currentTabSelected == SchoolAppNavigator.VIDEOS,
                                    onNavigateToTab = { targetTab -> currentTabSelected = targetTab },
                                    onBookSelected = { book ->
                                        val isStudentLocked = !isTeacher && book.gradeClass.startsWith("Kelas") && user.gradeClass.startsWith("Kelas") && book.gradeClass != user.gradeClass
                                        val teacherMapel = user.gradeClass.removePrefix("Mapel:").trim()
                                        val isTeacherSubjectLocked = user.role == "TEACHER" && user.gradeClass.startsWith("Mapel:") &&
                                            !teacherMapel.equals("Semua", ignoreCase = true) &&
                                            !teacherMapel.equals("Semua Mapel", ignoreCase = true) &&
                                            !teacherMapel.contains(book.subject, ignoreCase = true) &&
                                            !book.subject.contains(teacherMapel, ignoreCase = true) &&
                                            teacherMapel.split(",", "&", "/", ";").map { it.trim().lowercase() }.none { ts -> ts.isNotEmpty() && (book.subject.lowercase().contains(ts) || ts.contains(book.subject.lowercase())) }

                                        if (isStudentLocked) {
                                            android.widget.Toast.makeText(
                                                context,
                                                "Akses Ditolak: Buku '${book.title}' khusus untuk ${book.gradeClass}. Akses Anda dikunci untuk ${user.gradeClass}.",
                                                android.widget.Toast.LENGTH_LONG
                                            ).show()
                                        } else if (isTeacherSubjectLocked) {
                                            val teacherSubject = user.gradeClass.removePrefix("Mapel:").trim()
                                            android.widget.Toast.makeText(
                                                context,
                                                "Akses Ditolak: Buku '${book.title}' (Mapel: ${book.subject}) bukan mata pelajaran ampu Anda. Akun Anda dikunci khusus untuk Mata Pelajaran ${teacherSubject}.",
                                                android.widget.Toast.LENGTH_LONG
                                            ).show()
                                        } else {
                                            selectedBookDetail = book
                                            activeLayoutState = LayoutState.BOOK_DETAIL
                                        }
                                    },
                                    onOpenLogin = {
                                        showStudentLoginDialog = true
                                    }
                                )
                            }
                            SchoolAppNavigator.LMS -> {
                                val signedUser = firebaseUser
                                if (signedUser == null) {
                                    CloudAuthGateCard(
                                        onSignedIn = {},
                                        schoolUser = user,
                                        externalErrorMessage = cloudAuthLockError,
                                        onClearExternalError = onClearCloudAuthLockError
                                    )
                                } else {
                                    val uid = signedUser.uid
                                    key(uid) {
                                        val cloudViewModel: CloudLmsViewModel = viewModel(
                                            key = uid,
                                            factory = viewModelFactory {
                                                initializer {
                                                    val app = checkNotNull(this[APPLICATION_KEY]) {
                                                        "APPLICATION_KEY missing from CreationExtras"
                                                    }
                                                    val databaseId = app.getString(R.string.firestore_database_id)
                                                    val db = FirebaseFirestore.getInstance(databaseId)
                                                    CloudLmsViewModel(CloudRepository(db), uid)
                                                }
                                            }
                                        )
                                        CloudLmsScreen(
                                            cloudViewModel = cloudViewModel,
                                            firebaseUser = signedUser,
                                            schoolUser = user,
                                            syncState = syncState,
                                            onSwitchGoogleAccount = onSwitchGoogleAccount,
                                            onSyncCatalogToLocal = { items ->
                                                viewModel.mergeCloudCatalog(items)
                                            }
                                        )
                                    }
                                }
                            }
                            SchoolAppNavigator.NOTES -> {
                                NotesScreen(
                                    viewModel = viewModel,
                                    user = user,
                                    onBookSelected = { book ->
                                        val isStudentLocked = !isTeacher && book.gradeClass.startsWith("Kelas") && user.gradeClass.startsWith("Kelas") && book.gradeClass != user.gradeClass
                                        val teacherMapel2 = user.gradeClass.removePrefix("Mapel:").trim()
                                        val isTeacherSubjectLocked = user.role == "TEACHER" && user.gradeClass.startsWith("Mapel:") &&
                                            !teacherMapel2.equals("Semua", ignoreCase = true) &&
                                            !teacherMapel2.equals("Semua Mapel", ignoreCase = true) &&
                                            !teacherMapel2.contains(book.subject, ignoreCase = true) &&
                                            !book.subject.contains(teacherMapel2, ignoreCase = true) &&
                                            teacherMapel2.split(",", "&", "/", ";").map { it.trim().lowercase() }.none { ts -> ts.isNotEmpty() && (book.subject.lowercase().contains(ts) || ts.contains(book.subject.lowercase())) }

                                        if (isStudentLocked) {
                                            android.widget.Toast.makeText(
                                                context,
                                                "Akses Ditolak: Buku '${book.title}' khusus untuk ${book.gradeClass}.",
                                                android.widget.Toast.LENGTH_LONG
                                            ).show()
                                        } else if (isTeacherSubjectLocked) {
                                            val teacherSubject = user.gradeClass.removePrefix("Mapel:").trim()
                                            android.widget.Toast.makeText(
                                                context,
                                                "Akses Ditolak: Buku '${book.title}' bukan mata pelajaran ampu Anda (${teacherSubject}).",
                                                android.widget.Toast.LENGTH_LONG
                                            ).show()
                                        } else {
                                            selectedBookDetail = book
                                            activeLayoutState = LayoutState.BOOK_DETAIL
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                if (showStudentLoginDialog) {
                    StudentLoginDialog(
                        viewModel = viewModel,
                        onDismiss = { showStudentLoginDialog = false },
                        onLoginSuccess = {
                            showStudentLoginDialog = false
                        }
                    )
                }
                if (showStudentChangePasswordDialog && isNamedStudent) {
                    StudentChangePasswordDialog(
                        user = user,
                        viewModel = viewModel,
                        onDismiss = { showStudentChangePasswordDialog = false },
                        onSuccess = {
                            showStudentChangePasswordDialog = false
                        }
                    )
                }
                if (showTeacherPinDialog) {
                    TeacherPinDialog(
                        onDismiss = { showTeacherPinDialog = false },
                        onVerifyPin = { pin -> viewModel.activateTeacherMode(pin) },
                        onSuccess = { showTeacherPinDialog = false }
                    )
                }
                if (showChangePinDialog) {
                    ChangeTeacherPinDialog(
                        currentPin = viewModel.teacherPin,
                        onDismiss = { showChangePinDialog = false },
                        onPinChanged = { newPin -> viewModel.updateTeacherPin(newPin) }
                    )
                }
            }

            LayoutState.BOOK_DETAIL -> {
                BackHandler {
                    activeLayoutState = LayoutState.MAIN_SHELL
                    selectedBookDetail = null
                }
                if (selectedBookDetail != null) {
                    BookDetailScreen(
                        book = selectedBookDetail!!,
                        viewModel = viewModel,
                        onRead = {
                            activeLayoutState = LayoutState.PDF_READER
                        },
                        onBack = {
                            activeLayoutState = LayoutState.MAIN_SHELL
                            selectedBookDetail = null
                        }
                    )
                }
            }

            LayoutState.PDF_READER -> {
                BackHandler {
                    activeLayoutState = LayoutState.MAIN_SHELL
                }
                if (selectedBookDetail != null) {
                    val book = selectedBookDetail!!
                    // Prepare the physical file path indicator (Downloaded or Programmatically generated cache)
                    val pdfFile = File(
                        viewModel.getApplication<android.app.Application>().filesDir,
                        "${book.id}.pdf"
                    )

                    var fileExists by remember(book.id) { mutableStateOf(pdfFile.exists()) }
                    // Instant background PDF loader without delay
                    LaunchedEffect(book.id) {
                        if (!pdfFile.exists()) {
                            withContext(Dispatchers.IO) {
                                viewModel.generateSamplePdf(book.id)
                            }
                        }
                        fileExists = true
                    }

                    if (fileExists) {
                        PdfPageReader(
                            file = pdfFile,
                            bookId = book.id,
                            bookTitle = book.title,
                            bookGradeClass = book.gradeClass,
                            userId = user.id,
                            isDarkMode = viewModel.isAppDarkMode,
                            viewModel = viewModel,
                            onBack = {
                                activeLayoutState = LayoutState.MAIN_SHELL
                            }
                        )
                    } else {
                        // Cozy rendering progress spinner
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator()
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = "Mempersiapkan Berkas Buku...",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Membuat format render acuan halaman PDF secara aman.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
