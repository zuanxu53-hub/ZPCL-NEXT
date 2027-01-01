/** @param {import("../api").ExtensionApiV3} api */
export function activate(api) {
  for (const event of ["game.started","game.exited","download.finished","game.crashed"])
    api.on(event, update)
  for (const id of ["report","home","stats"]) api.registerCommand(id, show)
}

async function update(ctx) {
  const stats = await ctx.shared.get("stats") || {}
  const {name, at} = ctx.trigger
  if (name === "game.started") {
    stats[ctx.game] = (stats[ctx.game] || 0) + 1
    stats["start_" + ctx.game] = at
  }
  if (name === "game.exited") {
    const key = "start_" + ctx.game
    if (stats[key]) stats.elapsed = (stats.elapsed || 0) + Math.max(0, at - stats[key])
    delete stats[key]
  }
  if (name === "download.finished") stats.downloads = (stats.downloads || 0) + 1
  if (name === "game.crashed") stats.crashes = (stats.crashes || 0) + 1
  await ctx.shared.set("stats", stats)
  ctx.services.publish({sessions:(stats.java || 0) + (stats.rust || 0)})
  ctx.log(name)
}

async function show(ctx) {
  const stats = await ctx.shared.get("stats") || {}
  const items = [
    {type:"heading", label:"启动次数"},
    {type:"text", label:"Java " + (stats.java || 0) + " 次 · Rust " + (stats.rust || 0) + " 次"},
    {type:"heading", label:"已结束的游戏"},
    {type:"text", label:"累计 " + Math.floor((stats.elapsed || 0)/60000) + " 分钟 · 崩溃报告 " + (stats.crashes || 0) + " 份"},
    {type:"text", label:"已完成下载 " + (stats.downloads || 0) + " 次"}
  ]
  if (ctx.position === "home.cards") {
    items.push({type:"heading",label:"当前实例 · 每类最多统计 100 个文件"})
    for (const [folder,label] of [["screenshots","截图"],["resourcepacks","资源包"],["shaderpacks","光影包"]]) {
      const files = await ctx.files.list(folder)
      items.push({type:"text",label:label + " " + files.length + " 个 · " + (files.reduce((n,f)=>n+f.size,0)/1048576).toFixed(1) + " MiB"})
    }
  }
  items.push({type:"button",id:"refresh",label:"刷新统计"})
  ctx.ui.render(items)
}