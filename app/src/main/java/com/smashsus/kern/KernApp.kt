package com.smashsus.kern

import android.app.Application

class KernApp : Application() {
    lateinit var controller: KernController
        private set

    override fun onCreate() {
        super.onCreate()
        controller = KernController(this)
    }
}
