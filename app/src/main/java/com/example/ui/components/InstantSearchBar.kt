package com.example.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * Reusable Google-style instant search bar supporting Tajik Cyrillic, Russian Cyrillic,
 * and Latin transliteration, with leading-zero student ID preservation.
 */
@Composable
fun InstantSearchBar(
  query: String,
  onQueryChange: (String) -> Unit,
  placeholder: String = "Search name, ID, class, group, room…",
  modifier: Modifier = Modifier,
  testTag: String = "instant_search_input",
) {
  OutlinedTextField(
    value = query,
    onValueChange = onQueryChange,
    singleLine = true,
    shape = RoundedCornerShape(28.dp),
    placeholder = {
      Text(
        text = placeholder,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    },
    leadingIcon = {
      Icon(
        imageVector = Icons.Filled.Search,
        contentDescription = "Search",
        tint = MaterialTheme.colorScheme.primary,
      )
    },
    trailingIcon = {
      if (query.isNotEmpty()) {
        IconButton(
          onClick = { onQueryChange("") },
          modifier = Modifier.testTag("${testTag}_clear"),
        ) {
          Icon(
            imageVector = Icons.Filled.Close,
            contentDescription = "Clear search",
          )
        }
      }
    },
    colors = OutlinedTextFieldDefaults.colors(
      focusedContainerColor = MaterialTheme.colorScheme.surface,
      unfocusedContainerColor = MaterialTheme.colorScheme.surface,
      focusedBorderColor = MaterialTheme.colorScheme.primary,
      unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
    ),
    modifier = modifier
      .fillMaxWidth()
      .testTag(testTag),
  )
}
