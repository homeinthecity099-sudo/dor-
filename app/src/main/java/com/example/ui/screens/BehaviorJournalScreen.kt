package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.BehaviorCategoryEntity
import com.example.data.BehaviorRecordEntity
import com.example.data.StudentEntity
import com.example.data.SyncStates
import com.example.domain.BehaviorClassification
import com.example.domain.DateUtils
import com.example.domain.InstantSearch
import com.example.ui.StudyPrepUiState
import com.example.ui.components.InstantSearchBar
import com.example.ui.theme.DormColors

/**
 * Dedicated screen: Student Behavior Journal — Дафтари рафтор.
 * Separate from Attendance and Study Prep Disruptions (X).
 * Supports 6+ positive & 6+ negative categories with Tajik labels, multiple incidents per day,
 * teacher immutability after save, and Admin documented correction / void with original preserved.
 */
@Composable
fun BehaviorJournalScreen(
  state: StudyPrepUiState,
  onRecordBehavior: (
    student: StudentEntity,
    category: BehaviorCategoryEntity,
    date: String,
    incidentTime: String,
    notes: String,
  ) -> Unit,
  onAdminVoid: (Long, String) -> Unit,
  onAdminCorrect: (Long, String) -> Unit,
  onOpenStudentProfile: (Long) -> Unit = {},
) {
  val isDark = isSystemInDarkTheme()
  val isAdmin = state.session?.role?.name == "ADMIN" || state.session == null

  var rangeTab by remember { mutableIntStateOf(1) } // 0=Today, 1=Weekly, 2=Monthly, 3=All
  var classFilter by remember { mutableStateOf("ALL") } // ALL, POSITIVE, NEGATIVE
  var searchQuery by remember { mutableStateOf("") }
  var showRecordDialog by remember { mutableStateOf(false) }
  var defaultRecordClass by remember { mutableStateOf(BehaviorClassification.POSITIVE) }
  var voidTarget by remember { mutableStateOf<BehaviorRecordEntity?>(null) }
  var correctTarget by remember { mutableStateOf<BehaviorRecordEntity?>(null) }

  val studentsById = remember(state.allStudentsUnscoped) {
    state.allStudentsUnscoped.associateBy { it.id }
  }
  val weekStart = remember(state.selectedDate) { DateUtils.startOfWeek(state.selectedDate) }
  val weekEnd = remember(weekStart) { DateUtils.addDays(weekStart, 6) }
  val monthStart = remember(state.selectedDate) { DateUtils.startOfMonth(state.selectedDate) }
  val monthEnd = remember(state.selectedDate) { DateUtils.endOfMonth(state.selectedDate) }

  val filteredRecords = remember(
    state.behaviorRecords,
    studentsById,
    rangeTab,
    classFilter,
    searchQuery,
    state.selectedDate,
    weekStart,
    weekEnd,
    monthStart,
    monthEnd,
  ) {
    state.behaviorRecords.filter { rec ->
      val inRange = when (rangeTab) {
        0 -> rec.date == state.selectedDate
        1 -> rec.date in weekStart..weekEnd
        2 -> rec.date in monthStart..monthEnd
        else -> true
      }
      if (!inRange) return@filter false
      if (classFilter != "ALL" && rec.classification != classFilter) return@filter false
      val student = studentsById[rec.studentId] ?: return@filter false
      if (searchQuery.isNotBlank() && !InstantSearch.matchesQuery(
          searchQuery,
          student.fullName,
          student.studentCode,
          student.gradeClass,
          student.room,
          rec.categoryLabel,
          rec.notes,
          rec.recordedByName,
        )
      ) return@filter false
      true
    }
  }

  val positiveCount = filteredRecords.count { !it.isVoided && it.classification == BehaviorClassification.POSITIVE.code }
  val negativeCount = filteredRecords.count { !it.isVoided && it.classification == BehaviorClassification.NEGATIVE.code }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .testTag("behavior_journal_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            text = state.strings.behaviorJournalTitle,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
          Text(
            "Positive and negative behavior logs are tracked separately from Study Prep Disruptions (X). No automatic punishments.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
          )
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = if (isDark) DormColors.positiveGreenBgDark else DormColors.positiveGreenBgLight,
              modifier = Modifier.weight(1f),
            ) {
              Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(Icons.Filled.ThumbUp, contentDescription = null, tint = DormColors.positiveGreen, modifier = Modifier.size(20.dp))
                Column {
                  Text("Positive", style = MaterialTheme.typography.labelSmall, color = DormColors.positiveGreen)
                  Text("$positiveCount", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = DormColors.positiveGreen)
                }
              }
            }
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = if (isDark) DormColors.negativeRedBgDark else DormColors.negativeRedBgLight,
              modifier = Modifier.weight(1f),
            ) {
              Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(Icons.Filled.ThumbDown, contentDescription = null, tint = DormColors.negativeRed, modifier = Modifier.size(20.dp))
                Column {
                  Text("Negative", style = MaterialTheme.typography.labelSmall, color = DormColors.negativeRed)
                  Text("$negativeCount", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = DormColors.negativeRed)
                }
              }
            }
          }
        }
      }
    }

    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
          onClick = { defaultRecordClass = BehaviorClassification.POSITIVE; showRecordDialog = true },
          colors = ButtonDefaults.buttonColors(containerColor = DormColors.positiveGreen),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 52.dp)
            .testTag("record_positive_behavior_button"),
        ) {
          Icon(Icons.Filled.ThumbUp, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Positive", fontWeight = FontWeight.Bold)
        }
        Button(
          onClick = { defaultRecordClass = BehaviorClassification.NEGATIVE; showRecordDialog = true },
          colors = ButtonDefaults.buttonColors(containerColor = DormColors.negativeRed),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 52.dp)
            .testTag("record_negative_behavior_button"),
        ) {
          Icon(Icons.Filled.ThumbDown, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Negative", fontWeight = FontWeight.Bold)
        }
      }
    }

    item {
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        val tabs = listOf("Today", "Weekly", "Monthly", "All")
        tabs.forEachIndexed { idx, label ->
          SegmentedButton(
            selected = rangeTab == idx,
            onClick = { rangeTab = idx },
            shape = SegmentedButtonDefaults.itemShape(idx, tabs.size),
          ) { Text(label) }
        }
      }
    }

    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InstantSearchBar(
          query = searchQuery,
          onQueryChange = { searchQuery = it },
          placeholder = "Search student, category, notes…",
          testTag = "behavior_search_input",
        )
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(selected = classFilter == "ALL", onClick = { classFilter = "ALL" }, label = { Text("All") })
          FilterChip(
            selected = classFilter == "POSITIVE",
            onClick = { classFilter = "POSITIVE" },
            label = { Text("Positive") },
            leadingIcon = { Icon(Icons.Filled.ThumbUp, contentDescription = null, modifier = Modifier.size(16.dp)) },
          )
          FilterChip(
            selected = classFilter == "NEGATIVE",
            onClick = { classFilter = "NEGATIVE" },
            label = { Text("Negative") },
            leadingIcon = { Icon(Icons.Filled.ThumbDown, contentDescription = null, modifier = Modifier.size(16.dp)) },
          )
        }
      }
    }

    if (filteredRecords.isEmpty()) {
      item {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
            Text("No behavior entries in this range.", fontWeight = FontWeight.SemiBold)
            Text(
              "Use the Positive or Negative buttons above to log incidents.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    } else {
      items(filteredRecords, key = { it.id }) { rec ->
        val student = studentsById[rec.studentId] ?: return@items
        val isPos = rec.classification == BehaviorClassification.POSITIVE.code
        val accent = if (isPos) DormColors.positiveGreen else DormColors.negativeRed
        val badgeBg = if (isPos) {
          if (isDark) DormColors.positiveGreenBgDark else DormColors.positiveGreenBgLight
        } else {
          if (isDark) DormColors.negativeRedBgDark else DormColors.negativeRedBgLight
        }

        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          border = BorderStroke(1.dp, if (rec.isVoided) MaterialTheme.colorScheme.outline else accent.copy(alpha = 0.45f)),
          modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenStudentProfile(student.id) }
            .testTag("behavior_row_${rec.id}"),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = student.fullName,
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  textDecoration = if (rec.isVoided) TextDecoration.LineThrough else TextDecoration.None,
                )
                Text(
                  text = "ID: ${student.studentCode} • ${student.gradeClass} • Rm ${student.room.ifBlank { "—" }}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Surface(shape = RoundedCornerShape(10.dp), color = badgeBg) {
                Row(
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  Icon(
                    if (isPos) Icons.Filled.ThumbUp else Icons.Filled.ThumbDown,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp),
                  )
                  Text(
                    text = if (rec.isVoided) "VOIDED" else if (isPos) "Positive" else "Negative",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                  )
                }
              }
            }

            Text(
              text = rec.categoryLabel,
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.SemiBold,
              color = if (rec.isVoided) MaterialTheme.colorScheme.onSurfaceVariant else accent,
              textDecoration = if (rec.isVoided) TextDecoration.LineThrough else TextDecoration.None,
            )

            if (rec.notes.isNotBlank()) {
              Text(rec.notes, style = MaterialTheme.typography.bodySmall)
            }
            if (rec.isVoided && rec.voidReason.isNotBlank()) {
              Text(
                "Voided: ${rec.voidReason} (${rec.correctedByName})",
                style = MaterialTheme.typography.labelSmall,
                color = DormColors.negativeRed,
              )
            }
            if (rec.correctionNotes.isNotBlank()) {
              Text(
                "Admin note: ${rec.correctionNotes} (${rec.correctedByName})",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
              )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                "${rec.date} • ${rec.incidentTime} • ${rec.recordedByName.ifBlank { "Educator" }}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(
                  if (rec.syncState == SyncStates.SYNCED) Icons.Filled.CloudDone else Icons.Filled.CloudUpload,
                  contentDescription = rec.syncState,
                  tint = if (rec.syncState == SyncStates.SYNCED) DormColors.positiveGreen else DormColors.lateOrangeFg,
                  modifier = Modifier.size(15.dp),
                )
                Icon(Icons.Filled.Lock, contentDescription = "Locked", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
              }
            }

            if (isAdmin && !rec.isVoided) {
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                  onClick = { correctTarget = rec },
                  modifier = Modifier.heightIn(min = 48.dp),
                ) {
                  Icon(Icons.Filled.EditNote, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Note", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                  onClick = { voidTarget = rec },
                  modifier = Modifier.heightIn(min = 48.dp),
                  colors = ButtonDefaults.outlinedButtonColors(contentColor = DormColors.negativeRed),
                ) {
                  Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Void", style = MaterialTheme.typography.labelMedium)
                }
              }
            }
          }
        }
      }
    }
  }

  if (showRecordDialog) {
    RecordBehaviorDialog(
      students = state.activeStudents,
      categories = state.behaviorCategories.filter { it.isEnabled },
      initialClass = defaultRecordClass,
      date = state.selectedDate,
      onDismiss = { showRecordDialog = false },
      onConfirm = { student, cat, time, notes ->
        onRecordBehavior(student, cat, state.selectedDate, time, notes)
        showRecordDialog = false
      },
    )
  }

  voidTarget?.let { rec ->
    var reason by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { voidTarget = null },
      title = { Text("Void Behavior Entry") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("The original record stays visible in audit history marked as VOIDED.")
          OutlinedTextField(
            value = reason,
            onValueChange = { reason = it },
            label = { Text("Reason (required)") },
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = { onAdminVoid(rec.id, reason); voidTarget = null },
          enabled = reason.trim().length >= 3,
          colors = ButtonDefaults.buttonColors(containerColor = DormColors.negativeRed),
        ) { Text("Void Record") }
      },
      dismissButton = { TextButton(onClick = { voidTarget = null }) { Text("Cancel") } },
    )
  }

  correctTarget?.let { rec ->
    var note by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { correctTarget = null },
      title = { Text("Documented Admin Correction") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Adds a permanent correction note without erasing the original entry.")
          OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text("Correction note") },
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = { onAdminCorrect(rec.id, note); correctTarget = null },
          enabled = note.trim().length >= 3,
        ) { Text("Save Note") }
      },
      dismissButton = { TextButton(onClick = { correctTarget = null }) { Text("Cancel") } },
    )
  }
}

