const $=id=>document.getElementById(id)
const empty='还没有置顶坐标，打开坐标簿添加一个。'
let points=[],busy=false
function action(fn){return async e=>{
  e?.preventDefault()
  if(busy)return
  busy=true
  try{await fn()}catch(err){$('status').textContent=err.message}finally{busy=false}
}}
function button(text,fn){
 const b=document.createElement('button')
 b.textContent=text;b.onclick=action(fn);return b
}
function coordinates(point){return point.realm+'　X '+point.x+'　Y '+point.y+'　Z '+point.z}
async function save(next){
 if(next.length>50)throw Error('最多保存 50 个坐标，请先删除不需要的记录。')
 await ZPCL.storage.set('points',next)
 points=next;render()
 const p=points[0]
 await ZPCL.slots.update('pinned',p?p.label+'　·　'+coordinates(p):empty)
 $('status').textContent='已保存到本机。'
}
function render(){
 $('count').textContent='已保存（'+points.length+'）'
 $('list').replaceChildren()
 if(!points.length)$('list').textContent='填写上方坐标，保存后可在首页查看。'
 points.forEach((p,i)=>{
   const row=document.createElement('div'),info=document.createElement('div')
   const title=document.createElement('strong'),sub=document.createElement('small')
   row.className='item';title.textContent=(i?'':'置顶 · ')+p.label;sub.textContent=coordinates(p)
   info.append(title,sub);row.append(info)
   const rest=points.filter((_,j)=>j!==i)
   if(i)row.append(button('置顶',()=>save([p,...rest])))
   let confirm=false
   const del=button('删除',()=>{if(confirm)return save(rest);confirm=true;del.textContent='确认删除';setTimeout(()=>{confirm=false;del.textContent='删除'},3000)})
   row.append(del);$('list').append(row)
 })
}
async function settings(show){
 $('prefs').hidden=!show;$('book').hidden=show;$('toggle').textContent=show?'返回列表':'入口设置'
 if(!show)return
 const list=await ZPCL.slots.list()
 $('slots').replaceChildren()
 for(const item of list){
  const box=document.createElement('input'),label=document.createElement('label'),title=document.createElement('span')
  box.type='checkbox';box.checked=item.visible;box.disabled=!item.allowed
  title.textContent={nav:'顶栏 · 坐标',prefs:'设置 · 坐标簿设置',pinned:'首页 · 常用坐标'}[item.id]
  box.onchange=async()=>{
   box.disabled=true
   try{await (box.checked?ZPCL.slots.register(item.id):ZPCL.slots.unregister(item.id))}
   catch(e){box.checked=!box.checked;$('status').textContent=e.message}
   finally{box.disabled=false}
  }
  label.append(title,box);$('slots').append(label)
 }
}
for(const axis of ['x','y','z']){
 const field=document.createElement('input')
 field.id=axis;field.type='number';field.required=true;field.placeholder=axis.toUpperCase()
 field.setAttribute('aria-label',field.placeholder)
 field.min='-29999983';field.max='29999983';$('numbers').append(field)
}
addEventListener('zpclready',action(async()=>{
 points=await ZPCL.storage.get('points')||[]
 render()
 $('form').onsubmit=action(async()=>{
   const label=$('label').value.trim()
   if(!label)throw Error('请输入地点名称。')
   await save([{label,realm:$('realm').value,x:+$('x').value,y:+$('y').value,z:+$('z').value},...points])
   $('form').reset()
 })
 $('panel').onclick=action(()=>ZPCL.ui.sidebar('right',400))
 $('toggle').onclick=action(()=>settings($('prefs').hidden))
 await settings(ZPCL.command==='prefs')
}))
