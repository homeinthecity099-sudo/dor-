package com.example

import android.content.Intent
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
    handleAuthDeepLink(intent)
    setContent {
      StudyPrepApp(viewModel = viewModel)
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleAuthDeepLink(intent)
  }

  private fun handleAuthDeepLink(intent: Intent?) {
    val rawUri = intent?.dataString ?: return
    if (intent.action == Intent.ACTION_VIEW) {
      viewModel.handleAuthRedirectUri(rawUri)
      // Prevent re-processing the same recovery token on configuration changes
      intent.data = null
    }
  }
}
