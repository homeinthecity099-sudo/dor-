package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ui.StudyPrepApp
import com.example.ui.StudyPrepViewModel

class MainActivity : ComponentActivity() {
  private val viewModel: StudyPrepViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      StudyPrepApp(viewModel = viewModel)
    }
  }
}
