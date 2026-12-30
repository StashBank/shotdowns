package ua.svitlo.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import ua.svitlo.app.background.AppVisibility
import ua.svitlo.app.background.ChangeNotifier
import ua.svitlo.app.background.RefreshWorker
import ua.svitlo.app.ui.ScheduleScreen
import ua.svitlo.app.ui.SvitloTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        RefreshWorker.schedule(this)
        setContent {
            SvitloTheme {
                ScheduleScreen()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        AppVisibility.visible = true
        ChangeNotifier(this).clear()
    }

    override fun onStop() {
        AppVisibility.visible = false
        super.onStop()
    }
}
