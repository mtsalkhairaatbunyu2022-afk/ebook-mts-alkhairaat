import { initializeApp } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-app.js";
import {
  getAuth,
  GoogleAuthProvider,
  signInWithPopup,
  signOut,
  onAuthStateChanged,
  setPersistence,
  browserLocalPersistence
} from "https://www.gstatic.com/firebasejs/10.14.1/firebase-auth.js";
import {
  getFirestore,
  collection,
  doc,
  getDoc,
  getDocs,
  setDoc,
  updateDoc,
  deleteDoc,
  query,
  where,
  onSnapshot,
  serverTimestamp
} from "https://www.gstatic.com/firebasejs/10.14.1/firebase-firestore.js";

export const FIREBASE_CONFIG = {
  apiKey: "AIzaSyC5769YfauApuNvd1d9_KV5mOyNLZEvBg4",
  authDomain: "gen-lang-client-0529075523.firebaseapp.com",
  projectId: "gen-lang-client-0529075523",
  storageBucket: "gen-lang-client-0529075523.firebasestorage.app",
  messagingSenderId: "661578038342",
  appId: "1:661578038342:android:a8f9b977a8b053f9f5de47"
};

export const FIRESTORE_DATABASE_ID = "ai-studio-android-ebooksek-a085adb0-28dd-48a5-ac68-be888ace9a5f";
export const ADMIN_EMAIL = "edutek2026@gmail.com";

const app = initializeApp(FIREBASE_CONFIG);
export const auth = getAuth(app);
export const db = getFirestore(app, FIRESTORE_DATABASE_ID);

setPersistence(auth, browserLocalPersistence).catch((err) => {
  console.warn("Gagal menyetel persistence auth:", err);
});

export function isVerifiedAdmin(user) {
  if (!user) return false;
  const email = String(user.email || "").trim().toLowerCase();
  return email === ADMIN_EMAIL;
}

export function isVerifiedTeacher(user, syncState = null) {
  if (!user) return false;
  const email = String(user.email || "").trim().toLowerCase();
  if (!email || email === ADMIN_EMAIL) return false;
  if (email === "mtsalkhairaatbunyu2022@gmail.com") return true;
  const allowed = Array.isArray(syncState?.allowedTeacherEmails)
    ? syncState.allowedTeacherEmails.map((e) => String(e || "").trim().toLowerCase()).filter(Boolean)
    : [];
  return allowed.includes(email);
}

export function isPortalManager(user, syncState = null) {
  return isVerifiedAdmin(user) || isVerifiedTeacher(user, syncState);
}

export function getTeacherProfileLabel(email, syncState = null) {
  const clean = String(email || "").trim().toLowerCase();
  if (!clean || !syncState || !syncState.teacherProfiles || typeof syncState.teacherProfiles !== "object") {
    return "";
  }
  for (const [k, v] of Object.entries(syncState.teacherProfiles)) {
    if (String(k || "").trim().toLowerCase() === clean && v) {
      return String(v);
    }
  }
  return "";
}

export function sanitizeDocId(raw, prefix = "doc") {
  const cleaned = String(raw || "")
    .trim()
    .replace(/[^a-zA-Z0-9_-]/g, "_")
    .replace(/_+/g, "_")
    .slice(0, 110);
  if (cleaned && /^[a-zA-Z0-9_-]+$/.test(cleaned)) return cleaned;
  return `${prefix}_${Date.now()}_${Math.random().toString(36).slice(2, 7)}`;
}

function normalizeCatalogCategory(rawCategory, fileUrl = "") {
  const val = String(rawCategory || "").trim().toLowerCase();
  const urlLower = String(fileUrl || "").toLowerCase();
  if (val === "video" || urlLower.includes("youtube.com") || urlLower.includes("youtu.be")) return "Video";
  if (val === "modul") return "Modul";
  if (val === "kontekstual") return "Kontekstual";
  if (val === "asesmen") return "Asesmen";
  return "Buku";
}

function stripUndefined(obj) {
  const out = {};
  for (const [k, v] of Object.entries(obj)) {
    if (v !== undefined && v !== null) out[k] = v;
  }
  return out;
}

export const DEFAULT_SHARED_CLASS_EMAILS = [
  "kelas7.mtsalkhairaat@gmail.com",
  "kelas8.mtsalkhairaat@gmail.com",
  "kelas9.mtsalkhairaat@gmail.com"
];

export const DEFAULT_SHARED_EMAIL_GRADES = {
  "kelas7.mtsalkhairaat@gmail.com": "Kelas VII",
  "kelas8.mtsalkhairaat@gmail.com": "Kelas VIII",
  "kelas9.mtsalkhairaat@gmail.com": "Kelas IX"
};

export function isEmailAllowedForStudentApp(email, syncState = null) {
  const clean = String(email || "").trim().toLowerCase();
  if (!clean) return false;
  if (clean === ADMIN_EMAIL) return true;
  if (syncState && syncState.lockSharedAccountsOnly === false) return true;

  const allowedSet = new Set(DEFAULT_SHARED_CLASS_EMAILS.map((e) => e.toLowerCase()));
  if (syncState && Array.isArray(syncState.allowedSharedEmails)) {
    syncState.allowedSharedEmails.forEach((e) => {
      const norm = String(e || "").trim().toLowerCase();
      if (norm) allowedSet.add(norm);
    });
  }
  if (syncState && Array.isArray(syncState.allowedTeacherEmails)) {
    syncState.allowedTeacherEmails.forEach((e) => {
      const norm = String(e || "").trim().toLowerCase();
      if (norm) allowedSet.add(norm);
    });
  }
  return allowedSet.has(clean);
}

