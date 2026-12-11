package com.lakescout.app

import android.app.Application
import com.lakescout.app.network.RetrofitClient

class LakeScoutApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        RetrofitClient.init(this)
    }
}
