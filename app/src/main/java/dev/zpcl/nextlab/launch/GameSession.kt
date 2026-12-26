/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 启动前的正版会话准备：必要时刷新令牌，并把刷新后的账号写回加密存储。
 *
 * 主进程负责验证及写回；:game 进程拿到 [LaunchSpec.microsoftAccountId] 后只从加密存储读取。
 */
package dev.zpcl.nextlab

import android.content.Context
import dev.zpcl.nextlab.MicrosoftLoginException.Reason
import java.util.concurrent.CancellationException

internal object GameSession {
    // SharedPreferences 的 commit 失败时仍可能更新进程内缓存；后续启动必须重新写盘。
    private var pendingCommit = false

    /** [refreshed] 为 true 时，新会话已经写入加密存储。 */
    class Ready(val account: MicrosoftAccount, val refreshed: Boolean)

    /** 主进程在 IO 线程调用；仅返回服务端已验证且可由游戏进程读取的会话。 */
    @Synchronized
    fun ensure(
        context: Context,
        accountId: String,
        force: Boolean = false,
        report: (String) -> Unit = {},
    ): Ready {
        val store = storage(Reason.ACCOUNT_READ_FAILED) { MicrosoftAccountStore(context) }
        val account = store.readAccountList().firstOrNull { it.id == accountId }
            ?: throw MicrosoftLoginException(Reason.ACCOUNT_REMOVED)

        if (!force && !account.needsRefresh()) {
            report("正在验证 Minecraft 登录状态…")
            if (MicrosoftAuth.validateAccessToken(account) && !account.needsRefresh()) {
                if (pendingCommit) {
                    report(MicrosoftLoginStep.SAVING.label)
                    val accounts = store.readAccountList()
                    if (accounts.firstOrNull { it.id == accountId } != account) {
                        throw MicrosoftLoginException(Reason.ACCOUNT_CHANGED)
                    }
                    save(store, accounts)
                }
                report("账号状态正常")
                return Ready(account, refreshed = false)
            }
        }

        report("正在刷新微软登录凭据…")
        val refreshed = MicrosoftAuth.renewAccount(account) { report(it.label) }
        report(MicrosoftLoginStep.SAVING.label)
        // 网络请求期间账号表可能有变化，不能用旧快照覆盖其他账号或恢复已删除的账号。
        val accounts = store.readAccountList()
        val current = accounts.firstOrNull { it.id == accountId }
            ?: throw MicrosoftLoginException(Reason.ACCOUNT_REMOVED)
        if (current != account) throw MicrosoftLoginException(Reason.ACCOUNT_CHANGED)
        if (refreshed.expiresAt <= System.currentTimeMillis()) {
            throw MicrosoftLoginException(Reason.CREDENTIALS_EXPIRED)
        }
        save(store, accounts.map { if (it.id == accountId) refreshed else it })
        return Ready(refreshed, refreshed = true)
    }

    private fun save(store: MicrosoftAccountStore, accounts: List<MicrosoftAccount>) {
        pendingCommit = true
        storage(Reason.ACCOUNT_SAVE_FAILED) {
            if (store.save(accounts, store.activeId) != null) throw MicrosoftLoginException(Reason.ACCOUNT_SAVE_FAILED)
        }
        pendingCommit = false
    }

    private fun MicrosoftAccountStore.readAccountList(): List<MicrosoftAccount> =
        storage(Reason.ACCOUNT_READ_FAILED) {
            load().also { if (lastError != null) throw MicrosoftLoginException(Reason.ACCOUNT_READ_FAILED) }
        }

    private inline fun <T> storage(reason: Reason, action: () -> T): T = try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (e: MicrosoftLoginException) {
        throw e
    } catch (_: Exception) {
        throw MicrosoftLoginException(reason)
    }

    /** 游戏进程只读账号，不执行网络验证或刷新。 */
    fun find(context: Context, accountId: String?): MicrosoftAccount? {
        if (accountId.isNullOrEmpty()) return null
        return runCatching { MicrosoftAccountStore(context).load().firstOrNull { it.id == accountId } }.getOrNull()
    }
}
