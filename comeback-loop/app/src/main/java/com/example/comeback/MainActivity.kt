package com.example.comeback

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.example.comeback.ui.ComebackRoute
import com.example.comeback.ui.ComebackViewModel
import com.example.comeback.ui.ComebackViewModelFactory

class MainActivity : ComponentActivity() {

    // callModel is null: the app runs on the offline keyword rules until a backend proxy exists.
    private val viewModel: ComebackViewModel by viewModels {
        ComebackViewModelFactory((application as ComebackApp).database.dao())
    }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent { ComebackRoute(viewModel) }
    }
}
