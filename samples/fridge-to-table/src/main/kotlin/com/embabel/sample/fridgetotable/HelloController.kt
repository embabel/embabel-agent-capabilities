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

import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.info.BuildProperties
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/**
 * `GET /api/hello` says which app this is, and its version. The Android app's server address screen calls it to test an
 * address: an answer without [Hello.APP] is some other server. It is on the API's paths, so the app's origin may read it.
 */
@RestController
class HelloController(build: ObjectProvider<BuildProperties>) {

    private val hello = Hello(Hello.APP, build.ifAvailable?.version)

    @GetMapping("/api/hello")
    fun hello(): Hello = hello
}

/** Which app answered: always [APP] here, and the version it was built as (null when run without a build's info). */
data class Hello(val app: String, val version: String?) {
    companion object {
        const val APP = "fridge-to-table"
    }
}
