package app.setcast

import android.app.Application
import app.setcast.audio.AudioDevices
import app.setcast.data.SecretStore
import app.setcast.data.setsStore
import app.setcast.data.settingsStore
import app.setcast.stream.LiveEngine
import com.serenegiant.utils.UVCUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class SetCastApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings by lazy { settingsStore(this) }
    val sets by lazy { setsStore(this) }
    val secrets by lazy { SecretStore(this) }
    val engine by lazy { LiveEngine(this, scope, settings, secrets, sets, AudioDevices(this)) }

    override fun onCreate() {
        super.onCreate()
        UVCUtils.init(this)
    }
}
