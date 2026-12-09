package com.ethcfg.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ethcfg.app.ui.AppRoot
import com.ethcfg.app.ui.AppViewModel
import com.ethcfg.app.ui.theme.EthCfgTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            EthCfgTheme {
                val viewModel: AppViewModel = viewModel()
                AppRoot(viewModel)
            }
        }
    }
}
