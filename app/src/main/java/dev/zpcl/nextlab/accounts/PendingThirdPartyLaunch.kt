/* SPDX-License-Identifier: GPL-3.0-or-later */
package dev.zpcl.nextlab

/**
 * 一次待完成的多角色第三方登录。
 *
 * 账号有多个角色时，认证已经成功、令牌也拿到了，只差「用哪个角色」；
 * 把这几项暂存起来，等用户在对话框里选完再继续，就不必让用户重输密码。
 */
internal data class PendingThirdPartyLaunch(
    val server: String,
    val email: String,
    val password: String,
    val remember: Boolean,
    val profile: UiProfile,
)
