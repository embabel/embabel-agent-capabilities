/*
 * Copyright 2024-2026 Embabel Pty Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.embabel.sample.fridgetotable

import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.filter.CorsFilter

/**
 * Lets the Android app (`samples/fridge-to-table-android`) call the API. Its page is bundled in the app and served from
 * Capacitor's own origin, so its calls to this server are cross-origin.
 *
 * Only the Capacitor origins are admitted, and only on the API's paths (`/api/...`). A request from any other origin
 * gets no CORS headers, so a browser keeps another site's page from reading the answers. It isn't refused either: the
 * page's own requests can look cross-origin to the app behind an HTTPS proxy (`tailscale serve`, say: `https://` at the
 * proxy, `http://` here), and they need no CORS headers to work.
 */
@Configuration
class AppOrigins {

    @Bean
    fun appCorsFilter(): FilterRegistrationBean<CorsFilter> {
        val api = CorsConfiguration().apply {
            allowedOrigins = ORIGINS.toList()
            allowedMethods = listOf("GET", "POST")
            allowedHeaders = listOf(HttpHeaders.CONTENT_TYPE)
            maxAge = 3600
        }
        val filter = CorsFilter { request: HttpServletRequest ->
            api.takeIf { request.getHeader(HttpHeaders.ORIGIN) in ORIGINS && request.requestURI.startsWith(API) }
        }
        return FilterRegistrationBean(filter).apply { addUrlPatterns("$API*") }
    }

    companion object {
        /** Where Capacitor serves the app's page: `https://localhost` on Android, `capacitor://localhost` on iOS. */
        val ORIGINS = setOf("https://localhost", "capacitor://localhost")

        private const val API = "/api/"
    }
}
