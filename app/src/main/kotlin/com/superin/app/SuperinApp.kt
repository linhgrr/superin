package com.superin.app

import android.app.Application

class SuperinApp : Application() {
    /** Built in [onCreate] and read from [MainActivity]; see [AppGraph] for why it is one object. */
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}
