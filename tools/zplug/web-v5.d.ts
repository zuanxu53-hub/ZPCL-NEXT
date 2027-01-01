/** Reference this file instead of web.d.ts for api 5 pages. */
interface V5Info {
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
type V5HttpResponse = {status:number,text:string}
interface V5Host {
  readonly api:5
  readonly id:string
  readonly command:string
  readonly position:string
  readonly links:string[]
  readonly state:Record<string,unknown>
  save(value:Record<string,unknown>):void
  readonly slots:{current:string}
  game:{edition:"java"|"rust"|null,info():Promise<V5Info>}
  gameInfo():Promise<V5Info>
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
    get():Promise<V5HttpResponse>
    post(body:unknown):Promise<V5HttpResponse>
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
interface Window {readonly ZPCL?:V5Host}
interface WindowEventMap {zpclready:Event}