export function getExpectedGradeForSharedEmail(email, syncState = null) {
  const clean = String(email || "").trim().toLowerCase();
  if (!clean) return null;
  if (syncState && syncState.sharedEmailGrades && typeof syncState.sharedEmailGrades === "object") {
    for (const [k, v] of Object.entries(syncState.sharedEmailGrades)) {
      if (String(k || "").trim().toLowerCase() === clean && v) {
        return String(v);
      }
    }
  }
  return DEFAULT_SHARED_EMAIL_GRADES[clean] || null;
}

export async function signInGoogle({ selectAccount = true } = {}) {
  const provider = new GoogleAuthProvider();
  if (selectAccount) {
    provider.setCustomParameters({ prompt: "select_account" });
  }
  try {
    const result = await signInWithPopup(auth, provider);
    return result.user;
  } catch (err) {
    if (err && err.code === "auth/unauthorized-domain") {
      const host = window.location.hostname || "domain ini";
      throw new Error(
        `Domain '${host}' belum diotorisasi di Firebase Console. Buka Firebase Console -> Authentication -> Settings -> Authorized domains lalu tambahkan '${host}'.`
      );
    }
    throw err;
  }
}

export async function signOutGoogle() {
  await signOut(auth);
}

export function watchAuth(callback) {
  return onAuthStateChanged(auth, callback);
}

export async function syncUserProfile({ displayName, role = "STUDENT", gradeClass = "Kelas VII" }) {
  const user = auth.currentUser;
  if (!user) throw new Error("Silakan login Google terlebih dahulu.");
  const uid = sanitizeDocId(user.uid, "usr");
  const ref = doc(db, "users", uid);
  const snap = await getDoc(ref);
  const safeName = String(displayName || user.displayName || "Pengguna MTs Al-Khairaat").trim().slice(0, 120) || "Pengguna";
  const safeGrade = String(gradeClass || "Kelas VII").trim().slice(0, 80);
  const normalizedRole = isVerifiedAdmin(user) ? "ADMIN" : (role === "TEACHER" ? "TEACHER" : "STUDENT");

  if (snap.exists()) {
    await updateDoc(ref, {
      displayName: safeName,
      gradeClass: safeGrade,
      updatedAt: serverTimestamp()
    });
  } else {
    await setDoc(ref, {
      userId: user.uid,
      displayName: safeName,
      role: normalizedRole,
      gradeClass: safeGrade,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
  }
}

// ==========================================
// PASSWORD HASHING & CLOUD SYNC STATE
// ==========================================

export async function hashAccountPassword(username, password) {
  const raw = `mts_alkhairaat_v1:${String(username || "").trim().toLowerCase()}:${String(password || "").trim()}`;
  const data = new TextEncoder().encode(raw);
  const hashBuffer = await crypto.subtle.digest("SHA-256", data);
  const hashArray = Array.from(new Uint8Array(hashBuffer));
  return hashArray.map((b) => b.toString(16).padStart(2, "0")).join("");
}

export async function markSyncState({
  catalogAuthoritative,
  accountsAuthoritative,
  lockSharedAccountsOnly,
  allowedSharedEmails,
  sharedEmailGrades,
  allowedTeacherEmails,
  teacherProfiles
} = {}) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) return;
  const payload = { updatedAt: serverTimestamp() };
  if (typeof catalogAuthoritative === "boolean") payload.catalogAuthoritative = catalogAuthoritative;
  if (typeof accountsAuthoritative === "boolean") payload.accountsAuthoritative = accountsAuthoritative;
  if (typeof lockSharedAccountsOnly === "boolean") payload.lockSharedAccountsOnly = lockSharedAccountsOnly;
  if (Array.isArray(allowedSharedEmails)) payload.allowedSharedEmails = allowedSharedEmails.slice(0, 50);
  if (sharedEmailGrades && typeof sharedEmailGrades === "object") payload.sharedEmailGrades = sharedEmailGrades;
  if (Array.isArray(allowedTeacherEmails)) payload.allowedTeacherEmails = allowedTeacherEmails.slice(0, 50);
  if (teacherProfiles && typeof teacherProfiles === "object") payload.teacherProfiles = teacherProfiles;
  await setDoc(doc(db, "app_config", "sync_state"), payload, { merge: true });
}

export async function fetchSyncStateOnce() {
  const user = auth.currentUser;
  if (!user) {
    return {
      catalogAuthoritative: false,
      accountsAuthoritative: false,
      lockSharedAccountsOnly: true,
      allowedSharedEmails: [],
      sharedEmailGrades: {},
      allowedTeacherEmails: [],
      teacherProfiles: {}
    };
  }
  try {
    const snap = await getDoc(doc(db, "app_config", "sync_state"));
    if (snap.exists()) {
      const data = snap.data() || {};
      return {
        catalogAuthoritative: Boolean(data.catalogAuthoritative),
        accountsAuthoritative: Boolean(data.accountsAuthoritative),
        lockSharedAccountsOnly: data.lockSharedAccountsOnly !== false,
        allowedSharedEmails: Array.isArray(data.allowedSharedEmails) ? data.allowedSharedEmails : [],
        sharedEmailGrades: data.sharedEmailGrades && typeof data.sharedEmailGrades === "object" ? data.sharedEmailGrades : {},
        allowedTeacherEmails: Array.isArray(data.allowedTeacherEmails) ? data.allowedTeacherEmails : [],
        teacherProfiles: data.teacherProfiles && typeof data.teacherProfiles === "object" ? data.teacherProfiles : {}
      };
    }
  } catch (err) {
    console.warn("fetchSyncStateOnce warning:", err);
  }
  return {
    catalogAuthoritative: false,
    accountsAuthoritative: false,
    lockSharedAccountsOnly: true,
    allowedSharedEmails: [],
    sharedEmailGrades: {},
    allowedTeacherEmails: [],
    teacherProfiles: {}
  };
}

