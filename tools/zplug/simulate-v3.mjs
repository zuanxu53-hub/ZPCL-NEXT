// Only for the trusted SDK example. Node.js is not an isolation boundary.
import assert from "node:assert/strict"
import {readFileSync, existsSync} from "node:fs"
import vm from "node:vm"
import {activate} from "./demo-v3/main.js"

const local = new URL("bootstrap.js", import.meta.url)
const invoke = vm.runInThisContext(readFileSync(existsSync(local) ? local :
  new URL("../../app/src/main/assets/plugins/bootstrap.js", import.meta.url), "utf8"))
let shared = {}
async function run(args) {
  const input = {api:3, storage:{}, services:{}, files:{}, settings:{}, provides:true, shared, ...args}
  const result = JSON.parse(await invoke(activate, input))
  shared = result.shared
  return result
}
const started = await run({trigger:"game.started", at:1000, game:"java"})
assert.equal(started.exported.sessions, 1)
await run({trigger:"game.exited", at:121000, game:"java"})
await run({trigger:"download.finished", at:122000})
await run({trigger:"game.crashed", at:123000})
const home = await run({position:"home.cards", command:"home",
  files:{screenshots:[{name:"1.png",size:1048576}],resourcepacks:[],shaderpacks:[]}})
assert.ok(home.panel.some(x => x.label === "截图 1 个 · 1.0 MiB"))
assert.ok(home.panel.some(x => x.label === "累计 2 分钟 · 崩溃报告 1 份"))
assert.equal(shared.stats.downloads,1)
await invoke(api => api.on("timer.minute", async ctx => {
  assert.equal(ctx.ui,undefined)
  assert.equal(ctx.storage,undefined)
  assert.equal(ctx.services.read("dev.zpcl.journal").sessions,1)
  await assert.rejects(ctx.files.list("screenshots"))
  await assert.rejects(ctx.http.get())
  await assert.rejects(ctx.worlds.requestPlay("any"))
}), {api:3,trigger:"timer.minute",shared:{}, files:{},services:{"dev.zpcl.journal":started.exported}})
console.log("PASS V3: lifecycle, duration, file metadata, service snapshot, event restrictions")
