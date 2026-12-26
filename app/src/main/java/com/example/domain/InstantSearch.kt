package com.example.domain

import com.example.data.StudentEntity

/**
 * Fast, offline Google-style instant search matching full name, partial first/surname,
 * student ID (preserving leading zeros), class, group, and room across Latin, Cyrillic,
 * and Tajik text. Supports both Tajik diacritic folding (ғ/г, қ/к, ҳ/х, ҷ/ч, ӣ/и, ӯ/у, ё/е)
 * and Cyrillic <-> Latin transliteration (e.g., "Karimov" matches "Каримов", "Alisher" matches "Алишер").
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

  /**
   * Maps Tajik/Russian Cyrillic into canonical Latin phonetic tokens so Latin queries
   * find Cyrillic student names and vice versa (e.g. "shodmon" -> "шодмон", "qodirov" -> "қодиров").
   */
  fun toLatin(raw: String): String {
    if (raw.isEmpty()) return ""
    val sb = StringBuilder(raw.length + 8)
    for (ch in raw.lowercase()) {
      when (ch) {
        'а' -> sb.append('a')
        'б' -> sb.append('b')
        'в' -> sb.append('v')
        'г', 'ғ' -> sb.append('g')
        'д' -> sb.append('d')
        'е', 'э' -> sb.append('e')
        'ё' -> sb.append("yo")
        'ж' -> sb.append("zh")
        'з' -> sb.append('z')
        'и', 'ӣ', 'ы' -> sb.append('i')
        'й' -> sb.append('y')
        'к', 'қ' -> sb.append('k')
        'л' -> sb.append('l')
        'м' -> sb.append('m')
        'н' -> sb.append('n')
        'о' -> sb.append('o')
        'п' -> sb.append('p')
        'р' -> sb.append('r')
        'с' -> sb.append('s')
        'т' -> sb.append('t')
        'у', 'ӯ' -> sb.append('u')
        'ф' -> sb.append('f')
        'х', 'ҳ' -> sb.append('h')
        'ц' -> sb.append("ts")
        'ч', 'ҷ' -> sb.append("ch")
        'ш' -> sb.append("sh")
        'щ' -> sb.append("shch")
        'ю' -> sb.append("yu")
        'я' -> sb.append("ya")
        'ъ', 'ь' -> Unit
        'q' -> sb.append('k') // unify q/k so "Qodirov" == "Kodirov" == "Қодиров"
        'j' -> sb.append("ch") // unify Tajik "j" (ҷ) with "ch"
        else -> sb.append(ch)
      }
    }
    return sb.toString()
      .replace("gh", "g")
      .replace("kh", "h")
      .replace("dj", "ch")
      .replace('y', 'i')
      .trim()
  }

  fun matchesQuery(query: String, vararg fields: String): Boolean {
    val cleanQuery = query.trim()
    if (cleanQuery.isEmpty()) return true
    val tokens = cleanQuery.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return true

    val rawHaystack = fields.joinToString(" ") { it.lowercase() }
    val normalizedHaystack = fields.joinToString(" ") { normalize(it) }
    val latinHaystack = fields.joinToString(" ") { toLatin(it) }

    return tokens.all { token ->
      val rawTok = token.lowercase()
      val normTok = normalize(token)
      val latinTok = toLatin(token)
      rawHaystack.contains(rawTok) ||
        (normTok.isNotEmpty() && normalizedHaystack.contains(normTok)) ||
        (latinTok.isNotEmpty() && latinHaystack.contains(latinTok))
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