export async function saveMultiTeacherRoster({ allowedTeacherEmails = [], teacherProfiles = {} } = {}) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) throw new Error(`Hanya Admin utama (${ADMIN_EMAIL}) yang dapat mengatur daftar Guru Pengelola.`);
  const emailList = [];
  const seen = new Set();
  for (const raw of (Array.isArray(allowedTeacherEmails) ? allowedTeacherEmails : [])) {
    const clean = String(raw || "").trim().toLowerCase();
    if (clean && clean.includes("@") && !seen.has(clean)) {
      seen.add(clean);
      emailList.push(clean);
    }
  }
  const cleanProfiles = {};
  for (const email of emailList.slice(0, 50)) {
    const rawLabel = teacherProfiles[email] || teacherProfiles[email.toLowerCase()] || "";
    const label = String(rawLabel).trim().slice(0, 120);
    if (label) cleanProfiles[email] = label;
  }
  await markSyncState({
    allowedTeacherEmails: emailList.slice(0, 50),
    teacherProfiles: cleanProfiles
  });
}

export async function syncSharedAccountPolicy({ lockSharedAccountsOnly = true, classAccounts = null } = {}) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) throw new Error("Hanya Admin yang dapat mengatur kunci akun bersama.");
  let accountsList = Array.isArray(classAccounts) ? classAccounts : null;
  if (!accountsList) {
    const snap = await getDocs(collection(db, "class_accounts"));
    accountsList = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
  }
  const emailSet = new Set(DEFAULT_SHARED_CLASS_EMAILS.map((e) => e.toLowerCase()));
  const gradeMap = { ...DEFAULT_SHARED_EMAIL_GRADES };
  accountsList.forEach((acc) => {
    const email = String(acc?.email || "").trim().toLowerCase();
    const grade = String(acc?.gradeClass || "").trim();
    if (email && email.includes("@")) {
      emailSet.add(email);
      if (grade) gradeMap[email] = grade;
    }
  });
  await markSyncState({
    lockSharedAccountsOnly: Boolean(lockSharedAccountsOnly),
    allowedSharedEmails: Array.from(emailSet),
    sharedEmailGrades: gradeMap
  });
}

export function observeSyncState(onData, onError) {
  if (!auth.currentUser) return () => {};
  return onSnapshot(
    doc(db, "app_config", "sync_state"),
    (snap) => {
      onData(snap.exists() ? snap.data() : { catalogAuthoritative: false, accountsAuthoritative: false, lockSharedAccountsOnly: true });
    },
    (err) => {
      if (onError) onError(err);
    }
  );
}

// ==========================================
// CATALOG CLOUD SYNC (Admin -> Firestore -> App)
// ==========================================

export async function fetchPublishedCatalogAndSyncStateOnce() {
  const user = auth.currentUser;
  if (!user) return null;
  const [stateSnap, catalogSnap] = await Promise.all([
    getDoc(doc(db, "app_config", "sync_state")),
    getDocs(query(collection(db, "catalog"), where("published", "==", true)))
  ]);
  const syncState = stateSnap.exists()
    ? stateSnap.data()
    : { catalogAuthoritative: false, accountsAuthoritative: false, lockSharedAccountsOnly: true };
  const items = catalogSnap.docs.map((d) => ({ id: d.id, ...d.data() }));
  return { syncState, items };
}

export async function fetchCloudAdminSnapshot(syncStateOverride = null) {
  const user = auth.currentUser;
  if (!user) throw new Error("Silakan masuk dengan Google terlebih dahulu.");
  const syncState = syncStateOverride || await fetchSyncStateOnce();
  if (isVerifiedAdmin(user)) {
    const [catalogSnap, accountsSnap, classAccountsSnap, assignmentsSnap] = await Promise.all([
      getDocs(collection(db, "catalog")),
      getDocs(collection(db, "school_accounts")),
      getDocs(collection(db, "class_accounts")),
      getDocs(collection(db, "lms_assignments"))
    ]);
    const catalogItems = catalogSnap.docs.map((d) => ({ id: d.id, ...d.data() }));
    const schoolAccounts = accountsSnap.docs.map((d) => ({ id: d.id, ...d.data() }));
    const classAccounts = classAccountsSnap.docs.map((d) => ({ id: d.id, ...d.data() }));
    const assignmentsCount = assignmentsSnap.size;
    return { role: "SUPER_ADMIN", syncState, catalogItems, schoolAccounts, classAccounts, assignmentsCount };
  }
  if (isVerifiedTeacher(user, syncState)) {
    const [catalogSnap, assignmentsSnap] = await Promise.all([
      getDocs(query(collection(db, "catalog"), where("userId", "==", user.uid))),
      getDocs(query(collection(db, "lms_assignments"), where("userId", "==", user.uid)))
    ]);
    const catalogItems = catalogSnap.docs.map((d) => ({ id: d.id, ...d.data() }));
    return { role: "TEACHER", syncState, catalogItems, schoolAccounts: [], classAccounts: [], assignmentsCount: assignmentsSnap.size };
  }
  throw new Error(`Akun ${user.email || ""} belum terdaftar sebagai Guru Pengelola ataupun Admin (${ADMIN_EMAIL}).`);
}

