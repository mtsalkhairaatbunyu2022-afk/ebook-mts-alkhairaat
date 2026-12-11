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
export const ADMIN_EMAIL = "mtsalkhairaatbunyu2022@gmail.com";

const app = initializeApp(FIREBASE_CONFIG);
export const auth = getAuth(app);
export const db = getFirestore(app, FIRESTORE_DATABASE_ID);

setPersistence(auth, browserLocalPersistence).catch((err) => {
  console.warn("Gagal menyetel persistence auth:", err);
});

export function isVerifiedAdmin(user) {
  return Boolean(
    user &&
    user.emailVerified === true &&
    String(user.email || "").toLowerCase() === ADMIN_EMAIL
  );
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

export async function signInGoogle() {
  const provider = new GoogleAuthProvider();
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

export async function markSyncState({ catalogAuthoritative, accountsAuthoritative } = {}) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) return;
  const payload = { updatedAt: serverTimestamp() };
  if (typeof catalogAuthoritative === "boolean") payload.catalogAuthoritative = catalogAuthoritative;
  if (typeof accountsAuthoritative === "boolean") payload.accountsAuthoritative = accountsAuthoritative;
  await setDoc(doc(db, "app_config", "sync_state"), payload, { merge: true });
}

export function observeSyncState(onData, onError) {
  if (!auth.currentUser) return () => {};
  return onSnapshot(
    doc(db, "app_config", "sync_state"),
    (snap) => {
      onData(snap.exists() ? snap.data() : { catalogAuthoritative: false, accountsAuthoritative: false });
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
    : { catalogAuthoritative: false, accountsAuthoritative: false };
  const items = catalogSnap.docs.map((d) => ({ id: d.id, ...d.data() }));
  return { syncState, items };
}

export async function fetchCloudAdminSnapshot() {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) {
    throw new Error(`Hanya akun Admin (${ADMIN_EMAIL}) yang dapat memuat snapshot Cloud.`);
  }
  const [stateSnap, catalogSnap, accountsSnap] = await Promise.all([
    getDoc(doc(db, "app_config", "sync_state")),
    getDocs(collection(db, "catalog")),
    getDocs(collection(db, "school_accounts"))
  ]);
  const syncState = stateSnap.exists()
    ? stateSnap.data()
    : { catalogAuthoritative: false, accountsAuthoritative: false };
  const catalogItems = catalogSnap.docs.map((d) => ({ id: d.id, ...d.data() }));
  const schoolAccounts = accountsSnap.docs.map((d) => ({ id: d.id, ...d.data() }));
  return { syncState, catalogItems, schoolAccounts };
}

export async function syncCatalogBatchToCloud(items = [], { replaceAll = true } = {}) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) {
    throw new Error(`Hanya akun Admin (${ADMIN_EMAIL}) yang dapat menyinkronkan katalog ke Cloud.`);
  }

  const prepared = [];
  const activeIds = new Set();

  for (const item of (Array.isArray(items) ? items : [])) {
    if (!item || typeof item !== "object") continue;
    const title = String(item.title || "").trim().slice(0, 200);
    const fileUrl = String(item.fileUrl || "").trim().slice(0, 1000);
    if (!title || !fileUrl) continue;

    const id = sanitizeDocId(item.id || `cat_${title}`, "cat");
    activeIds.add(id);
    const parsedPages = parseInt(item.pageCount, 10);
    const safePages = Number.isFinite(parsedPages) && parsedPages >= 0 && parsedPages <= 5000 ? parsedPages : undefined;

    const payloadBase = stripUndefined({
      title,
      author: String(item.author || "MTs Al-Khairaat Bunyu").trim().slice(0, 120) || undefined,
      subject: String(item.subject || "Mata Pelajaran").trim().slice(0, 100) || "Mata Pelajaran",
      gradeClass: String(item.gradeClass || "Kelas VII").trim().slice(0, 60) || "Kelas VII",
      teacherOwner: String(item.teacherOwner || "Guru Sekolah").trim().slice(0, 120) || undefined,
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

  // Delete removed docs FIRST so deleted books are always purged immediately even if items is empty or another item fails
  if (replaceAll) {
    const existingSnap = await getDocs(collection(db, "catalog"));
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
      const ref = doc(db, "catalog", entry.id);
      const snap = await getDoc(ref);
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

  await markSyncState({ catalogAuthoritative: true });
  if (failedTitles.length > 0 && synced === 0 && prepared.length > 0) {
    throw new Error(`Sebagian materi gagal tersimpan ke Cloud: ${failedTitles.slice(0, 2).join(", ")}`);
  }
  return synced;
}

export async function deleteCatalogItemFromCloud(itemId, fallbackTitle = "") {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) throw new Error("Hanya Admin yang dapat menghapus item katalog Cloud.");

  const candidateIds = new Set();
  if (itemId) {
    candidateIds.add(sanitizeDocId(itemId, "cat"));
    const raw = String(itemId).trim();
    if (/^[a-zA-Z0-9_-]{1,128}$/.test(raw)) candidateIds.add(raw);
  }
  if (fallbackTitle) {
    candidateIds.add(sanitizeDocId(`cat_${String(fallbackTitle).trim()}`, "cat"));
  }

  for (const cid of candidateIds) {
    try {
      await deleteDoc(doc(db, "catalog", cid));
    } catch (e) {
      console.warn(`Cloud delete attempt failed for ${cid}:`, e);
    }
  }
  await markSyncState({ catalogAuthoritative: true });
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

export async function saveLmsAssignment({
  id = null,
  title,
  subject,
  gradeClass,
  description,
  teacherName,
  attachmentUrl = "",
  youtubeUrl = "",
  dueDateText = ""
}) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) {
    throw new Error(`Hanya akun Admin (${ADMIN_EMAIL}) yang dapat menerbitkan tugas LMS.`);
  }

  const cleanTitle = String(title || "").trim().slice(0, 200);
  const cleanSubject = String(subject || "").trim().slice(0, 100);
  const cleanGrade = String(gradeClass || "Semua Kelas").trim().slice(0, 60) || "Semua Kelas";
  const cleanDesc = String(description || "").trim().slice(0, 2500);
  const cleanTeacher = String(teacherName || "Guru MTs Al-Khairaat").trim().slice(0, 120) || "Guru";

  if (!cleanTitle || !cleanSubject || !cleanDesc) {
    throw new Error("Judul tugas, mata pelajaran, dan deskripsi wajib diisi.");
  }

  const docId = id ? sanitizeDocId(id, "task") : `task_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`;
  const ref = doc(db, "lms_assignments", docId);
  const snap = await getDoc(ref);

  const payloadBase = stripUndefined({
    title: cleanTitle,
    subject: cleanSubject,
    gradeClass: cleanGrade,
    description: cleanDesc,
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

export async function deleteLmsAssignment(assignmentId) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) throw new Error("Hanya Admin yang dapat menghapus tugas LMS.");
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

export function observeAllSubmissionsForAdmin(onData, onError) {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) return () => {};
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

export async function submitStudentAssignment({
  assignmentId,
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

export async function gradeLmsSubmission(submissionId, score, feedback = "") {
  const user = auth.currentUser;
  if (!isVerifiedAdmin(user)) throw new Error("Hanya Admin yang dapat menilai tugas.");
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
