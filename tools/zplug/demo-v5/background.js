export function activate(api) {
  for(const type of ['game.started','download.finished','version.changed']) {
    api.on(type,async ctx=>{
      const stats=await ctx.shared.get('stats') || {}
      const key=type==='game.started'?ctx.game:type
      stats[key]=(stats[key]||0)+1
      await ctx.shared.set('stats',stats)
      ctx.services.publish(stats)
    })
  }
  api.registerCommand('service', async ctx=>{
    const stats=await ctx.shared.get('stats') || {}
    await ctx.storage.set('total',(stats.java||0)+(stats.rust||0))
  })
}
