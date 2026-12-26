package io.konektis.ems.di

import android.content.Context
import io.konektis.ems.data.settings.SettingsRepository
import io.konektis.ems.data.ws.AppVisibility
import io.konektis.ems.data.ws.ControlWsClient
import io.konektis.ems.data.ws.StatusWsClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import me.tatarka.inject.annotations.Provides

interface AppModule {

    @AppScope
    @Provides
    fun provideHttpClient(): HttpClient = HttpClient(OkHttp) {
        // Pings show within seconds that a connection is dead; without them it looks connected for minutes.
        install(WebSockets) { pingIntervalMillis = 20_000 }
    }

    @AppScope
    @Provides
    fun provideAppVisibility(): AppVisibility = AppVisibility()

    @AppScope
    @Provides
    fun provideSettingsRepository(context: Context): SettingsRepository =
        SettingsRepository(context)

    @AppScope
    @Provides
    fun provideStatusWsClient(
        settings: SettingsRepository,
        client: HttpClient,
        visibility: AppVisibility,
    ): StatusWsClient = StatusWsClient(settings, client, visible = visibility.visible)

    @AppScope
    @Provides
    fun provideControlWsClient(
        settings: SettingsRepository,
        client: HttpClient,
        visibility: AppVisibility,
    ): ControlWsClient = ControlWsClient(settings, client, visible = visibility.visible)
}
