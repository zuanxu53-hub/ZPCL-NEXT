/** Reference this file instead of web.d.ts for api 6 pages. */
interface V6Info {
  sessions?: Record<string,number>
  instance?: {name:string,version:string,edition:string,memoryMiB:number}
  worlds?: {folder:string,modified:number}[]
  mods?: Record<string,unknown>[]
  crash?: string
  settings: Record<string,unknown>
  shared: Record<string,unknown>
  services: Record<string,unknown>
  files: Record<string,{name:string,size:number}[]>
}
type V6HttpResponse = {status:number,text:string}
interface V6Host {
  readonly api:6
  readonly id:string
  readonly command:string
  readonly position:string
  readonly links:string[]
  readonly state:Record<string,unknown>
  save(value:Record<string,unknown>):void
  readonly slots:{
    current:string
    list():Promise<Array<{id:string,position:"navigation.tabs"|"settings.sidebar"|"home.widgets",visible:boolean,allowed:boolean,summary:string}>>
    register(id:string):Promise<boolean>
    unregister(id:string):Promise<boolean>
    update(id:string,summary:string):Promise<boolean>
  }
  game:{edition:"java"|"rust"|null,info():Promise<V6Info>}
  gameInfo():Promise<V6Info>
  events:{on(name:string,fn:(data:Record<string,unknown>)=>void):()=>boolean}
  permissions:{
    list():Promise<{declared:string[],granted:string[],folder:boolean}>
    request(key:string):Promise<boolean>
    revoke(key?:string):Promise<boolean>
  }
  storage:{
    get(key:string):Promise<unknown>
    set(key:string,value:unknown):Promise<unknown>
    remove(key:string):Promise<null>
  }
  files:{
    pick():Promise<string>
    folder():Promise<boolean>
    read(name:string):Promise<string>
    write(name:string,text:string):Promise<boolean>
    backup(name:string):Promise<boolean>
  }
  worlds:{play(name:string):Promise<boolean>}
  services:{
    read(id:string):Promise<unknown>
    call(id:string,args?:Record<string,unknown>):Promise<Record<string,unknown>>
  }
  http:{
    get():Promise<V6HttpResponse>
    post(body:unknown):Promise<V6HttpResponse>
    download():Promise<number>
  }
  ui:{
    page(name:string):Promise<string>
    sidebar(side:"left"|"right",width?:number):Promise<boolean>
    alert(text:string):Promise<boolean>
    resize(width:number,height:number):void
    fullscreen():void
    close():void
  }
  system:{openLink(index:number):void, openFile(name:string):Promise<boolean>}
  openLink(index:number):void
  resize(width:number,height:number):void
  fullscreen():void
  close():void
}
interface Window {readonly ZPCL?:V6Host}
interface WindowEventMap {zpclready:Event}
