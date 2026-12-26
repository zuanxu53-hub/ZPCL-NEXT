/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 构建期注入的密钥。值来自 build.gradle.kts 的 buildConfigField，
 * 源码里不出现任何真实 client id（仓库不内置，见 .gitignore 的 .oauth_client_id.txt）。
 */
package dev.zpcl.nextlab

internal object BuildKeys {
    /**
     * 微软应用注册的客户端 ID。
     *
     * 没有配置时是空串：正版登录会明确报「未配置」而不是拿空串去请求、
     * 得到一个莫名其妙的 HTTP 400。离线登录完全不受影响。
     */
    val OAUTH_CLIENT_ID: String = BuildConfig.OAUTH_CLIENT_ID
}