export async function syncCatalogBatchToCloud(items = [], { replaceAll = true, syncState = null } = {}) {
  const user = auth.currentUser;
  const resolvedState = syncState || await fetchSyncStateOnce();
  const isSuper = isVerifiedAdmin(user);
  const isTeacher = isVerifiedTeacher(user, resolvedState);
  if (!isSuper && !isTeacher) {
    throw new Error(`Akun ${user?.email || ""} tidak memiliki izin mengelola materi Cloud.`);
  }

  const prepared = [];
  const activeIds = new Set();
  const uidPrefix = sanitizeDocId(user.uid, "u").slice(0, 8);

  for (const item of (Array.isArray(items) ? items : [])) {
    if (!item || typeof item !== "object") continue;
    const title = String(item.title || "").trim().slice(0, 200);
    const fileUrl = String(item.fileUrl || "").trim().slice(0, 1000);
    if (!title || !fileUrl) continue;

    const rawId = item.id
      ? sanitizeDocId(item.id, "cat")
      : (isSuper ? sanitizeDocId(`cat_${title}`, "cat") : sanitizeDocId(`cat_${uidPrefix}_${title}`, "cat"));
    const id = rawId;
    activeIds.add(id);
    const parsedPages = parseInt(item.pageCount, 10);
    const safePages = Number.isFinite(parsedPages) && parsedPages >= 0 && parsedPages <= 5000 ? parsedPages : undefined;

    const payloadBase = stripUndefined({
      title,
      author: String(item.author || "MTs Al-Khairaat Bunyu").trim().slice(0, 120) || undefined,
      subject: String(item.subject || "Mata Pelajaran").trim().slice(0, 100) || "Mata Pelajaran",
      gradeClass: String(item.gradeClass || "Kelas VII").trim().slice(0, 60) || "Kelas VII",
      teacherOwner: String(item.teacherOwner || user.displayName || "Guru Sekolah").trim().slice(0, 120) || undefined,
      year: String(item.year || "2026").trim().slice(0, 20) || undefined,
      pageCount: safePages,
      fileUrl,
      category: normalizeCatalogCategory(item.category, fileUrl),
      description: String(item.description || "").trim().slice(0, 1500) || undefined,
      published: true,
      updatedAt: serverTimestamp()
    });
    prepared.push({ id, title, payloadBase });
  }

  // Delete removed docs FIRST so deleted books are always purged immediately
  // For Teachers, ONLY delete documents owned by their own user.uid!
  if (replaceAll) {
    const existingSnap = isSuper
      ? await getDocs(collection(db, "catalog"))
      : await getDocs(query(collection(db, "catalog"), where("userId", "==", user.uid)));
    for (const d of existingSnap.docs) {
      if (!activeIds.has(d.id)) {
        await deleteDoc(doc(db, "catalog", d.id));
      }
    }
  }

  let synced = 0;
  const failedTitles = [];
  for (const entry of prepared) {
    try {
      let targetId = entry.id;
      let ref = doc(db, "catalog", targetId);
      let snap = await getDoc(ref);
      if (snap.exists()) {
        const existingData = snap.data() || {};
        if (!isSuper && existingData.userId && existingData.userId !== user.uid) {
          // Never touch another teacher's doc ID; allocate a scoped ID for this teacher
          targetId = sanitizeDocId(`cat_${uidPrefix}_${entry.id}`, "cat");
          ref = doc(db, "catalog", targetId);
          snap = await getDoc(ref);
        }
      }
      if (snap.exists()) {
        const existingData = snap.data() || {};
        if (existingData.userId && existingData.createdAt) {
          await updateDoc(ref, entry.payloadBase);
        } else {
          await setDoc(ref, {
            userId: user.uid,
            ...entry.payloadBase,
            createdAt: serverTimestamp()
          });
        }
      } else {
        await setDoc(ref, {
          userId: user.uid,
          ...entry.payloadBase,
          createdAt: serverTimestamp()
        });
      }
      synced++;
    } catch (itemErr) {
      console.warn(`Gagal menyinkronkan materi "${entry.title}":`, itemErr);
      failedTitles.push(`${entry.title} (${itemErr?.message || "ditolak aturan Cloud"})`);
    }
  }

  if (isSuper) {
    await markSyncState({ catalogAuthoritative: true });
  }
  if (failedTitles.length > 0 && synced === 0 && prepared.length > 0) {
    throw new Error(`Sebagian materi gagal tersimpan ke Cloud: ${failedTitles.slice(0, 2).join(", ")}`);
  }
  return synced;
}

