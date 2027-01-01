const pending=new Map(), listeners=new Map()
let serial=0
function call(method,params={}) {
  return new Promise((resolve,reject)=>{
    if(pending.size>=8) throw Error('Too many pending calls')
    const id=++serial, data='rpc:'+JSON.stringify({id,method,params})
    if(new Blob([data]).size>16384) throw Error('Request exceeds 16 KiB')
    pending.set(id,{resolve,reject})
    port.postMessage(data)
  })
}
port.onmessage=e=>{
  const msg=JSON.parse(e.data)
  if(msg.event) {
    for(const f of listeners.get(msg.event)||[]) Promise.resolve().then(()=>f(msg.data))
    return
  }
  const pair=pending.get(msg.id)
  if(!pair)return
  pending.delete(msg.id)
  if(msg.error)pair.reject(Error(msg.error));else pair.resolve(msg.data)
}
Object.assign(ctx,{
  slots:{current:ctx.position,...(ctx.api>=6?{
    list:()=>call('slotList'),
    register:id=>call('slotUpdate',{id,visible:true}),
    unregister:id=>call('slotUpdate',{id,visible:false}),
    update:(id,summary)=>call('slotUpdate',{id,summary})
  }:{})},
  events:{on(name,fn){
    if(!listeners.has(name))listeners.set(name,new Set())
    const set=listeners.get(name);set.add(fn);return ()=>set.delete(fn)
  }},
  permissions:{list:()=>call('permissions'),request:key=>call('request',{key}),revoke:key=>call('revoke',{key})},
  game:{edition:ctx.game,info:()=>call('info')},
  gameInfo:()=>call('info'),
  storage:{get:key=>call('get',{key}),set:(key,value)=>call('set',{key,value}),remove:key=>call('set',{key,value:null})},
  services:{read:id=>call('read',{id}),call:(id,args={})=>call('service',{id,args})},
  files:{pick:()=>call('pick'),folder:()=>call('folder'),read:name=>call('fileRead',{name}),
    write:(name,text)=>call('fileWrite',{name,text}),backup:name=>call('backup',{name})},
  worlds:{play:name=>call('play',{name})},
  http:{get:()=>call('http'),post:body=>call('post',{body}),download:()=>call('download')},
  system:{openLink:i=>window.ZPCL.openLink(i),openFile:name=>call('openFile',{name})},
  ui:{sidebar:(side,width=360)=>call('sidebar',{side,width}),alert:text=>call('alert',{text}),
    resize:(w,h)=>window.ZPCL.resize(w,h),fullscreen:()=>window.ZPCL.fullscreen(),close:()=>window.ZPCL.close(),
    page:name=>call('page',{name})}
})
