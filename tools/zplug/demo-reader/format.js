export function format(stats) {
  return stats ? "已记录 " + stats.sessions + " 次游戏启动" : "暂无读数。请启用配套的游玩手账并启动一次游戏。"
}