export async function pick(ctx) {
  const worlds = await ctx.worlds.list()
  if (worlds.length === 0) {
    await ctx.ui.toast("这个实例还没有存档。")
    return
  }
  const previous = await ctx.storage.get("previous")
  const pool = worlds.length > 1 ? worlds.filter(w => w.id !== previous) : worlds
  const selected = pool[Math.floor(Math.random() * pool.length)]
  if (await ctx.worlds.requestPlay(selected.id)) {
    await ctx.storage.set("previous", selected.id)
  }
}
