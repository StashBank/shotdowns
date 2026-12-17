package ua.svitlo.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import ua.svitlo.app.ui.ScheduleScreen
import ua.svitlo.app.ui.SvitloTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SvitloTheme {
                ScheduleScreen()
            }
        }
    }
}