export async function deleteCatalogItemFromCloud(itemId, fallbackTitle = "", syncState = null) {
  const user = auth.currentUser;
  const resolvedState = syncState || await fetchSyncStateOnce();
  const isSuper = isVerifiedAdmin(user);
  const isTeacher = isVerifiedTeacher(user, resolvedState);
  if (!isSuper && !isTeacher) throw new Error("Anda tidak memiliki izin menghapus item katalog Cloud.");

  const candidateIds = new Set();
  if (itemId) {
    candidateIds.add(sanitizeDocId(itemId, "cat"));
    const raw = String(itemId).trim();
    if (/^[a-zA-Z0-9_-]{1,128}$/.test(raw)) candidateIds.add(raw);
  }
  if (fallbackTitle) {
    const uidPrefix = sanitizeDocId(user.uid, "u").slice(0, 8);
    if (isSuper) candidateIds.add(sanitizeDocId(`cat_${String(fallbackTitle).trim()}`, "cat"));
    candidateIds.add(sanitizeDocId(`cat_${uidPrefix}_${String(fallbackTitle).trim()}`, "cat"));
  }

  for (const cid of candidateIds) {
    try {
      await deleteDoc(doc(db, "catalog", cid));
    } catch (e) {
      console.warn(`Cloud delete attempt failed for ${cid}:`, e);
    }
  }
  if (isSuper) {
    await markSyncState({ catalogAuthoritative: true });
  }
}

export function observePublishedCatalog(onData, onError) {
  if (!auth.currentUser) return () => {};
  const q = query(collection(db, "catalog"), where("published", "==", true));
  return onSnapshot(
    q,
    (snapshot) => {
      const list = snapshot.docs.map((d) => ({ id: d.id, ...d.data() }));
      onData(list);
    },
    (err) => {
      if (onError) onError(err);
    }
  );
}

// ==========================================
// SCHOOL ACCOUNTS CLOUD SYNC (Admin -> Firestore -> App)
// ==========================================

export async function syncSchoolAccountsToCloud(accounts = [], { replaceAll = true } = {}) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) {
    throw new Error(`Hanya akun Admin (${ADMIN_EMAIL}) yang dapat menyinkronkan akun siswa/guru ke Cloud.`);
  }

  const prepared = [];
  const activeIds = new Set();

  for (const acc of (Array.isArray(accounts) ? accounts : [])) {
    if (!acc || typeof acc !== "object") continue;
    const nama = String(acc.nama || "").trim().slice(0, 120);
    const username = String(acc.username || nama).trim().slice(0, 120);
    const kelas = String(acc.kelas || "Kelas VII").trim().slice(0, 100);
    if (!nama || !username || !kelas) continue;

    const role = String(acc.role || "").toUpperCase() === "TEACHER" ? "TEACHER" : "STUDENT";
    const id = sanitizeDocId(acc.id || `${role.toLowerCase()}_${username}`, role.toLowerCase());
    activeIds.add(id);

    const rawPass = String(acc.password || (role === "TEACHER" ? "guru2026" : "2026")).trim();
    const passwordHash = acc.passwordHash && /^[a-f0-9]{64}$/i.test(String(acc.passwordHash)) && !acc.password
      ? String(acc.passwordHash)
      : await hashAccountPassword(username, rawPass);

    const payloadBase = stripUndefined({
      nama,
      username,
      kelas,
      role,
      subject: String(acc.subject || "").trim().slice(0, 120) || undefined,
      rekapUrl: String(acc.rekapUrl || "").trim().slice(0, 1000) || undefined,
      passwordHash,
      active: true,
      updatedAt: serverTimestamp()
    });
    prepared.push({ id, nama, payloadBase });
  }

  // Delete removed accounts FIRST so deleted accounts stay deleted even if accounts is empty
  if (replaceAll) {
    const existingSnap = await getDocs(collection(db, "school_accounts"));
    for (const d of existingSnap.docs) {
      if (!activeIds.has(d.id)) {
        await deleteDoc(doc(db, "school_accounts", d.id));
      }
    }
  }

  let synced = 0;
  for (const entry of prepared) {
    try {
      const ref = doc(db, "school_accounts", entry.id);
      const snap = await getDoc(ref);
      if (snap.exists()) {
        const existingData = snap.data() || {};
        if (existingData.ownerUid && existingData.createdAt) {
          await updateDoc(ref, entry.payloadBase);
        } else {
          await setDoc(ref, {
            ownerUid: user.uid,
            ...entry.payloadBase,
            createdAt: serverTimestamp()
          });
        }
      } else {
        await setDoc(ref, {
          ownerUid: user.uid,
          ...entry.payloadBase,
          createdAt: serverTimestamp()
        });
      }
      synced++;
    } catch (accErr) {
      console.warn(`Gagal menyinkronkan akun "${entry.nama}":`, accErr);
    }
  }

  await markSyncState({ accountsAuthoritative: true });
  return synced;
}

export async function deleteSchoolAccountFromCloud(accountId) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) throw new Error("Hanya Admin yang dapat menghapus akun sekolah di Cloud.");
  await deleteDoc(doc(db, "school_accounts", sanitizeDocId(accountId, "acc")));
  await markSyncState({ accountsAuthoritative: true });
}

export function observeActiveSchoolAccounts(onData, onError) {
  if (!auth.currentUser) return () => {};
  const q = query(collection(db, "school_accounts"), where("active", "==", true));
  return onSnapshot(
    q,
    (snapshot) => {
      const list = snapshot.docs.map((d) => ({ id: d.id, ...d.data() }));
      onData(list);
    },
    (err) => {
      if (onError) onError(err);
    }
  );
}

export async function fetchSchoolAccountsFromCloud() {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) throw new Error("Hanya Admin yang dapat mengakses daftar akun Cloud.");
  const snap = await getDocs(collection(db, "school_accounts"));
  return snap.docs.map((d) => ({ id: d.id, ...d.data() }));
}

