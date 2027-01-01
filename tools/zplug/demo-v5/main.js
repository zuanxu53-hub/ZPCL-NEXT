const el=id=>document.getElementById(id)
function run(fn){return async()=>{el('status').textContent='';try{await fn()}catch(e){el('status').textContent=e.message}}}
function button(label,fn){
  const b=document.createElement('button')
  b.textContent=label;b.onclick=run(fn);return b
}
async function render(){
  const info=await ZPCL.gameInfo()
  const stats=info.shared.stats||{}
  const summary=await ZPCL.services.call(ZPCL.id)
  el('name').textContent=info.instance?.name||'游玩概览'
  el('stats').replaceChildren()
  for(const [name,count] of [['启动次数',summary.total],['Java',stats.java],['Rust',stats.rust],['下载完成',stats['download.finished']]]){
    const cell=document.createElement('div'),n=document.createElement('b')
    n.textContent=String(count||0);cell.append(name,n);el('stats').append(cell)
  }
  const runtime=Object.entries(info.sessions||{}).map(([key,ms])=>key+' 已运行 '+Math.floor(ms/60000)+' 分钟')
  el('note').textContent=info.instance?info.instance.version+' · '+info.instance.memoryMiB+' MiB · '+(info.mods||[]).length+' 个模组':
    runtime.join(' · ')||'记录从启用插件时开始，前往实例概览可备份存档。'
  el('saves').hidden=!info.worlds?.length
  el('rows').replaceChildren()
  for(const {folder} of info.worlds||[]){
    const r=document.createElement('div'),title=document.createElement('span')
    r.className='row';title.className='title';title.textContent=folder
    r.append(title,button('备份',async()=>{await ZPCL.files.backup(folder);el('status').textContent='已导出 '+folder}),
      button('进入',()=>ZPCL.worlds.play(folder)))
    el('rows').append(r)
  }
}
addEventListener('zpclready',run(async()=>{
  el('refresh').onclick=run(render)
  el('side').onclick=run(()=>ZPCL.ui.sidebar('right',400))
  el('save').onclick=run(async()=>{await ZPCL.storage.set('note',el('memo').value);el('status').textContent='已保存'})
  el('memo').value=await ZPCL.storage.get('note')||''
  ZPCL.events.on('download.finished',()=>setTimeout(run(render),500))
  await render()
}))
