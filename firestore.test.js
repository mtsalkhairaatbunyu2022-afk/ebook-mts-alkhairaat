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
const ADMIN_EMAIL = "mtsalkhairaatbunyu2022@gmail.com";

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