@Composable
private fun RecordBehaviorDialog(
  students: List<StudentEntity>,
  categories: List<BehaviorCategoryEntity>,
  initialClass: BehaviorClassification,
  date: String,
  onDismiss: () -> Unit,
  onConfirm: (StudentEntity, BehaviorCategoryEntity, String, String) -> Unit,
) {
  var classification by remember { mutableStateOf(initialClass) }
  var studentQuery by remember { mutableStateOf("") }
  var selectedStudent by remember { mutableStateOf<StudentEntity?>(null) }
  var selectedCategory by remember { mutableStateOf<BehaviorCategoryEntity?>(null) }
  var time by remember { mutableStateOf(DateUtils.currentHhMmDushanbe()) }
  var notes by remember { mutableStateOf("") }

  val filteredCategories = remember(categories, classification) {
    categories.filter { it.classification == classification.code }
  }
  val filteredStudents = remember(students, studentQuery) {
    InstantSearch.filterStudents(students, studentQuery).take(10)
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Record Behavior Incident") },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 460.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
          SegmentedButton(
            selected = classification == BehaviorClassification.POSITIVE,
            onClick = { classification = BehaviorClassification.POSITIVE; selectedCategory = null },
            shape = SegmentedButtonDefaults.itemShape(0, 2),
          ) { Text("Positive") }
          SegmentedButton(
            selected = classification == BehaviorClassification.NEGATIVE,
            onClick = { classification = BehaviorClassification.NEGATIVE; selectedCategory = null },
            shape = SegmentedButtonDefaults.itemShape(1, 2),
          ) { Text("Negative") }
        }

        if (selectedStudent == null) {
          InstantSearchBar(
            query = studentQuery,
            onQueryChange = { studentQuery = it },
            placeholder = "Search student…",
            testTag = "behavior_dialog_search",
          )
          LazyColumn(modifier = Modifier.heightIn(max = 180.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filteredStudents, key = { it.id }) { s ->
              Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { selectedStudent = s; time = DateUtils.currentHhMmDushanbe() },
              ) {
                Text(
                  "${s.fullName} • ${s.gradeClass} (Rm ${s.room.ifBlank { "—" }})",
                  modifier = Modifier.padding(12.dp),
                  style = MaterialTheme.typography.bodyMedium,
                )
              }
            }
          }
        } else {
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(10.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(selectedStudent!!.fullName, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
              TextButton(onClick = { selectedStudent = null }) { Text("Change") }
            }
          }
          Text("Category (select one):", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
          LazyColumn(modifier = Modifier.heightIn(max = 160.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(filteredCategories, key = { it.id }) { cat ->
              val isSel = selectedCategory?.id == cat.id
              Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = if (isSel) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { selectedCategory = cat },
              ) {
                Column(modifier = Modifier.padding(10.dp)) {
                  Text(cat.nameTj.ifBlank { cat.nameEn }, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                  if (cat.nameTj.isNotBlank() && cat.nameEn.isNotBlank()) {
                    Text(cat.nameEn, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
              }
            }
          }
          OutlinedTextField(
            value = time,
            onValueChange = { time = it },
            label = { Text("Time (HH:mm, Asia/Dushanbe)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text("Notes (optional)") },
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val s = selectedStudent ?: return@Button
          val c = selectedCategory ?: return@Button
          onConfirm(s, c, time, notes)
        },
        enabled = selectedStudent != null && selectedCategory != null,
        modifier = Modifier.testTag("confirm_behavior_button"),
      ) { Text("Save & Lock ($date)") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}
