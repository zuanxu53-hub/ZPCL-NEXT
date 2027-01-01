/** @param {import("../api").ExtensionApi} api */
export function activate(api) {
  api.registerCommand("dashboard", overview)
  api.registerCommand("summary", overview)
  api.registerCommand("recent", recent)
  api.registerCommand("filter", filter)
  api.registerCommand("counter", counter)
}

const heading = label => ({type: "heading", label})
const text = label => ({type: "text", label})
const button = (id, label) => ({type: "button", id, label})
const display = s => s.replace(/[\x00-\x1f\x7f-\x9f\u202a-\u202e\u2066-\u2069]/g, "�").trim() || "未命名"

/** @param {import("../api").ContextV2} ctx */
async function overview(ctx) {
  if (ctx.event?.action === "mods" || ctx.event?.action === "apply") return filter(ctx)
  const info = await ctx.instance.get()
  const mods = await ctx.mods.list()
  const worlds = await ctx.worlds.list()
  ctx.ui.render([
    heading(display(info.name).slice(0, 40)),
    text(display(info.version) + " · " + info.edition.toUpperCase() + " · " + info.memoryMiB + " MiB"),
    heading("游戏资源"),
    text("存档 " + worlds.length + " 个，模组 " + mods.length + " 个，已启用 " + mods.filter(m => m.enabled).length + " 个"),
    button("mods", "查看模组"),
    ...await worldItems(ctx, worlds)
  ])
}

async function recent(ctx) {
  ctx.ui.render(await worldItems(ctx, await ctx.worlds.list()))
}

async function worldItems(ctx, worlds) {
  if (ctx.event?.action.startsWith("play_")) {
    // Never resolve a previous click by the current sort order.
    const previous = await ctx.storage.get("recent")
    const id = previous?.[Number(ctx.event.action.slice(5))]
    if (!worlds.some(w => w.id === id)) await ctx.ui.toast("存档已变更，请重新选择")
    else if (await ctx.worlds.requestPlay(id)) await ctx.storage.set("last", id)
  }
  const last = await ctx.storage.get("last")
  const list = worlds.slice(0, Number(ctx.settings.limit))
  await ctx.storage.set("recent", list.map(w => w.id))
  return [heading("最近游玩"), ...(!list.length ? [text("当前实例还没有存档")] :
    list.map((w,i) => button("play_" + i, ((last === w.id ? "上次 · " : "") + display(w.name)).slice(0, 40))))]
}

async function filter(ctx) {
  const {keyword, enabledOnly} = ctx.event?.action === "apply" ? ctx.event.values : ctx.settings
  const all = await ctx.mods.list()
  const list = all.filter(m => (!enabledOnly || m.enabled) && m.name.toLowerCase().includes(keyword.trim().toLowerCase()))
  ctx.ui.render([
    {type:"input", id:"keyword", label:"模组名称", value:keyword},
    {type:"toggle", id:"enabledOnly", label:"只看已启用", value:enabledOnly},
    button("apply", "应用筛选"),
    heading("匹配 " + list.length + " / " + all.length),
    ...list.slice(0, 24).map(m => text((m.enabled ? "已启用 · " : "已停用 · ") + display(m.name))),
    ...(list.length > 24 ? [text("仅显示前 24 项，请缩小筛选范围")] : [])
  ])
}


async function counter(ctx) {
  let count = Number(await ctx.storage.get("count")) || 0
  if (ctx.event?.action === "plus") count++
  if (ctx.event?.action === "minus") count = Math.max(0, count - 1)
  await ctx.storage.set("count", count)
  ctx.ui.render([
    heading((ctx.game === "rust" ? "Rust" : "Java") + " · 当前计数 " + count),
    button("plus", "加一"), button("minus", "减一")
  ])
}
