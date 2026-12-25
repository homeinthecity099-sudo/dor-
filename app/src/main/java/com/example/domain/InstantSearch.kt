package com.example.domain

import com.example.data.StudentEntity

/**
 * Fast, offline Google-style instant search matching full name, partial first/surname,
 * student ID, class, group, and room across Latin, Cyrillic, and Tajik text.
 * Supports Tajik diacritic folding (ғ/г, қ/к, ҳ/х, ҷ/ч, ӣ/и, ӯ/у, ё/е) so users find
 * matches effortlessly with either Tajik or standard Cyrillic keyboards.
 */
object InstantSearch {

  fun normalize(raw: String): String {
    if (raw.isEmpty()) return ""
    val sb = StringBuilder(raw.length)
    for (ch in raw.lowercase()) {
      when (ch) {
        'ғ' -> sb.append('г')
        'ӣ' -> sb.append('и')
        'қ' -> sb.append('к')
        'ӯ' -> sb.append('у')
        'ҳ' -> sb.append('х')
        'ҷ' -> sb.append('ч')
        'ё' -> sb.append('е')
        'ъ', 'ь' -> Unit
        else -> sb.append(ch)
      }
    }
    return sb.toString().trim()
  }

  fun matchesQuery(query: String, vararg fields: String): Boolean {
    val cleanQuery = query.trim()
    if (cleanQuery.isEmpty()) return true
    val tokens = cleanQuery.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return true

    val rawHaystack = fields.joinToString(" ") { it.lowercase() }
    val normalizedHaystack = fields.joinToString(" ") { normalize(it) }

    return tokens.all { token ->
      val rawTok = token.lowercase()
      val normTok = normalize(token)
      rawHaystack.contains(rawTok) || (normTok.isNotEmpty() && normalizedHaystack.contains(normTok))
    }
  }

  fun matchesStudent(student: StudentEntity, query: String): Boolean {
    return matchesQuery(
      query,
      student.fullName,
      student.studentCode,
      student.gradeClass,
      student.groupName,
      student.room,
      student.notes,
    )
  }

  fun filterStudents(students: List<StudentEntity>, query: String): List<StudentEntity> {
    if (query.isBlank()) return students
    return students.filter { matchesStudent(it, query) }
  }
}
