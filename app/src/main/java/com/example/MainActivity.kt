package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ui.DriveVaultRoot
import com.example.ui.VaultViewModel
import com.example.ui.theme.DriveVaultTheme

class MainActivity : ComponentActivity() {

    private val viewModel: VaultViewModel by viewModels {
        VaultViewModel.Factory((application as DriveVaultApp).container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DriveVaultTheme {
                DriveVaultRoot(viewModel = viewModel)
            }
        }
    }
}
