package id.its.lumi

import android.app.Application
import id.its.lumi.core.Fonts
import id.its.lumi.state.AppState

class LumiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Fonts.load(this)
        AppState.init(this)
    }
}
