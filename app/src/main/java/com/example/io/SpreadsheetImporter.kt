package com.example.io

import android.util.Xml
import com.example.data.StudentEntity
import com.example.domain.ImportCandidate
import com.example.domain.ImportPreviewResult
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Parses CSV, TSV, SpreadsheetML (.xls XML), and OOXML (.xlsx) student rosters offline
 * with automatic duplicate detection against existing SQLite records.
 */
object SpreadsheetImporter {

  fun parseForPreview(
    bytes: ByteArray,
    fileName: String,
    existingStudents: List<StudentEntity>,
  ): Result<ImportPreviewResult> = runCatching {
    val lower = fileName.lowercase()
    val rawRows: List<List<String>> = when {
      lower.endsWith(".xlsx") -> parseXlsx(ByteArrayInputStream(bytes))
      lower.endsWith(".xls") -> {
        val text = bytes.toString(Charsets.UTF_8)
        if (text.trimStart().startsWith("<")) {
          parseSpreadsheetXml(text)
        } else {
          // Many school systems export CSV/TSV with .xls extension
          if (text.contains('\t') || text.contains(',') || text.contains(';')) {
            parseDelimited(text)
          } else {
            error("Legacy binary .xls is not directly supported on-device. Save it as .xlsx or .csv and import again.")
          }
        }
      }
      else -> parseDelimited(bytes.toString(Charsets.UTF_8))
    }

    if (rawRows.isEmpty()) error("No rows found in '$fileName'.")
    buildPreview(fileName, rawRows, existingStudents)
  }

  private fun buildPreview(
    fileName: String,
    rawRows: List<List<String>>,
    existingStudents: List<StudentEntity>,
  ): ImportPreviewResult {
    val warnings = mutableListOf<String>()
    val firstRowLower = rawRows.first().map { it.trim().lowercase() }
    val hasHeader = firstRowLower.any {
      it.contains("name") || it.contains("фио") || it.contains("ному") ||
        it.contains("id") || it.contains("class") || it.contains("room") ||
        it.contains("синф") || it.contains("ҳуҷра") || it.contains("класс")
    }

    val header = if (hasHeader) firstRowLower else emptyList()
    val dataRows = if (hasHeader) rawRows.drop(1) else rawRows

    fun findCol(vararg keywords: String, fallback: Int): Int {
      if (header.isEmpty()) return fallback
      val idx = header.indexOfFirst { h -> keywords.any { kw -> h.contains(kw) } }
      return if (idx >= 0) idx else -1
    }

    val codeCol = if (hasHeader) findCol("student id", "code", "id", "рамз", "код", fallback = -1) else 0
    val nameCol = if (hasHeader) findCol("full name", "name", "student", "фио", "ном", fallback = 0) else 1
    val classCol = if (hasHeader) findCol("class", "grade", "класс", "синф", fallback = -1) else 2
    val groupCol = if (hasHeader) findCol("group", "группа", "гурӯҳ", fallback = -1) else 3
    val roomCol = if (hasHeader) findCol("room", "комнат", "ҳуҷра", fallback = -1) else 4
    val notesCol = if (hasHeader) findCol("note", "примеч", "эзоҳ", fallback = -1) else 5

    val existingCodes = existingStudents.map { it.studentCode.trim().lowercase() }.toMutableSet()
    val existingIdentities = existingStudents.map {
      "${it.fullName.trim().lowercase()}|${it.gradeClass.trim().lowercase()}|${it.room.trim().lowercase()}"
    }.toMutableSet()

    val candidates = mutableListOf<ImportCandidate>()
    var autoCounter = existingStudents.size + 1

    dataRows.forEachIndexed { idx, row ->
      val nonEmpty = row.any { it.isNotBlank() }
      if (!nonEmpty) return@forEachIndexed
      val name = row.getOrNull(nameCol)?.trim().orEmpty()
      if (name.isBlank()) {
        warnings.add("Row ${idx + if (hasHeader) 2 else 1}: skipped because student name is empty.")
        return@forEachIndexed
      }
      val rawCode = if (codeCol >= 0) row.getOrNull(codeCol)?.trim().orEmpty() else ""
      val code = rawCode.ifBlank { "ST-${(autoCounter++).toString().padStart(3, '0')}" }
      val gradeClass = if (classCol >= 0) row.getOrNull(classCol)?.trim().orEmpty() else ""
      val groupName = if (groupCol >= 0) row.getOrNull(groupCol)?.trim().orEmpty() else ""
      val room = if (roomCol >= 0) row.getOrNull(roomCol)?.trim().orEmpty() else ""
      val notes = if (notesCol >= 0) row.getOrNull(notesCol)?.trim().orEmpty() else ""

      val codeKey = code.lowercase()
      val identityKey = "${name.lowercase()}|${gradeClass.lowercase()}|${room.lowercase()}"
      val dupReason = when {
        rawCode.isNotBlank() && codeKey in existingCodes -> "Duplicate ID ($code)"
        identityKey in existingIdentities -> "Duplicate name/class/room"
        else -> ""
      }
      val isDup = dupReason.isNotEmpty()
      if (!isDup) {
        existingCodes.add(codeKey)
        existingIdentities.add(identityKey)
      }
      candidates.add(
        ImportCandidate(
          rowNumber = idx + if (hasHeader) 2 else 1,
          studentCode = code,
          fullName = name,
          gradeClass = gradeClass,
          groupName = groupName,
          room = room,
          notes = notes,
          isDuplicate = isDup,
          duplicateReason = dupReason,
          selectedForImport = !isDup,
        )
      )
    }

    return ImportPreviewResult(
      sourceName = fileName,
      candidates = candidates,
      warnings = warnings,
    )
  }

