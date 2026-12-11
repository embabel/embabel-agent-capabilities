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

import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping

/**
 * The page's own addresses, besides `/`: the results page is `/results` in the page's router, so a reload there gets
 * the page too (which, with no run to show, goes to the start).
 */
@Controller
class PageController {

    @GetMapping("/results")
    fun results(): String = "forward:/index.html"
}