// ==========================================
// LMS ASSIGNMENTS & SUBMISSIONS
// ==========================================

export function normalizeQuizQuestions(rawQuestions) {
  if (!Array.isArray(rawQuestions)) return [];
  return rawQuestions
    .slice(0, 50)
    .map((q) => {
      const question = String(q?.question || "").trim().slice(0, 500);
      const rawOpts = Array.isArray(q?.options) ? q.options : [];
      const options = [0, 1, 2, 3].map((idx) => String(rawOpts[idx] || "").trim().slice(0, 250));
      let correctIndex = parseInt(q?.correctIndex, 10);
      if (Number.isNaN(correctIndex) || correctIndex < 0 || correctIndex > 3) correctIndex = 0;
      return { question, options, correctIndex };
    })
    .filter((q) => q.question.length > 0 && q.options.every((opt) => opt.length > 0));
}

export async function saveLmsAssignment({
  id = null,
  title,
  subject,
  gradeClass,
  description,
  teacherName,
  assignmentType = "TASK",
  durationMinutes = 0,
  quizQuestions = [],
  attachmentUrl = "",
  youtubeUrl = "",
  dueDateText = "",
  syncState = null
}) {
  const user = auth.currentUser;
  const resolvedState = syncState || await fetchSyncStateOnce();
  if (!isPortalManager(user, resolvedState)) {
    throw new Error(`Hanya Guru Pengelola terdaftar atau Admin (${ADMIN_EMAIL}) yang dapat menerbitkan tugas LMS.`);
  }

  const cleanTitle = String(title || "").trim().slice(0, 200);
  const cleanSubject = String(subject || "").trim().slice(0, 100);
  const cleanGrade = String(gradeClass || "Semua Kelas").trim().slice(0, 60) || "Semua Kelas";
  const cleanDesc = String(description || "").trim().slice(0, 2500);
  const cleanTeacher = String(teacherName || user.displayName || "Guru MTs Al-Khairaat").trim().slice(0, 120) || "Guru";
  const safeType = String(assignmentType || "TASK").toUpperCase() === "QUIZ" ? "QUIZ" : "TASK";
  const safeDuration = Math.max(0, Math.min(180, parseInt(durationMinutes, 10) || 0));
  const normalizedQuestions = safeType === "QUIZ" ? normalizeQuizQuestions(quizQuestions) : [];

  if (!cleanTitle || !cleanSubject || !cleanDesc) {
    throw new Error("Judul tugas, mata pelajaran, dan deskripsi wajib diisi.");
  }
  if (safeType === "QUIZ" && normalizedQuestions.length === 0) {
    throw new Error("Kuis Interaktif minimal harus memiliki 1 soal lengkap (pertanyaan dan 4 pilihan A/B/C/D).");
  }

  const docId = id ? sanitizeDocId(id, "task") : `task_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`;
  const ref = doc(db, "lms_assignments", docId);
  const snap = await getDoc(ref);

  const payloadBase = stripUndefined({
    title: cleanTitle,
    subject: cleanSubject,
    gradeClass: cleanGrade,
    description: cleanDesc,
    assignmentType: safeType,
    durationMinutes: safeType === "QUIZ" ? safeDuration : undefined,
    quizQuestions: safeType === "QUIZ" ? normalizedQuestions : undefined,
    attachmentUrl: String(attachmentUrl || "").trim().slice(0, 1000) || undefined,
    youtubeUrl: String(youtubeUrl || "").trim().slice(0, 1000) || undefined,
    dueDateText: String(dueDateText || "").trim().slice(0, 80) || undefined,
    teacherName: cleanTeacher,
    published: true,
    updatedAt: serverTimestamp()
  });

  if (snap.exists()) {
    await updateDoc(ref, payloadBase);
  } else {
    await setDoc(ref, {
      userId: user.uid,
      ...payloadBase,
      createdAt: serverTimestamp()
    });
  }
  return docId;
}

export async function deleteLmsAssignment(assignmentId, syncState = null) {
  const user = auth.currentUser;
  const resolvedState = syncState || await fetchSyncStateOnce();
  if (!isPortalManager(user, resolvedState)) throw new Error("Hanya Guru Pengelola atau Admin yang dapat menghapus tugas LMS.");
  await deleteDoc(doc(db, "lms_assignments", sanitizeDocId(assignmentId, "task")));
}

export function observePublishedAssignments(onData, onError) {
  if (!auth.currentUser) return () => {};
  const q = query(collection(db, "lms_assignments"), where("published", "==", true));
  return onSnapshot(
    q,
    (snapshot) => {
      const list = snapshot.docs
        .map((d) => ({ id: d.id, ...d.data() }))
        .sort((a, b) => (b.createdAt?.seconds || 0) - (a.createdAt?.seconds || 0));
      onData(list);
    },
    (err) => {
      if (onError) onError(err);
    }
  );
}

export function observePortalAssignments(onData, onError, syncState = null) {
  const user = auth.currentUser;
  if (!user) return () => {};
  if (isVerifiedAdmin(user)) {
    return observePublishedAssignments(onData, onError);
  }
  if (!isVerifiedTeacher(user, syncState)) return () => {};
  const q = query(collection(db, "lms_assignments"), where("userId", "==", user.uid));
  return onSnapshot(
    q,
    (snapshot) => {
      const list = snapshot.docs
        .map((d) => ({ id: d.id, ...d.data() }))
        .sort((a, b) => (b.createdAt?.seconds || 0) - (a.createdAt?.seconds || 0));
      onData(list);
    },
    (err) => {
      if (onError) onError(err);
    }
  );
}

