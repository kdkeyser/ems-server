package io.konektis.ems

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.konektis.ems.di.AppComponent
import io.konektis.ems.di.create

class EmsApplication : Application() {
    lateinit var component: AppComponent
        private set

    override fun onCreate() {
        super.onCreate()
        component = AppComponent::class.create(this)
        // Of the whole app, not of one screen: turning the phone doesn't count as leaving.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { component.visibility.visible.value = true }
            override fun onStop(owner: LifecycleOwner) { component.visibility.visible.value = false }
        })
    }
}
