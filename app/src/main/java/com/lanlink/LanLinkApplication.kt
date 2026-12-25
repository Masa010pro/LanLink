package com.lanlink

import android.app.Application
import com.lanlink.di.LanLinkContainer

class LanLinkApplication : Application() {
    lateinit var container: LanLinkContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = LanLinkContainer(this)
    }
}
