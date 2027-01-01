/** ZPCL NEXT plugin API 1 and 2. World IDs are scoped to this instance. */
export interface World {
  id: string
  name: string
  /** Modification time of level.dat, in milliseconds since Unix epoch. */
  modified: number
}

export type Json = boolean | null | number | string | Json[] | { [key: string]: Json }

export interface Context {
  worlds: {
    /** Requires worlds.read. Newest first, up to 500. */
    list(): Promise<World[]>
    /** Also requires worlds.requestPlay. One attempt per command. */
    requestPlay(id: string): Promise<boolean>
  }
  storage: {
    get(key: string): Promise<Json | undefined>
    set(key: string, value: Json): Promise<void>
  }
  ui: { toast(text: string): Promise<void> }
}

export type Command = (ctx: Context) => Promise<void> | void


export type Position = "home.cards" | "version.overview.actions" | "version.mods.actions" | "version.saves.actions" | "crash.actions" | "game.menu" | "plugins.tools"
export type Field =
  | { type: "input"; id: string; label: string; value?: string }
  | { type: "toggle"; id: string; label: string; value?: boolean }
  | { type: "select"; id: string; label: string; options: string[]; value?: string }
export type Item = Field | { type: "heading" | "text"; label: string } | { type: "button"; id: string; label: string }
export interface ContextV2 extends Context {
  readonly position: Position
  readonly game?: "java" | "rust"
  readonly event: null | { action: string; values: Record<string, string | boolean> }
  readonly settings: Readonly<Record<string, string | boolean>>
  ui: Context["ui"] & { render(items: Item[]): void }
  /** instance.read, unavailable on crash.actions. */
  instance: { get(): Promise<{name: string; version: string; memoryMiB: number; edition: "rust" | "java"}> }
  /** mods.read, up to 500 entries. */
  mods: { list(): Promise<{name: string; enabled: boolean; kind: "java" | "native" | "content"}[]> }
  /** crash.read, only on crash.actions. */
  crash: { summary(): Promise<string> }
}

export interface ExtensionApi {
  registerCommand(id: string, handler: (ctx: ContextV2) => void | Promise<void>): void
}
export type Activate = (api: ExtensionApi) => void | Promise<void>

export type Trigger = "launcher.started" | "game.started" | "game.exited" | "download.finished" | "game.crashed" | "timer.minute"
export type Folder = "screenshots" | "resourcepacks" | "shaderpacks" | "schematics"
interface SharedApi {
  shared: Context["storage"]
  services: {
    read(pluginId: string): Record<string, Json> | undefined
    publish(snapshot: Record<string, Json>): void
  }
  log(text: string): void
}
export interface ContextV3 extends ContextV2, SharedApi {
  trigger: null
  files: { list(folder: Folder): Promise<Array<{name:string; size:number}>> }
  http: { get(): Promise<{status:number; text:string}> }
}
export interface EventContext extends SharedApi {
  trigger: { name: Trigger; at: number }
  position: "lifecycle"
  game?: "java" | "rust"
  settings: ContextV2["settings"]
}
export interface ExtensionApiV3 {
  registerCommand(id: string, handler: (ctx: ContextV3) => void | Promise<void>): void
  on(name: Trigger, handler: (ctx: EventContext) => void | Promise<void>): void
}