  fun parseDelimited(rawText: String): List<List<String>> {
    val clean = rawText.removePrefix("\uFEFF")
    val lines = clean.lines().filter { it.isNotBlank() }
    if (lines.isEmpty()) return emptyList()
    val sample = lines.first()
    val delimiter = when {
      sample.count { it == '\t' } > sample.count { it == ',' } &&
        sample.count { it == '\t' } >= sample.count { it == ';' } -> '\t'
      sample.count { it == ';' } > sample.count { it == ',' } -> ';'
      else -> ','
    }
    return lines.map { splitCsvLine(it, delimiter) }
  }

  private fun splitCsvLine(line: String, delimiter: Char): List<String> {
    val result = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < line.length) {
      val ch = line[i]
      when {
        ch == '"' -> {
          if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
            current.append('"')
            i++
          } else {
            inQuotes = !inQuotes
          }
        }
        ch == delimiter && !inQuotes -> {
          result.add(current.toString().trim())
          current.clear()
        }
        else -> current.append(ch)
      }
      i++
    }
    result.add(current.toString().trim())
    return result
  }

  private fun parseXlsx(input: InputStream): List<List<String>> {
    var sharedStringsXml: ByteArray? = null
    var firstSheetXml: ByteArray? = null

    ZipInputStream(input).use { zip ->
      var entry = zip.nextEntry
      while (entry != null) {
        when (entry.name) {
          "xl/sharedStrings.xml" -> sharedStringsXml = zip.readBytes()
          "xl/worksheets/sheet1.xml" -> firstSheetXml = zip.readBytes()
        }
        if (firstSheetXml == null && entry.name.startsWith("xl/worksheets/sheet") && entry.name.endsWith(".xml")) {
          firstSheetXml = zip.readBytes()
        }
        zip.closeEntry()
        entry = zip.nextEntry
      }
    }

    val sheetBytes = firstSheetXml ?: error("Could not find worksheet data inside .xlsx file.")
    val sharedStrings = sharedStringsXml?.let { parseSharedStrings(it) } ?: emptyList()
    return parseWorksheetXml(sheetBytes, sharedStrings)
  }

  private fun parseSharedStrings(bytes: ByteArray): List<String> {
    val strings = mutableListOf<String>()
    val parser = Xml.newPullParser()
    parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
    var inSi = false
    var inT = false
    val sb = StringBuilder()
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> {
          if (parser.name == "si") { inSi = true; sb.clear() }
          else if (inSi && parser.name == "t") inT = true
        }
        XmlPullParser.TEXT -> if (inT) sb.append(parser.text)
        XmlPullParser.END_TAG -> {
          if (parser.name == "t") inT = false
          else if (parser.name == "si") { inSi = false; strings.add(sb.toString()) }
        }
      }
      event = parser.next()
    }
    return strings
  }

  private fun parseWorksheetXml(bytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    val parser = Xml.newPullParser()
    parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
    var currentRow = mutableListOf<Pair<Int, String>>()
    var currentCellType = ""
    var currentColIndex = 0
    var inValue = false
    var inInlineText = false
    val sb = StringBuilder()

    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> when (parser.name) {
          "row" -> currentRow = mutableListOf()
          "c" -> {
            currentCellType = parser.getAttributeValue(null, "t").orEmpty()
            val ref = parser.getAttributeValue(null, "r").orEmpty()
            currentColIndex = colIndexFromRef(ref, currentRow.size)
            sb.clear()
          }
          "v" -> inValue = true
          "t" -> if (currentCellType == "inlineStr") inInlineText = true
        }
        XmlPullParser.TEXT -> if (inValue || inInlineText) sb.append(parser.text)
        XmlPullParser.END_TAG -> when (parser.name) {
          "v" -> inValue = false
          "t" -> inInlineText = false
          "c" -> {
            val raw = sb.toString()
            val value = if (currentCellType == "s") {
              sharedStrings.getOrNull(raw.toIntOrNull() ?: -1).orEmpty()
            } else {
              raw
            }
            currentRow.add(currentColIndex to value.trim())
          }
          "row" -> {
            if (currentRow.isNotEmpty()) {
              val maxCol = currentRow.maxOf { it.first }
              val expanded = MutableList(maxCol + 1) { "" }
              currentRow.forEach { (col, valStr) -> if (col in expanded.indices) expanded[col] = valStr }
              rows.add(expanded)
            }
          }
        }
      }
      event = parser.next()
    }
    return rows
  }

  private fun parseSpreadsheetXml(xmlText: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    val parser = Xml.newPullParser()
    parser.setInput(ByteArrayInputStream(xmlText.toByteArray(Charsets.UTF_8)), "UTF-8")
    var currentRow = mutableListOf<String>()
    var inData = false
    val sb = StringBuilder()
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> when (parser.name) {
          "Row", "row" -> currentRow = mutableListOf()
          "Data", "data" -> { inData = true; sb.clear() }
        }
        XmlPullParser.TEXT -> if (inData) sb.append(parser.text)
        XmlPullParser.END_TAG -> when (parser.name) {
          "Data", "data" -> { inData = false; currentRow.add(sb.toString().trim()) }
          "Row", "row" -> if (currentRow.any { it.isNotBlank() }) rows.add(currentRow)
        }
      }
      event = parser.next()
    }
    return rows
  }

  private fun colIndexFromRef(ref: String, fallback: Int): Int {
    val letters = ref.takeWhile { it.isLetter() }.uppercase()
    if (letters.isEmpty()) return fallback
    var result = 0
    for (ch in letters) {
      result = result * 26 + (ch - 'A' + 1)
    }
    return (result - 1).coerceAtLeast(0)
  }

  fun toCsv(headers: List<String>, rows: List<List<String>>): String {
    fun escape(s: String): String {
      val needsQuote = s.contains(',') || s.contains('"') || s.contains('\n') || s.contains('\r')
      return if (needsQuote) "\"${s.replace("\"", "\"\"")}\"" else s
    }
    val sb = StringBuilder("\uFEFF") // UTF-8 BOM so Excel opens Tajik/Russian Cyrillic cleanly!
    sb.appendLine(headers.joinToString(",") { escape(it) })
    for (row in rows) {
      sb.appendLine(row.joinToString(",") { escape(it) })
    }
    return sb.toString()
  }
}
