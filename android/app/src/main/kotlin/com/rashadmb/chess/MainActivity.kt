package com.rashadmb.chess

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.rashadmb.chess.ui.App
import com.rashadmb.chess.ui.AppTheme
import com.rashadmb.chess.ui.Navigator

class MainActivity : ComponentActivity() {
    val model: AppModel by viewModels()
    val nav = Navigator()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent { AppTheme { App(model, nav) } }
    }

    override fun onStart() {
        super.onStart()
        model.isVisible = true
        model.syncIfStale()
    }

    override fun onStop() {
        super.onStop()
        model.isVisible = false
    }
}
