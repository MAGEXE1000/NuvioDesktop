package com.nuvio.app.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.cio.endpoint
import io.ktor.client.plugins.HttpTimeout

internal actual fun createApiHttpClient(): HttpClient = HttpClient(CIO) {
    followRedirects = false
    expectSuccess = false
    engine {
        maxConnectionsCount = 128
        endpoint {
            maxConnectionsPerRoute = 24
            keepAliveTime = 45_000
            connectTimeout = 8_000
            connectAttempts = 3
        }
    }
    install(HttpTimeout) {
        requestTimeoutMillis = 20_000
        connectTimeoutMillis = 8_000
        socketTimeoutMillis = 20_000
    }
}
