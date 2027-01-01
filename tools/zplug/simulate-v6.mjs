import {readFileSync,mkdtempSync,rmSync,writeFileSync} from 'node:fs'
import {tmpdir} from 'node:os'
import {join} from 'node:path'
import {fileURLToPath} from 'node:url'
import {spawnSync} from 'node:child_process'
import assert from 'node:assert/strict'
const source=fileURLToPath(new URL('./demo-v6/',import.meta.url))
const pack=fileURLToPath(new URL('./pack.mjs',import.meta.url))
const dir=mkdtempSync(join(tmpdir(),'zplug-v6-'))
try {
  const config=JSON.parse(readFileSync(join(source,'plugin.json')))
  const build=path=>spawnSync(process.execPath,[pack,path,join(dir,'test.zplug')]).status
  assert.equal(build(source),0)
  for (const position of ['home.widgets','settings.sidebar','navigation.tabs'])
    assert.equal(config.commands.filter(c=>c.position===position).length,1)
  writeFileSync(join(dir,'index.html'),'<html></html>')
  for (const invalid of [{...config,api:5},{...config,commands:[...config.commands,{...config.commands[0],id:'duplicate'}]}]){
    writeFileSync(join(dir,'plugin.json'),JSON.stringify(invalid))
    assert.notEqual(build(dir),0)
  }
  console.log('PASS V6: pack, slot positions, duplicate and legacy rejection')
}finally{rmSync(dir,{force:true,recursive:true})}
