import assert from "node:assert/strict"
import { readFile } from "node:fs/promises"
import * as plugin from "./demo/main.js"

const manifest = JSON.parse(await readFile(new URL("./demo/plugin.json", import.meta.url), "utf8"))
const pick = plugin[manifest.commands[0].id]
const list = []
const state = new Map()
const messages = []
const requests = []
let confirmed = true
const ctx = {
  worlds: {
    list: async () => list.slice(),
    requestPlay: async id => {
      assert.ok(list.some(world => world.id === id))
      requests.push(id)
      return confirmed
    }
  },
  storage: {
    get: async key => state.get(key),
    set: async (key, value) => state.set(key, value)
  },
  ui: { toast: async text => messages.push(text) }
}
await pick(ctx)
assert.equal(messages.length, 1)
assert.equal(requests.length, 0)
list.push({ id: "a", name: "Doğa evi" })
await pick(ctx)
assert.equal(state.get("previous"), "a")
await pick(ctx)
assert.deepEqual(requests, ["a", "a"])
list.push({ id: "b", name: "新世界" })
confirmed = false
await pick(ctx)
assert.equal(requests.at(-1), "b")
assert.equal(state.get("previous"), "a")
confirmed = true
await pick(ctx)
assert.equal(state.get("previous"), "b")
list.push({ id: "c", name: "生存" })
for (let i = 0; i < 50; i++) {
  const before = state.get("previous")
  await pick(ctx)
  assert.notEqual(state.get("previous"), before)
}
console.log("PASS: empty, single, cancel, confirm, 50 non-repeating selections")
