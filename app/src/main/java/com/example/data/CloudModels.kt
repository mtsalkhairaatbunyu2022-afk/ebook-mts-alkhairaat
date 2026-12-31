package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CloudUserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val role: String = "STUDENT",
    val gradeClass: String = "Kelas VII",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudUserNote(
    @DocumentId val id: String = "",
    val userId: String = "",
    val bookId: String = "",
    val bookTitle: String = "",
    val pageNumber: Int = 0,
    val noteContent: String = "",
    val tag: String? = null,
    val gradeClass: String = "Kelas VII",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudCatalogItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val author: String = "MTs Al-Khairaat Bunyu",
    val subject: String = "",
    val gradeClass: String = "Kelas VII",
    val teacherOwner: String = "Guru Sekolah",
    val teacherUsername: String? = null,
    val year: String = "2026",
    val pageCount: Int? = null,
    val fileUrl: String = "",
    val category: String = "Buku",
    val description: String = "",
    val published: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toBookEntity(): BookEntity = BookEntity(
        id = id,
        title = title.ifBlank { "Materi Sekolah" },
        author = author.ifBlank { "MTs Al-Khairaat Bunyu" },
        subject = subject.ifBlank { "Mata Pelajaran" },
        gradeClass = gradeClass.ifBlank { "Kelas VII" },
        teacherOwner = teacherOwner.ifBlank { "Guru Sekolah" },
        year = year.ifBlank { "2026" },
        fileUrl = fileUrl,
        pageCount = pageCount ?: if (category.equals("Video", ignoreCase = true)) 1 else 100,
        category = category.ifBlank { "Buku" },
        description = description,
        isOcrReady = true,
        createdAt = createdAt?.toDate()?.time ?: System.currentTimeMillis()
    )
}

@Keep
@IgnoreExtraProperties
data class CloudSchoolAccount(
    @DocumentId val id: String = "",
    val ownerUid: String = "",
    val nama: String = "",
    val username: String = "",
    val kelas: String = "Kelas VII",
    val role: String = "STUDENT",
    val subject: String? = null,
    val rekapUrl: String? = null,
    val passwordHash: String = "",
    val active: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudSyncState(
    val catalogAuthoritative: Boolean = false,
    val accountsAuthoritative: Boolean = false,
    val lockSharedAccountsOnly: Boolean = true,
    val allowedSharedEmails: List<String> = emptyList(),
    val sharedEmailGrades: Map<String, String> = emptyMap(),
    val allowedTeacherEmails: List<String> = emptyList(),
    val teacherProfiles: Map<String, String> = emptyMap(),
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class QuizQuestion(
    val question: String = "",
    val options: List<String> = emptyList(),
    val correctIndex: Int = 0
)

@Keep
@IgnoreExtraProperties
data class CloudLmsAssignment(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val subject: String = "",
    val gradeClass: String = "Semua Kelas",
    val description: String = "",
    val assignmentType: String = "TASK",
    val durationMinutes: Int = 0,
    val quizQuestions: List<QuizQuestion> = emptyList(),
    val attachmentUrl: String? = null,
    val youtubeUrl: String? = null,
    val dueDateText: String? = null,
    val teacherName: String = "Guru MTs Al-Khairaat",
    val teacherUsername: String? = null,
    val published: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun isQuizAssignment(): Boolean =
        assignmentType.equals("QUIZ", ignoreCase = true) && quizQuestions.isNotEmpty()
}

enum class SubmissionType(val label: String) {
    TEXT("Ketik Jawaban"),
    FILE("File / Google Drive"),
    IMAGE("Foto / Gambar"),
    YOUTUBE("Video YouTube"),
    LINK("Tautan Tugas"),
    QUIZ("Kuis Interaktif");

    companion object {
        fun fromRaw(raw: String): SubmissionType =
            entries.firstOrNull { it.name == raw.uppercase() } ?: LINK
    }
}

enum class SubmissionStatus(val label: String) {
    SUBMITTED("Terkirim"),
    GRADED("Sudah Dinilai");

    companion object {
        fun fromRaw(raw: String): SubmissionStatus =
            entries.firstOrNull { it.name == raw.uppercase() } ?: SUBMITTED
    }
}

@Keep
@IgnoreExtraProperties
data class CloudLmsSubmission(
    @DocumentId val id: String = "",
    val userId: String = "",
    val assignmentId: String = "",
    val teacherUid: String = "",
    val teacherUsername: String? = null,
    val assignmentTitle: String = "",
    val studentName: String = "",
    val gradeClass: String = "Kelas VII",
    val submissionType: String = "LINK",
    val attachmentUrl: String = "",
    val note: String? = null,
    val status: String = "SUBMITTED",
    val score: Int? = null,
    val feedback: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)
