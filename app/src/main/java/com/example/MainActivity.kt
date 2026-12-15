package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.KaldaApp
import com.example.ui.KaldaViewModel

class MainActivity : ComponentActivity() {
  companion object {
    const val EXTRA_START_ROUTE = "kalda_start_route"
  }

  private var requestedRoute by mutableStateOf<String?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    requestedRoute = intent?.getStringExtra(EXTRA_START_ROUTE)
    setContent {
      val kaldaViewModel: KaldaViewModel = viewModel()
      KaldaApp(
          viewModel = kaldaViewModel,
          requestedRoute = requestedRoute,
          onConsumedRequestedRoute = { requestedRoute = null },
      )
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    requestedRoute = intent.getStringExtra(EXTRA_START_ROUTE)
  }
}