export function observeMySubmissions(onData, onError) {
  const user = auth.currentUser;
  if (!user) return () => {};
  const q = query(collection(db, "lms_submissions"), where("userId", "==", user.uid));
  return onSnapshot(
    q,
    (snapshot) => {
      const list = snapshot.docs
        .map((d) => ({ id: d.id, ...d.data() }))
        .sort((a, b) => (b.updatedAt?.seconds || b.createdAt?.seconds || 0) - (a.updatedAt?.seconds || a.createdAt?.seconds || 0));
      onData(list);
    },
    (err) => {
      if (onError) onError(err);
    }
  );
}

export function observeAllSubmissionsForAdmin(onData, onError, syncState = null) {
  const user = auth.currentUser;
  if (!user) return () => {};
  if (isVerifiedAdmin(user)) {
    return onSnapshot(
      collection(db, "lms_submissions"),
      (snapshot) => {
        const list = snapshot.docs
          .map((d) => ({ id: d.id, ...d.data() }))
          .sort((a, b) => (b.updatedAt?.seconds || b.createdAt?.seconds || 0) - (a.updatedAt?.seconds || a.createdAt?.seconds || 0));
        onData(list);
      },
      (err) => {
        if (onError) onError(err);
      }
    );
  }
  if (!isVerifiedTeacher(user, syncState)) return () => {};
  const q = query(collection(db, "lms_submissions"), where("teacherUid", "==", user.uid));
  return onSnapshot(
    q,
    (snapshot) => {
      const list = snapshot.docs
        .map((d) => ({ id: d.id, ...d.data() }))
        .sort((a, b) => (b.updatedAt?.seconds || b.createdAt?.seconds || 0) - (a.updatedAt?.seconds || a.createdAt?.seconds || 0));
      onData(list);
    },
    (err) => {
      if (onError) onError(err);
    }
  );
}

export async function fetchSubmissionsForPortalExcel(syncState = null) {
  const user = auth.currentUser;
  if (!user) {
    throw new Error("Silakan hubungkan akun Google Guru Anda di tab Cloud LMS terlebih dahulu untuk mengunduh rekap nilai.");
  }
  if (isVerifiedAdmin(user)) {
    const snap = await getDocs(collection(db, "lms_submissions"));
    return snap.docs
      .map((d) => ({ id: d.id, ...d.data() }))
      .sort((a, b) => (b.updatedAt?.seconds || b.createdAt?.seconds || 0) - (a.updatedAt?.seconds || a.createdAt?.seconds || 0));
  }
  if (!isVerifiedTeacher(user, syncState)) {
    throw new Error(`Akun Google (${user.email || "-"}) belum terdaftar sebagai Guru Pengelola Multi-Guru.`);
  }
  const snap = await getDocs(query(collection(db, "lms_submissions"), where("teacherUid", "==", user.uid)));
  return snap.docs
    .map((d) => ({ id: d.id, ...d.data() }))
    .sort((a, b) => (b.updatedAt?.seconds || b.createdAt?.seconds || 0) - (a.updatedAt?.seconds || a.createdAt?.seconds || 0));
}

export async function submitStudentAssignment({
  assignmentId,
  teacherUid = "",
  assignmentTitle,
  studentName,
  gradeClass,
  submissionType = "FILE",
  attachmentUrl,
  note = ""
}) {
  const user = auth.currentUser;
  if (!user) throw new Error("Silakan masuk dengan Google terlebih dahulu.");

  const cleanAssignmentId = sanitizeDocId(assignmentId, "task");
  const cleanTeacherUid = String(teacherUid || "").trim().slice(0, 128) || undefined;
  const cleanUrl = String(attachmentUrl || "").trim().slice(0, 2000);
  if (!cleanUrl) throw new Error("Tautan file/foto/YouTube jawaban wajib diisi.");

  const validTypes = ["FILE", "IMAGE", "YOUTUBE", "LINK"];
  const safeType = validTypes.includes(submissionType) ? submissionType : "LINK";
  const cleanNote = String(note || "").trim().slice(0, 2000) || undefined;
  const cleanStudentName = String(studentName || user.displayName || "Siswa").trim();
  const studentSlug = sanitizeDocId(cleanStudentName, "std").slice(0, 40);
  const subId = sanitizeDocId(`${user.uid}_${studentSlug}_${cleanAssignmentId}`, "sub").slice(0, 128);
  const ref = doc(db, "lms_submissions", subId);
  const snap = await getDoc(ref);

  if (snap.exists()) {
    const existing = snap.data();
    if (existing.status === "GRADED") {
      throw new Error("Tugas ini sudah dinilai oleh guru dan tidak dapat diubah lagi.");
    }
    await updateDoc(ref, stripUndefined({
      studentName: cleanStudentName.slice(0, 120),
      gradeClass: String(gradeClass || "Kelas VII").trim().slice(0, 60),
      submissionType: safeType,
      attachmentUrl: cleanUrl,
      note: cleanNote,
      updatedAt: serverTimestamp()
    }));
  } else {
    await setDoc(ref, stripUndefined({
      userId: user.uid,
      assignmentId: cleanAssignmentId,
      teacherUid: cleanTeacherUid,
      assignmentTitle: String(assignmentTitle || "Tugas LMS").trim().slice(0, 200),
      studentName: cleanStudentName.slice(0, 120),
      gradeClass: String(gradeClass || "Kelas VII").trim().slice(0, 60),
      submissionType: safeType,
      attachmentUrl: cleanUrl,
      note: cleanNote,
      status: "SUBMITTED",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    }));
  }
  return subId;
}

