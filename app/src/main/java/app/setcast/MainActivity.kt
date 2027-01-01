package app.setcast

import android.Manifest
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.setcast.data.INPUT_APP
import app.setcast.stream.LiveService
import app.setcast.ui.Actions
import app.setcast.ui.AppUi
import app.setcast.ui.SetCastTheme

class MainActivity : ComponentActivity() {
    private val app get() = application as SetCastApp
    private var micGranted by mutableStateOf(false)
    private var afterPermission: (() -> Unit)? = null

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshPermissions()
        afterPermission?.invoke()
        afterPermission = null
    }
    private val capture = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) LiveService.start(this, data)
        else app.engine.alert("App audio wasn't allowed, so the audio source hasn't changed.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        super.onCreate(savedInstanceState)
        val actions = Actions(
            goLive = {
                when {
                    !has(Manifest.permission.RECORD_AUDIO) -> ask { app.engine.goLive() }
                    app.settings.value.inputKey == INPUT_APP && app.engine.audio.projection == null -> captureApp()
                    else -> app.engine.goLive()
                }
            },
            record = { if (has(Manifest.permission.RECORD_AUDIO)) app.engine.startRecording() else ask { app.engine.startRecording() } },
            askPermissions = { ask() },
            captureApp = ::captureApp,
            selectVideo = { kind ->
                val apply = { app.settings.update { it.copy(videoKind = kind) }; app.engine.onPermissionsChanged() }
                if (kind.usesCamera && !has(Manifest.permission.CAMERA)) {
                    afterPermission = apply
                    permissions.launch(arrayOf(Manifest.permission.CAMERA))
                } else apply()
            },
            openServer = {},
        )
        setContent { SetCastTheme { AppUi(app, actions, micGranted) } }
    }

    override fun onStart() {
        super.onStart()
        refreshPermissions()
        app.engine.setForeground(true)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        app.engine.onTouch()
    }

    override fun onStop() {
        app.engine.setForeground(false)
        super.onStop()
    }

    private fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun refreshPermissions() {
        val now = has(Manifest.permission.RECORD_AUDIO)
        if (now && !micGranted) app.engine.audio.refresh()
        micGranted = now
    }

    private fun ask(then: (() -> Unit)? = null) {
        afterPermission = then
        permissions.launch(buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray())
    }

    private fun captureApp() {
        if (app.engine.audio.projection != null) { app.engine.selectInput(INPUT_APP); return }
        if (!has(Manifest.permission.RECORD_AUDIO)) { ask { if (has(Manifest.permission.RECORD_AUDIO)) captureApp() }; return }
        val manager = getSystemService(MediaProjectionManager::class.java)
        capture.launch(
            if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else manager.createScreenCaptureIntent()
        )
    }
}
