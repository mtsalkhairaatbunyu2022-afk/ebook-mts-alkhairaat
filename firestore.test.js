const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_student_1";
const BOB_UID = "bob_student_2";
const ADMIN_UID = "admin_mts_1";
const ADMIN_EMAIL = "edutek2026@gmail.com";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function adminCtx() {
  return testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  });
}

function spoofedAdminCtx() {
  return testEnv.authenticatedContext("spoof_uid", {
    email: ADMIN_EMAIL,
    email_verified: false,
  });
}

test("Unauthenticated users cannot read or write any collection", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  await assertFails(db.collection("catalog").where("published", "==", true).get());
  await assertFails(db.collection("lms_assignments").where("published", "==", true).get());
  await assertFails(db.collection("users").doc(ALICE_UID).get());
  await assertFails(db.collection("school_accounts").get());
});

test("Email spoofing test: unverified admin email is rejected", async () => {
  const db = spoofedAdminCtx().firestore();
  const now = new Date(Date.now() - 2000);
  await assertFails(
    db.collection("catalog").doc("book_spoof").set({
      userId: "spoof_uid",
      title: "Fake Book",
      subject: "IPA",
      gradeClass: "Kelas VII",
      fileUrl: "https://example.com/book.pdf",
      category: "Buku",
      published: true,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("User profile and private study notes: strict owner isolation & shadow update denial", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Create valid student profile
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Ahmad",
      role: "STUDENT",
      gradeClass: "Kelas VII",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Privilege escalation blocked: student cannot create ADMIN profile
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      role: "ADMIN",
      gradeClass: "Kelas VII",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Cross-user profile read denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());

  // Student cannot elevate own role on update
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      role: "ADMIN",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // User notes subcollection create, list (unfiltered subcollection), update, cross-user denial
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").set({
      userId: ALICE_UID,
      bookId: "book_1",
      bookTitle: "Bahasa Arab VII",
      pageNumber: 12,
      noteContent: "Kosakata Bab 1",
      gradeClass: "Kelas VII",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("notes").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("notes").get());

  // Shadow update with extra ghost key fails
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").update({
      noteContent: "Updated",
      isVerified: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_future").set({
      userId: ALICE_UID,
      bookId: "book_1",
      bookTitle: "Future Note",
      pageNumber: 1,
      noteContent: "Tampered",
      gradeClass: "Kelas VII",
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Catalog & School Accounts: verified admin writes; students read published catalog only", async () => {
  const adminDb = adminCtx().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 3000);

  await assertSucceeds(
    adminDb.collection("catalog").doc("book_ipa_7").set({
      userId: ADMIN_UID,
      title: "IPA Terpadu VII",
      author: "MTs Al-Khairaat",
      subject: "IPA",
      gradeClass: "Kelas VII",
      fileUrl: "https://drive.google.com/file/d/abc/preview",
      category: "Buku",
      description: "Buku IPA resmi",
      published: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Draft item (published: false)
  await assertSucceeds(
    adminDb.collection("catalog").doc("book_draft").set({
      userId: ADMIN_UID,
      title: "Draft Modul",
      subject: "IPA",
      gradeClass: "Kelas VII",
      fileUrl: "https://example.com/draft.pdf",
      category: "Modul",
      published: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Student filtered query for published catalog succeeds; unfiltered query fails
  await assertSucceeds(aliceDb.collection("catalog").where("published", "==", true).get());
  await assertFails(aliceDb.collection("catalog").get());
  await assertFails(aliceDb.collection("catalog").doc("book_draft").get());

  // School accounts: admin creates active roster with passwordHash; signed-in students read active only (never unfiltered), never write
  await assertSucceeds(
    adminDb.collection("school_accounts").doc("stu_1").set({
      ownerUid: ADMIN_UID,
      nama: "Ahmad",
      username: "ahmad",
      kelas: "Kelas VII",
      role: "STUDENT",
      passwordHash: "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2",
      active: true,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("app_config").doc("sync_state").set({
      catalogAuthoritative: true,
      accountsAuthoritative: true,
      lockSharedAccountsOnly: true,
      allowedSharedEmails: ["kelas7.mtsalkhairaat@gmail.com", "kelas8.mtsalkhairaat@gmail.com"],
      sharedEmailGrades: {
        "kelas7.mtsalkhairaat@gmail.com": "Kelas VII",
        "kelas8.mtsalkhairaat@gmail.com": "Kelas VIII"
      },
      updatedAt: now,
    })
  );
  await assertSucceeds(adminDb.collection("school_accounts").get());
  await assertSucceeds(aliceDb.collection("school_accounts").where("active", "==", true).get());
  await assertFails(aliceDb.collection("school_accounts").get());
  await assertSucceeds(aliceDb.collection("app_config").doc("sync_state").get());
  await assertFails(
    aliceDb.collection("app_config").doc("sync_state").set({
      catalogAuthoritative: false,
      lockSharedAccountsOnly: false,
      updatedAt: now,
    })
  );
});

test("LMS Assignments & Submissions: parent gate, student upload, grading & terminal locking", async () => {
  const adminDb = adminCtx().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 5000);

  // Admin creates assignment
  await assertSucceeds(
    adminDb.collection("lms_assignments").doc("tgs_1").set({
      userId: ADMIN_UID,
      title: "Tugas Praktik Informatika",
      subject: "Informatika",
      gradeClass: "Kelas VII",
      description: "Buat ringkasan materi dan lampirkan link YouTube/file",
      youtubeUrl: "https://youtu.be/dQw4w9WgXcQ",
      dueDateText: "15 Des 2026",
      teacherName: "Ustadz Darmansyah",
      published: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Student lists published assignments
  await assertSucceeds(aliceDb.collection("lms_assignments").where("published", "==", true).get());

  // Submission for non-existent assignment rejected (parent gate)
  await assertFails(
    aliceDb.collection("lms_submissions").doc("sub_invalid").set({
      userId: ALICE_UID,
      assignmentId: "missing_assignment",
      assignmentTitle: "Missing",
      studentName: "Ahmad",
      gradeClass: "Kelas VII",
      submissionType: "YOUTUBE",
      attachmentUrl: "https://youtu.be/abc",
      status: "SUBMITTED",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Student cannot self-grade on create
  await assertFails(
    aliceDb.collection("lms_submissions").doc("sub_cheat").set({
      userId: ALICE_UID,
      assignmentId: "tgs_1",
      assignmentTitle: "Tugas Praktik Informatika",
      studentName: "Ahmad",
      gradeClass: "Kelas VII",
      submissionType: "FILE",
      attachmentUrl: "https://drive.google.com/file/d/xyz",
      status: "GRADED",
      score: 100,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Valid submission succeeds
  await assertSucceeds(
    aliceDb.collection("lms_submissions").doc("sub_1").set({
      userId: ALICE_UID,
      assignmentId: "tgs_1",
      assignmentTitle: "Tugas Praktik Informatika",
      studentName: "Ahmad",
      gradeClass: "Kelas VII",
      submissionType: "IMAGE",
      attachmentUrl: "https://drive.google.com/file/d/foto123/view",
      note: "Sudah dikerjakan halaman 12",
      status: "SUBMITTED",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Student queries own submissions
  await assertSucceeds(aliceDb.collection("lms_submissions").where("userId", "==", ALICE_UID).get());
  // Bob cannot read Alice's submission
  await assertFails(bobDb.collection("lms_submissions").doc("sub_1").get());

  // Student can update attachment while status == SUBMITTED
  await assertSucceeds(
    aliceDb.collection("lms_submissions").doc("sub_1").update({
      submissionType: "YOUTUBE",
      attachmentUrl: "https://youtu.be/video123",
      note: "Updated with YouTube demo",
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Admin grades submission -> status becomes GRADED
  await assertSucceeds(
    adminDb.collection("lms_submissions").doc("sub_1").update({
      status: "GRADED",
      score: 95,
      feedback: "Bagus sekali, rapi dan lengkap!",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Terminal locking: once GRADED, student cannot edit or delete submission
  await assertFails(
    aliceDb.collection("lms_submissions").doc("sub_1").update({
      attachmentUrl: "https://youtu.be/tampered",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(aliceDb.collection("lms_submissions").doc("sub_1").delete());
});

test("Class shared accounts: admin can write and read; non-admin users are denied", async () => {
  const adminDb = adminCtx().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    adminDb.collection("class_accounts").doc("cls_7").set({
      gradeClass: "Kelas VII",
      email: "kelas7.mtsalkhairaat@gmail.com",
      password: "MtsAlkhairaat2026",
      notes: "Akun bersama kelas 7",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(adminDb.collection("class_accounts").doc("cls_7").get());
  await assertSucceeds(adminDb.collection("class_accounts").get());
  await assertFails(aliceDb.collection("class_accounts").doc("cls_7").get());
  await assertFails(aliceDb.collection("class_accounts").get());

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(
    bobDb.collection("class_accounts").doc("cls_7").set({
      gradeClass: "Kelas VII",
      email: "tampered@gmail.com",
      password: "hack",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Multi-Teacher isolation: teachers manage only their own catalog, tasks, and submissions", async () => {
  const adminDb = adminCtx().firestore();
  const teacherAUid = "teacher_a_uid";
  const teacherBUid = "teacher_b_uid";
  const teacherAEmail = "guru.a@gmail.com";
  const teacherBEmail = "guru.b@gmail.com";
  const teacherADb = testEnv.authenticatedContext(teacherAUid, { email: teacherAEmail, email_verified: true }).firestore();
  const teacherBDb = testEnv.authenticatedContext(teacherBUid, { email: teacherBEmail, email_verified: true }).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 4000);

  // Admin registers Teacher A and Teacher B in app_config/sync_state
  await assertSucceeds(
    adminDb.collection("app_config").doc("sync_state").set({
      catalogAuthoritative: true,
      accountsAuthoritative: true,
      lockSharedAccountsOnly: true,
      allowedSharedEmails: ["kelas7.mtsalkhairaat@gmail.com"],
      allowedTeacherEmails: [teacherAEmail, teacherBEmail],
      teacherProfiles: {
        [teacherAEmail]: "Guru A — Matematika",
        [teacherBEmail]: "Guru B — IPA"
      },
      updatedAt: now,
    })
  );

  // Teachers cannot modify app_config, school_accounts, or read class_accounts
  await assertFails(
    teacherADb.collection("app_config").doc("sync_state").set({
      allowedTeacherEmails: ["hacker@gmail.com"],
      updatedAt: now,
    })
  );
  await assertFails(teacherADb.collection("class_accounts").get());
  await assertFails(
    teacherADb.collection("school_accounts").doc("stu_tamper").set({
      ownerUid: teacherAUid,
      nama: "Tamper",
      username: "tamper",
      kelas: "Kelas VII",
      role: "STUDENT",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Teacher A creates own book & task; Teacher B cannot edit or delete Teacher A's items
  await assertSucceeds(
    teacherADb.collection("catalog").doc("book_teacher_a").set({
      userId: teacherAUid,
      title: "Matematika Kelas VII",
      subject: "Matematika",
      gradeClass: "Kelas VII",
      teacherOwner: "Guru A",
      fileUrl: "https://example.com/mtk.pdf",
      category: "Buku",
      published: true,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    teacherBDb.collection("catalog").doc("book_teacher_a").update({
      title: "Dibajak Guru B",
      updatedAt: new Date(Date.now() - 2000),
    })
  );
  await assertFails(teacherBDb.collection("catalog").doc("book_teacher_a").delete());

  // Scoped list for Teacher A's own catalog & tasks succeeds
  await assertSucceeds(teacherADb.collection("catalog").where("userId", "==", teacherAUid).get());

  await assertSucceeds(
    teacherADb.collection("lms_assignments").doc("tgs_a").set({
      userId: teacherAUid,
      title: "Tugas Aljabar",
      subject: "Matematika",
      gradeClass: "Kelas VII",
      description: "Kerjakan soal 1-5",
      teacherName: "Guru A",
      published: true,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(teacherBDb.collection("lms_assignments").doc("tgs_a").delete());

  // Student submits to Teacher A's assignment with teacherUid == teacherAUid
  await assertSucceeds(
    aliceDb.collection("lms_submissions").doc("sub_a1").set({
      userId: ALICE_UID,
      assignmentId: "tgs_a",
      teacherUid: teacherAUid,
      assignmentTitle: "Tugas Aljabar",
      studentName: "Ahmad",
      gradeClass: "Kelas VII",
      submissionType: "FILE",
      attachmentUrl: "https://drive.google.com/file/d/a1",
      status: "SUBMITTED",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Teacher A lists & grades own submissions; Teacher B is denied
  await assertSucceeds(teacherADb.collection("lms_submissions").where("teacherUid", "==", teacherAUid).get());
  await assertFails(teacherBDb.collection("lms_submissions").where("teacherUid", "==", teacherAUid).get());
  await assertFails(teacherBDb.collection("lms_submissions").doc("sub_a1").get());
  await assertFails(
    teacherBDb.collection("lms_submissions").doc("sub_a1").update({
      status: "GRADED",
      score: 10,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertSucceeds(
    teacherADb.collection("lms_submissions").doc("sub_a1").update({
      status: "GRADED",
      score: 92,
      feedback: "Mantap",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Interactive Quiz: teacher creates quiz, student auto-grades on QUIZ only, cannot spoof on TASK", async () => {
  const adminDb = adminCtx().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 5000);

  // Regular TASK assignment
  await assertSucceeds(
    adminDb.collection("lms_assignments").doc("task_reg").set({
      userId: ADMIN_UID,
      title: "Tugas Biasa",
      subject: "IPA",
      gradeClass: "Kelas VII",
      description: "Kumpulkan foto catatan",
      assignmentType: "TASK",
      teacherName: "Ustadz",
      published: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // QUIZ without quizQuestions must fail
  await assertFails(
    adminDb.collection("lms_assignments").doc("quiz_empty").set({
      userId: ADMIN_UID,
      title: "Kuis Kosong",
      subject: "IPA",
      gradeClass: "Kelas VII",
      description: "Kuis tanpa soal",
      assignmentType: "QUIZ",
      durationMinutes: 15,
      teacherName: "Ustadz",
      published: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Valid QUIZ with questions succeeds
  await assertSucceeds(
    adminDb.collection("lms_assignments").doc("quiz_1").set({
      userId: ADMIN_UID,
      title: "Kuis Bab 1",
      subject: "Fikih",
      gradeClass: "Kelas VII",
      description: "Pilih jawaban paling tepat",
      assignmentType: "QUIZ",
      durationMinutes: 20,
      quizQuestions: [
        {
          question: "Rukun Islam pertama adalah...",
          options: ["Syahadat", "Sholat", "Puasa", "Zakat"],
          correctIndex: 0,
        },
        {
          question: "Jumlah rakaat sholat Maghrib adalah...",
          options: ["2", "3", "4", "5"],
          correctIndex: 1,
        },
      ],
      teacherName: "Ustadz",
      published: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Student CANNOT submit QUIZ payload against regular TASK assignment
  await assertFails(
    aliceDb.collection("lms_submissions").doc("sub_spoof_quiz").set({
      userId: ALICE_UID,
      assignmentId: "task_reg",
      teacherUid: ADMIN_UID,
      assignmentTitle: "Tugas Biasa",
      studentName: "Ahmad",
      gradeClass: "Kelas VII",
      submissionType: "QUIZ",
      attachmentUrl: "quiz://selesai/task_reg",
      status: "GRADED",
      score: 100,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Valid auto-graded QUIZ submission succeeds
  await assertSucceeds(
    aliceDb.collection("lms_submissions").doc("sub_quiz_1").set({
      userId: ALICE_UID,
      assignmentId: "quiz_1",
      teacherUid: ADMIN_UID,
      assignmentTitle: "Kuis Bab 1",
      studentName: "Ahmad",
      gradeClass: "Kelas VII",
      submissionType: "QUIZ",
      attachmentUrl: "quiz://selesai/quiz_1",
      note: "1:A(Benar), 2:B(Benar)",
      status: "GRADED",
      score: 100,
      feedback: "Skor Otomatis Kuis: 2/2 benar",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Student cannot edit or delete graded quiz submission
  await assertFails(
    aliceDb.collection("lms_submissions").doc("sub_quiz_1").update({
      score: 50,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(aliceDb.collection("lms_submissions").doc("sub_quiz_1").delete());
});

test("Shared Google teacher account (mtsalkhairaatbunyu2022@gmail.com) & access_sessions monitoring/revocation", async () => {
  const adminDb = adminCtx().firestore();
  const sharedTeacherUid = "shared_teacher_uid";
  const sharedEmail = "mtsalkhairaatbunyu2022@gmail.com";
  const sharedDb = testEnv.authenticatedContext(sharedTeacherUid, { email: sharedEmail, email_verified: true }).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "kelas7.mtsalkhairaat@gmail.com", email_verified: true }).firestore();
  const now = new Date(Date.now() - 5000);

  // Shared teacher creates catalog item and assignment with teacherUsername tag (must be in allowedTeacherEmails)
  await adminDb.collection("app_config").doc("sync_state").set({
    allowedTeacherEmails: [sharedEmail],
    updatedAt: now
  }, { merge: true });

  await assertSucceeds(
    sharedDb.collection("catalog").doc("cat_guru_a_ipa").set({
      userId: sharedTeacherUid,
      title: "IPA Terpadu Guru A",
      subject: "IPA",
      gradeClass: "Kelas VII",
      teacherOwner: "Ust. Ahmad",
      teacherUsername: "ahmad_fauzi",
      fileUrl: "https://example.com/ipa.pdf",
      category: "Buku",
      published: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    sharedDb.collection("lms_assignments").doc("tgs_guru_a").set({
      userId: sharedTeacherUid,
      title: "Tugas IPA Bab 1",
      subject: "IPA",
      gradeClass: "Kelas VII",
      description: "Kerjakan latihan halaman 5",
      teacherName: "Ust. Ahmad",
      teacherUsername: "ahmad_fauzi",
      published: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Student submits with teacherUsername carried from assignment
  await assertSucceeds(
    aliceDb.collection("lms_submissions").doc("sub_guru_a").set({
      userId: ALICE_UID,
      assignmentId: "tgs_guru_a",
      teacherUid: sharedTeacherUid,
      teacherUsername: "ahmad_fauzi",
      assignmentTitle: "Tugas IPA Bab 1",
      studentName: "Ahmad",
      gradeClass: "Kelas VII",
      submissionType: "LINK",
      attachmentUrl: "https://example.com/jawaban",
      status: "SUBMITTED",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Access sessions: signed-in user creates ACTIVE session; cannot list all sessions; Admin lists & revokes
  await assertSucceeds(
    sharedDb.collection("access_sessions").doc("sess_shared_dev1").set({
      userId: sharedTeacherUid,
      googleEmail: sharedEmail,
      identityName: "Ust. Ahmad",
      username: "ahmad_fauzi",
      portalArea: "PORTAL_GURU",
      roleLabel: "TEACHER",
      gradeOrSubject: "IPA",
      registeredInAdmin: true,
      deviceInfo: "Chrome Desktop",
      status: "ACTIVE",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Non-admin cannot enumerate other users' access sessions
  await assertFails(sharedDb.collection("access_sessions").get());
  await assertFails(aliceDb.collection("access_sessions").doc("sess_shared_dev1").get());

  // User cannot forge REVOKED status on create or update own status
  await assertFails(
    aliceDb.collection("access_sessions").doc("sess_forged").set({
      userId: ALICE_UID,
      googleEmail: "kelas7.mtsalkhairaat@gmail.com",
      identityName: "Rogue",
      username: "rogue",
      portalArea: "APLIKASI_WEB",
      roleLabel: "UNVERIFIED",
      registeredInAdmin: false,
      status: "REVOKED",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Admin can list all active sessions and revoke/kick out a user
  await assertSucceeds(adminDb.collection("access_sessions").get());
  await assertSucceeds(
    adminDb.collection("access_sessions").doc("sess_shared_dev1").update({
      status: "REVOKED",
      registeredInAdmin: false,
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Once REVOKED by Admin, user cannot reactivate their own revoked session
  await assertFails(
    sharedDb.collection("access_sessions").doc("sess_shared_dev1").update({
      status: "ACTIVE",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Admin can permanently delete session record
  await assertSucceeds(adminDb.collection("access_sessions").doc("sess_shared_dev1").delete());
});



