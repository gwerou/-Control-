/*
 * Copyright 2026 Just L
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.justl.bluetoothremote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 版本更新检查：向 GitHub Releases 查询最新正式版，和当前安装版本比较。
 *
 * 只依赖 HttpURLConnection，不引入额外网络库；超时压得比较短（6 秒），
 * 网络不通时不至于让「关于」页卡住太久。
 */
object UpdateChecker {

    /** 项目主页，供「GitHub 仓库」按钮直接打开。 */
    const val REPO_URL = "https://github.com/zwerou/-Control-"

    private const val API_URL = "https://api.github.com/repos/zwerou/-Control-/releases/latest"
    private const val TIMEOUT_MS = 6000

    data class Release(
        /** 去掉 v 前缀的版本号，如 1.0.79 */
        val version: String,
        /** Release 页面地址 */
        val pageUrl: String,
        /** 安装包直链，没有附件时为 null */
        val apkUrl: String?
    )

    sealed class Result {
        /** 已是最新版本 */
        data class UpToDate(val version: String) : Result()

        /** 有新版本 */
        data class Available(val release: Release) : Result()

        /** 检查失败，message 用于界面提示 */
        data class Failed(val message: String) : Result()
    }

    suspend fun check(currentVersion: String): Result = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(API_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                requestMethod = "GET"
                // GitHub API 强制要求 User-Agent，缺了会直接 403
                setRequestProperty("User-Agent", "Control-Android")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                Result.Failed(if (code == 404) "仓库还没有发布版本" else "HTTP $code")
            } else {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name").trim().trimStart('v', 'V')
                if (tag.isBlank()) {
                    Result.Failed("版本信息解析失败")
                } else {
                    val page = json.optString("html_url").ifBlank { REPO_URL }
                    val apk = json.optJSONArray("assets")?.let { arr ->
                        (0 until arr.length())
                            .map { arr.getJSONObject(it) }
                            .firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) }
                            ?.optString("browser_download_url")
                            ?.takeIf { it.isNotBlank() }
                    }
                    if (compareVersion(tag, currentVersion) > 0) {
                        Result.Available(Release(tag, page, apk))
                    } else {
                        Result.UpToDate(tag)
                    }
                }
            }
        } catch (e: Exception) {
            Result.Failed(e.message ?: "网络不可用")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * 逐段比较版本号，返回 >0 表示 a 比 b 新。
     * 按数字段比而不是字符串比，避免 1.0.10 被判定为比 1.0.9 旧。
     */
    fun compareVersion(a: String, b: String): Int {
        fun parts(s: String): List<Int> =
            s.split('.', '-', '+', ' ').map { it.toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x - y
        }
        return 0
    }
}
