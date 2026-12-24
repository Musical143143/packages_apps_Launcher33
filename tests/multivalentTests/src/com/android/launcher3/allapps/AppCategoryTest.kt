/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.launcher3.allapps

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.UserHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.launcher3.model.data.AppInfo
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppCategoryTest {

    private val me = UserHandle(0)
    private val now = System.currentTimeMillis()
    private val day = 24L * 60 * 60 * 1000

    private fun app(
        pkg: String,
        label: String,
        platformCategory: Int = ApplicationInfo.CATEGORY_UNDEFINED,
        installedAt: Long = 0,
        user: UserHandle = me,
    ) = AppInfo(ComponentName(pkg, "$pkg.Main"), label, user, Intent()).apply {
        appCategory = platformCategory
        firstInstallTime = installedAt
    }

    @Test
    fun resolvesByKeywordInPackageOrLabel() {
        assertEquals(AppCategory.SOCIAL, AppCategory.resolve(app("org.telegram.messenger", "Telegram")))
        assertEquals(AppCategory.SHOPPING_FOOD, AppCategory.resolve(app("com.flipkart.android", "Flipkart")))
        assertEquals(AppCategory.FINANCE, AppCategory.resolve(app("com.phonepe.app", "PhonePe")))
        assertEquals(AppCategory.TRAVEL, AppCategory.resolve(app("com.google.android.apps.maps", "Maps")))
        assertEquals(AppCategory.EDUCATION, AppCategory.resolve(app("com.google.android.apps.translate", "Translate")))
        assertEquals(AppCategory.TOOLS, AppCategory.resolve(app("com.android.settings", "Settings")))
    }

    @Test
    fun fallsBackToPlatformCategoryThenOther() {
        assertEquals(
            AppCategory.ENTERTAINMENT,
            AppCategory.resolve(app("com.x.racing", "Racer", ApplicationInfo.CATEGORY_GAME)),
        )
        assertEquals(
            AppCategory.OFFICE,
            AppCategory.resolve(app("com.x.plain", "Plain", ApplicationInfo.CATEGORY_PRODUCTIVITY)),
        )
        // An app with no platform category must not be swept into a category that happens to
        // share the same sentinel value.
        assertEquals(AppCategory.OTHER, AppCategory.resolve(app("com.mono.adapter", "Mono Adapter")))
    }

    @Test
    fun groupsInDisplayOrderSortedByLabel() {
        val groups = AppCategory.group(
            arrayOf(
                app("com.x.gpay", "GPay"),
                app("org.telegram.messenger", "Telegram"),
                app("com.example.b", "Beta", ApplicationInfo.CATEGORY_SOCIAL),
                app("com.example.a", "alpha", ApplicationInfo.CATEGORY_SOCIAL),
            ),
        )
        assertEquals(listOf(AppCategory.SOCIAL, AppCategory.FINANCE), groups.keys.toList())
        assertEquals(
            listOf("alpha", "Beta", "Telegram"),
            groups[AppCategory.SOCIAL]!!.map { it.title.toString() },
        )
    }

    @Test
    fun personalAppsExcludeWorkProfile() {
        val work = UserHandle(10)
        val personal = AppCategory.personalApps(
            arrayOf(app("com.a", "A"), app("com.work", "Work", user = work)),
            me,
        )
        assertEquals(1, personal.size)
        assertEquals("A", personal[0].title.toString())
    }

    @Test
    fun recentlyInstalledIsWithinWindowNewestFirstAndCapped() {
        val apps = arrayOf(
            app("com.old", "Old", installedAt = now - 30 * day),
            app("com.c", "C", installedAt = now - 3 * day),
            app("com.b", "B", installedAt = now - 1 * day),
            app("com.a", "A", installedAt = now - 2 * day),
            app("com.unknown", "Unknown", installedAt = 0),
        )
        val recent = AppCategory.recentlyInstalled(apps, now, 2)
        assertEquals(listOf("B", "A"), recent.map { it.title.toString() })
    }
}
