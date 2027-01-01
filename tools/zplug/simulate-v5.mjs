// Standalone check of the background event and service contract.
import {readFileSync} from 'node:fs'
import {runInThisContext} from 'node:vm'
import {strict as assert} from 'node:assert'
import {activate} from './demo-v5/background.js'
const bootstrap=runInThisContext(readFileSync(new URL('./bootstrap.js',import.meta.url),'utf8'))
const input={api:3,settings:{},storage:{},shared:{},services:{},files:{},provides:true}
for(const game of ['java','rust','java']){
  const out=JSON.parse(await bootstrap(activate,{...input,trigger:'game.started',position:'lifecycle',game},()=>false))
  input.shared=out.shared
}
const out=JSON.parse(await bootstrap(activate,{...input,position:'service',command:'service',event:{action:'test.reader',values:{}}},()=>false))
assert.equal(out.storage.total,3)
assert.equal(out.shared.stats.java,2)
assert.equal(out.shared.stats.rust,1)
console.log('PASS V5: Java, Rust, shared state, service')
