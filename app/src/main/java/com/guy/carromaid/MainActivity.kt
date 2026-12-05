package com.guy.carromaid

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Screen() } }
    }
}

@Composable
fun Screen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var own by remember { mutableStateOf(Prefs.ownColorName(ctx)) }
    var pull by remember { mutableStateOf(Prefs.pullPx(ctx)?.toString() ?: "") }
    var rootInfo by remember { mutableStateOf("not checked") }
    var msg by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf("") }
    val projLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        val svc = Intent(ctx, OverlayService::class.java)
        if (r.resultCode == Activity.RESULT_OK && d != null) {
            svc.putExtra("rc", r.resultCode)
            svc.putExtra("data", d)
            msg = "overlay started with screen capture"
        } else {
            msg = "overlay started WITHOUT capture permission (needs root capture)"
        }
        ctx.startForegroundService(svc)
    }
    var labPull by remember { mutableStateOf(Prefs.labPull(ctx)?.toString() ?: "") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Carrom Aid", style = MaterialTheme.typography.headlineSmall)
        Text("Root: $rootInfo")
        Button(onClick = {
            scope.launch {
                rootInfo = withContext(Dispatchers.IO) {
                    runCatching { Root.run("id") }.getOrElse { "error: ${it.message}" }
                }
            }
        }) { Text("Check root") }

        Text("Your coin color (required)")
        Row(verticalAlignment = Alignment.CenterVertically) {
            for (name in listOf("white", "black")) {
                RadioButton(selected = own == name, onClick = { own = name; Prefs.setOwnColor(ctx, name) })
                Text(name)
            }
        }

        OutlinedTextField(
            value = pull, onValueChange = { pull = it },
            label = { Text("Pull length in px (required to shoot)") },
        )
        Button(onClick = {
            val f = pull.toFloatOrNull()
            if (f != null && f > 0f) { Prefs.setPullPx(ctx, f); msg = "saved" } else msg = "invalid number"
        }) { Text("Save pull length") }

        OutlinedTextField(
            value = labPull, onValueChange = { labPull = it },
            label = { Text("Lab: pull test length in px") },
        )
        Button(onClick = {
            val f = labPull.toFloatOrNull()
            if (f != null && f > 0f) { Prefs.setLabPull(ctx, f); msg = "lab pull saved" } else msg = "invalid number"
        }) { Text("Save lab pull") }
        Text("Lab files: /sdcard/Android/data/com.guy.carromaid/files/lab")

        Button(onClick = {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")),
            )
        }) { Text("Grant overlay permission") }

        Button(onClick = {
            if (!Settings.canDrawOverlays(ctx)) msg = "grant overlay permission first"
            else projLauncher.launch(ctx.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
        }) { Text("Start overlay") }
        Button(onClick = { ctx.stopService(Intent(ctx, OverlayService::class.java)); msg = "overlay stopped" }) {
            Text("Stop overlay")
        }
        Text(msg)

        Text("Lab data without root")
        Button(onClick = { preview = Export.preview(ctx, "summary", 60) }) { Text("Show summary") }
        Button(onClick = { preview = Export.preview(ctx, "dump", 80) }) { Text("Show latest dump") }
        Button(onClick = { preview = Export.preview(ctx, "sess", 40) }) { Text("Show latest session") }
        Button(onClick = { preview = Export.preview(ctx, "ev_", 80) }) { Text("Show latest event dump") }
        Button(onClick = { preview = Export.preview(ctx, "pull", 40) }) { Text("Show latest pull trace") }
        Button(onClick = { msg = Export.zipToDownloads(ctx) }) { Text("Save all lab files as zip in Download") }
        SelectionContainer { Text(preview) }
    }
}
