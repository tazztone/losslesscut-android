package com.tazztone.losslesscut.ui

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import androidx.navigation.fragment.NavHostFragment
import com.tazztone.losslesscut.R
import com.tazztone.losslesscut.databinding.ActivityVideoEditingBinding
import com.tazztone.losslesscut.domain.model.HashUtils
import com.tazztone.losslesscut.viewmodel.VideoEditingUiState
import com.tazztone.losslesscut.viewmodel.VideoEditingViewModel
import dagger.hilt.android.AndroidEntryPoint

@OptIn(UnstableApi::class)
@AndroidEntryPoint
class VideoEditingActivity : BaseActivity() {

    companion object {
        const val EXTRA_VIDEO_URIS = "com.tazztone.losslesscut.EXTRA_VIDEO_URIS"
        const val EXTRA_RESUME_SESSION = "com.tazztone.losslesscut.EXTRA_RESUME_SESSION"
        const val EXTRA_SESSION_ID = "com.tazztone.losslesscut.EXTRA_SESSION_ID"
        private val SAFE_SESSION_ID_REGEX = Regex("^[A-Za-z0-9_-]+$")
    }

    private val viewModel: VideoEditingViewModel by viewModels()
    private lateinit var binding: ActivityVideoEditingBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVideoEditingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val rawVideoUris = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(EXTRA_VIDEO_URIS, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra(EXTRA_VIDEO_URIS)
        }

        val videoUris = rawVideoUris?.filter { uri ->
            val authority = uri.authority
            uri.scheme == "content" &&
                !authority.isNullOrBlank() &&
                authority != packageName &&
                !authority.startsWith("$packageName.")
        }.orEmpty()
        if (videoUris.isEmpty()) {
            Toast.makeText(this, getString(R.string.invalid_video_uri), Toast.LENGTH_LONG).show()
            finish()
            return
        }

        hideSystemUI()

        val requestedSessionId = intent.getStringExtra(EXTRA_SESSION_ID)
        val sessionId = if (requestedSessionId != null && SAFE_SESSION_ID_REGEX.matches(requestedSessionId)) {
            requestedSessionId
        } else {
            HashUtils.sha256(videoUris.first().toString())
        }

        if (savedInstanceState == null || viewModel.uiState.value is VideoEditingUiState.Initial) {
            if (intent.getBooleanExtra(EXTRA_RESUME_SESSION, false)) {
                viewModel.restoreSession(sessionId)
            } else {
                viewModel.initialize(videoUris, sessionId)
            }
        }

        if (savedInstanceState == null) setupNavigation()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        viewModel.onUserInteraction()
    }

    override fun onStop() {
        viewModel.saveSessionIfDirty()
        super.onStop()
    }

    private fun setupNavigation() {
        val navHostFragment = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        val navController = navHostFragment.navController
        val navGraph = navController.navInflater.inflate(R.navigation.nav_graph)
        navGraph.setStartDestination(R.id.editorFragment)
        navController.graph = navGraph
    }

    private fun hideSystemUI() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
