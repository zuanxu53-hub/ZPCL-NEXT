// Run only the trusted SDK example. This Node test is not a sandbox.
import assert from "node:assert/strict"
import {readFileSync, existsSync} from "node:fs"
import vm from "node:vm"
import {activate} from "./demo-v2/main.js"

const local = new URL("bootstrap.js", import.meta.url)
const bootstrap = vm.runInThisContext(readFileSync(existsSync(local) ? local :
  new URL("../../app/src/main/assets/plugins/bootstrap.js", import.meta.url), "utf8"))
const manifest = JSON.parse(readFileSync(new URL("./demo-v2/plugin.json", import.meta.url), "utf8"))
const settings = {limit:"3", keyword:"", enabledOnly:false}
const worlds = [{id:"w1", name:"世界一", modified:100}, {id:"w2", name:"世界二", modified:50}]
const mods = [{name:"iris.jar", enabled:true, kind:"java"}, {name:"jade.jar", enabled:false, kind:"java"}]
const instance = {name:"测试", version:"26.3", memoryMiB:2048, edition:"java"}
const states = new Map()
let requested, approved = false
async function run(command, action, values = {}, game) {
  const position = manifest.commands.find(c => c.id === command).position
  const key = game || "instance"
  const output = JSON.parse(await bootstrap(activate, {
    api:2, settings, position, command, storage:states.get(key) || {},
    event:action ? {action, values} : null,
    ...(game ? {game} : {worlds, mods, instance, canPlay:true})
  }, i => { requested = worlds[i].id; return approved }))
  states.set(key, output.storage)
  return output.panel.map(item => item.label)
}
assert.ok((await run("dashboard")).includes("测试"))
assert.ok((await run("summary")).includes("世界二"))
assert.ok((await run("dashboard", "mods")).includes("匹配 2 / 2"))
assert.ok((await run("filter","apply",{keyword:"IRIS",enabledOnly:true})).includes("匹配 1 / 2"))
await run("recent")
worlds.reverse()
await run("recent","play_0")
assert.equal(requested,"w1")
assert.equal(states.get("instance").last, undefined)
approved = true
await run("recent","play_0")
assert.equal(states.get("instance").last, "w2")
assert.ok((await run("counter","plus",{},"java")).includes("Java · 当前计数 1"))
assert.ok((await run("counter",null,{},"rust")).includes("Rust · 当前计数 0"))
console.log("PASS: V2 registration, panel events, filters, save order, confirmation, separate counters")
