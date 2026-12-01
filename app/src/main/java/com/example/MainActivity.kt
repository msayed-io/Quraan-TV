package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.example.ui.screens.QuranTvMainScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.QuranBgBlack
import com.example.viewmodel.QuranPlayerViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: QuranPlayerViewModel by viewModels()

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val readPerm = readStoragePermission()
        val isReadGranted = permissions[readPerm] == true ||
            ContextCompat.checkSelfPermission(this, readPerm) == PackageManager.PERMISSION_GRANTED
        viewModel.onPermissionResult(isReadGranted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Keep TV screen awake during audio playback & Quran display
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Android 9 (API 28) & forward Runtime Permission Check
        checkAndRequestStoragePermission()

        setContent {
            MyApplicationTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = QuranBgBlack
                ) {
                    QuranTvMainScreen(viewModel = viewModel)
                }
            }
        }
    }

    private fun readStoragePermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun requiredStoragePermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        else -> {
            arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
        }
    }

    private fun checkAndRequestStoragePermission() {
        val required = requiredStoragePermissions()
        val isReadGranted = ContextCompat.checkSelfPermission(this, readStoragePermission()) == PackageManager.PERMISSION_GRANTED
        val allGranted = required.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        viewModel.onPermissionResult(isReadGranted)

        if (!allGranted) {
            requestPermissionsLauncher.launch(required)
        }
    }

    override fun onResume() {
        super.onResume()
        // Re-verify permission state if user altered settings in background
        val isGranted = ContextCompat.checkSelfPermission(this, readStoragePermission()) == PackageManager.PERMISSION_GRANTED
        if (isGranted && !viewModel.uiState.value.hasStoragePermission) {
            viewModel.onPermissionResult(true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Release player only if not actively playing in background service
        if (!viewModel.uiState.value.isPlaying) {
            viewModel.releasePlayer()
        }
    }
}