export async function submitStudentQuizAttempt({
  assignment,
  studentName,
  gradeClass,
  selectedIndices = []
}) {
  const user = auth.currentUser;
  if (!user) throw new Error("Silakan masuk dengan Google terlebih dahulu.");
  if (!assignment || !assignment.id) throw new Error("Data kuis tidak valid.");

  const questions = normalizeQuizQuestions(assignment.quizQuestions);
  if (questions.length === 0) {
    throw new Error("Soal kuis tidak ditemukan.");
  }

  const cleanAssignmentId = sanitizeDocId(assignment.id, "task");
  const cleanTeacherUid = String(assignment.userId || "").trim().slice(0, 128) || undefined;
  const cleanStudentName = String(studentName || user.displayName || "Siswa").trim();
  const studentSlug = sanitizeDocId(cleanStudentName, "std").slice(0, 40);
  const subId = sanitizeDocId(`${user.uid}_${studentSlug}_${cleanAssignmentId}`, "sub").slice(0, 128);
  const ref = doc(db, "lms_submissions", subId);
  const snap = await getDoc(ref);

  if (snap.exists()) {
    const existing = snap.data();
    if (existing.status === "GRADED") {
      throw new Error("Kuis ini sudah Anda kerjakan dan nilainya sudah tersimpan.");
    }
  }

  const letters = ["A", "B", "C", "D"];
  let correctCount = 0;
  const summaryParts = questions.map((q, idx) => {
    const chosen = typeof selectedIndices[idx] === "number" ? selectedIndices[idx] : -1;
    const isCorrect = chosen === q.correctIndex;
    if (isCorrect) correctCount++;
    const chosenLetter = chosen >= 0 && chosen <= 3 ? letters[chosen] : "-";
    return `${idx + 1}:${chosenLetter}(${isCorrect ? "✓" : "✗"})`;
  });

  const total = questions.length;
  const score = Math.round((correctCount / total) * 100);
  const feedback = `Skor Otomatis Kuis: ${correctCount}/${total} benar`;
  const note = summaryParts.join(", ").slice(0, 2000);

  await setDoc(ref, stripUndefined({
    userId: user.uid,
    assignmentId: cleanAssignmentId,
    teacherUid: cleanTeacherUid,
    assignmentTitle: String(assignment.title || "Kuis Interaktif").trim().slice(0, 200),
    studentName: cleanStudentName.slice(0, 120),
    gradeClass: String(gradeClass || "Kelas VII").trim().slice(0, 60),
    submissionType: "QUIZ",
    attachmentUrl: `quiz://selesai/${cleanAssignmentId}`,
    note,
    status: "GRADED",
    score,
    feedback,
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp()
  }));

  return { subId, score, correctCount, total, note, feedback };
}

export async function gradeLmsSubmission(submissionId, score, feedback = "", syncState = null) {
  const user = auth.currentUser;
  const resolvedState = syncState || await fetchSyncStateOnce();
  if (!isPortalManager(user, resolvedState)) throw new Error("Hanya Guru Pengelola atau Admin yang dapat menilai tugas.");
  const numScore = Math.max(0, Math.min(100, parseInt(score, 10)));
  if (Number.isNaN(numScore)) throw new Error("Nilai harus angka 0 - 100.");
  const ref = doc(db, "lms_submissions", sanitizeDocId(submissionId, "sub"));
  await updateDoc(ref, stripUndefined({
    status: "GRADED",
    score: numScore,
    feedback: String(feedback || "").trim().slice(0, 1000) || undefined,
    updatedAt: serverTimestamp()
  }));
}

// ==========================================
// CLASS SHARED ACCOUNTS MANAGEMENT (Admin)
// ==========================================

export async function saveClassAccountToCloud({ id, gradeClass, email, password, notes }) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) throw new Error("Hanya Admin yang dapat mengelola akun bersama kelas.");
  const cleanId = sanitizeDocId(id || `cls_${gradeClass}`, "cls");
  const ref = doc(db, "class_accounts", cleanId);
  await setDoc(ref, stripUndefined({
    gradeClass: String(gradeClass || "Kelas VII").trim().slice(0, 60),
    email: String(email || "").trim().slice(0, 150),
    password: String(password || "").trim().slice(0, 100),
    notes: String(notes || "").trim().slice(0, 500) || undefined,
    updatedAt: serverTimestamp()
  }), { merge: true });
  return cleanId;
}

export async function deleteClassAccountFromCloud(accountId) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) throw new Error("Hanya Admin yang dapat menghapus akun kelas.");
  await deleteDoc(doc(db, "class_accounts", sanitizeDocId(accountId, "cls")));
}

export function observeClassAccounts(onData, onError) {
  return onSnapshot(
    collection(db, "class_accounts"),
    (snapshot) => {
      const list = snapshot.docs.map(d => ({ id: d.id, ...d.data() }));
      onData(list);
    },
    (err) => {
      if (onError) onError(err);
    }
  );
}
