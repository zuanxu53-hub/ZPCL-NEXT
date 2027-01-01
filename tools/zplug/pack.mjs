// Node.js 22+; no npm dependencies. Build a signed or unsigned ZIP without evaluating plugin code.
import {readFileSync, writeFileSync, readdirSync, lstatSync} from 'node:fs'
import {join} from 'node:path'
import {crc32} from 'node:zlib'
import {createHash, createPrivateKey, createPublicKey, sign, generateKeyPairSync} from 'node:crypto'
const args = process.argv.slice(2)
const bundle = args.includes('--bundle')
const [source, file, signingKey] = args.filter(arg => arg !== '--bundle')
if (!file?.endsWith('.zplug')) throw Error('node pack.mjs demo output.zplug [private-key.pem]')
const manifest = readFileSync(join(source, 'plugin.json'))
const config = JSON.parse(manifest)
const v5 = [5, 6, 7].includes(config.api)
const web = config.api === 4 || v5
const entry = web ? 'index.html' : 'main.js'
const entries = new Map([['plugin.json',manifest],[entry,readFileSync(join(source,entry))]])
if (web && bundle) throw Error('Use --bundle for V1-V3 scripts only')
if (bundle) {
  const {build} = await import('esbuild')
  const result = await build({entryPoints:[join(source, 'main.js')], format:'esm', platform:'neutral',
    mainFields:['module','main'], bundle:true, write:false, target:'es2022', legalComments:'inline'})
  entries.set('main.js', Buffer.from(result.outputFiles[0].contents))
}
const script = entries.get(entry)
if (![1, 2, 3, 4, 5, 6, 7].includes(config.api) || config.entry !== entry || manifest.length > 8192 ||
    !script.length || script.length > 131072 || script.includes(0))
  throw Error('Expected API 1-7, plugin.json <= 8 KiB and entry <= 128 KiB')
const decoder = new TextDecoder('utf-8', {fatal: true})
decoder.decode(script)
const text = (s, max) => typeof s === 'string' && s.trim() && s.length <= max &&
  !/[\x00-\x1f\x7f-\x9f\u202a-\u202e\u2066-\u2069]/.test(s)
if (!text(config.id, 64) || !/^[a-z][a-z0-9_-]*(\.[a-z][a-z0-9_-]*)+$/.test(config.id) ||
    !text(config.name, 32) || !text(config.version, 20)) throw Error('Invalid id, name or version')
const slots = ['version.saves.actions']
const allowed = ['worlds.read', 'worlds.requestPlay']
if (config.api >= 2) {
  slots.push('home.cards', 'version.overview.actions', 'version.mods.actions', 'crash.actions', 'game.menu')
  allowed.push('mods.read', 'instance.read', 'crash.read')
}
if (config.api === 3 || v5) {
  slots.push('plugins.tools')
  const {events = [], files = [], imports = {}, provides = false, endpoint} = config
  const check = (items, allowed) => Array.isArray(items) && new Set(items).size === items.length &&
    items.every(i => allowed.includes(i))
  if (!check(events, ['launcher.started','game.started','game.exited','game.crashed','download.finished','timer.minute','version.changed']) ||
      !check(files, ['resourcepacks','shaderpacks','screenshots','schematics']) ||
      typeof provides !== 'boolean' || !imports || typeof imports !== 'object' || Array.isArray(imports) ||
      Object.keys(imports).length > 4 || Object.entries(imports).some(([id,pin]) =>
        id === config.id || !/^[a-z][a-z0-9_-]*(\.[a-z][a-z0-9_-]*)+$/.test(id) ||
        typeof pin !== 'string' || !/^[a-f0-9]{64}$/.test(pin))) throw Error('Invalid V3 extension declaration')
  if (endpoint !== undefined && (!text(endpoint,240) ||
      !/^https:\/\/[a-z0-9.-]+\.[a-z]{2,63}\/[a-zA-Z0-9/._~-]*$/.test(endpoint) ||
      new URL(endpoint).href !== endpoint)) throw Error('Expected fixed HTTPS endpoint')
}
if (v5) {
  allowed.push('http','files.pick','files.folder','worlds.backup','game.read')
  function add(path) {
    const file=join(source,path)
    const stat=lstatSync(file)
    if(stat.isSymbolicLink() || path.length>120) throw Error('Invalid resource '+path)
    if(stat.isDirectory()) {
      for(const name of readdirSync(file)) add(path+'/'+name)
      return
    }
    if(!stat.isFile() || !stat.size || stat.size>131072 || !/^(?:background\.js|main\.js|(?:pages|assets|libs|styles)\/(?:[a-zA-Z0-9_-]+\/)*[a-zA-Z0-9_-]+(?:\.[a-zA-Z0-9_-]+)*\.(?:js|css|html|png|jpg|webp|json|woff2))$/.test(path))
      throw Error('Invalid resource '+path)
    entries.set(path,readFileSync(file))
  }
  for(const name of readdirSync(source)) if(['main.js','background.js','pages','assets','libs','styles'].includes(name)) add(name)
  if (entries.size>62 || ((config.events || config.provides!==undefined) && !entries.has('background.js')) ||
      (config.permissions?.includes('http') && !config.endpoint)) throw Error('Invalid V5 resources or missing background.js/endpoint')
  if(entries.has('background.js')) decoder.decode(entries.get('background.js'))
}
if (web) {
  if(!v5) slots.splice(0,slots.length,'game.menu','plugins.tools')
  if(!v5) allowed.length = 0
  const prompt = config.startupPrompt
  if (prompt !== undefined && (config.api !== 6 || !prompt || Object.keys(prompt).length !== 4 ||
      !text(prompt.title,32) || !text(prompt.left,12) || !text(prompt.right,12) ||
      !Number.isInteger(prompt.count) || prompt.count < 1 || prompt.count > 10))
    throw Error('Invalid startupPrompt')
  const {links=[], onGameStart} = config
  if (onGameStart !== undefined && (!Number.isInteger(onGameStart) || onGameStart<0 || onGameStart>=links.length))
    throw Error('onGameStart must reference a declared link')
  if (Object.keys(config).some(k=>!['id','api','version','name','commands','permissions','links','entry','onGameStart','startupPrompt',...(v5?['settings','events','imports','provides','files','endpoint']:[])].includes(k)) ||
    !Array.isArray(links) || links.length>5 || links.some(link=>{
      if (!text(link,1024) || !/^https:\/\/[a-zA-Z0-9.-]+(?::443)?(?:[/?#]|$)/.test(link) || /[^\x21-\x7e]|[\\]/.test(link)) return true
      const u=new URL(link)
      return u.username || u.password || u.port
    })) throw Error('Unexpected V4 fields or invalid HTTPS links')
}
const dynamic=['navigation.tabs','settings.sidebar','home.widgets']
if(config.api>=6) slots.push(...dynamic)
const {commands, permissions = []} = config
const pageEvents = new Set(['launcher.started','game.started','game.exited','game.crashed','version.changed','download.finished'])
for (const command of commands ?? []) {
  if (command.triggers === undefined) continue
  if (config.api !== 7 || command.position !== 'plugins.tools' ||
      !Array.isArray(command.triggers) || !command.triggers.length ||
      !command.triggers.every(event => pageEvents.delete(event)))
    throw Error('Invalid or duplicate page trigger')
}
if (!Array.isArray(commands) || (!commands.length && !(config.api === 6 && config.startupPrompt)) || commands.length > (v5?12:5) ||
    new Set(commands.map(c => c.id)).size !== commands.length ||
    dynamic.some(slot=>commands.filter(c=>c.position===slot).length>1) ||
    commands.some(c => !text(c.id, 48) || !/^[A-Za-z_]\w*$/.test(c.id) ||
      !text(c.title,c.position==='navigation.tabs'?8:c.position==='settings.sidebar'?12:22) || !slots.includes(c.position) ||
      (c.subtitle!==undefined && (!v5 || !text(c.subtitle,60) ||
        !['home.cards','plugins.tools','version.overview.actions','home.widgets'].includes(c.position))))) throw Error('Invalid commands or position')
if (!Array.isArray(permissions) || permissions.some(p => !allowed.includes(p)) ||
    ((permissions.includes('worlds.requestPlay') || permissions.includes('worlds.backup')) && !permissions.includes('worlds.read')) ||
    (permissions.includes('crash.read') && !commands.some(c => c.position === 'crash.actions')))
  throw Error('Unsupported permission or missing dependency')
if (config.api >= 2 && 'settings' in config) {
  const fields = config.settings
  if (!Array.isArray(fields) || !fields.length || fields.length > 12 ||
      new Set(fields.map(f => f.id)).size !== fields.length) throw Error('Invalid settings')
  for (const {type, id, label, options, value} of fields) {
    if (!text(id, 32) || !/^[A-Za-z]\w*$/.test(id) || !text(label, 40) ||
        !['input','select','toggle'].includes(type) ||
        (type === 'input' && value !== undefined && (typeof value !== 'string' || value.length > 128 || /[\x00-\x1f\x7f-\x9f]/.test(value))) ||
        (type === 'toggle' && value !== undefined && typeof value !== 'boolean') ||
        (type === 'select' && (!Array.isArray(options) || options.length < 2 || options.length > 24 ||
          options.some(s => !text(s, 40)) || new Set(options).size !== options.length ||
          (value !== undefined && !options.includes(value))))) throw Error('Invalid field ' + id)
  }
}
if (signingKey) {
  const key = signingKey === '--one-time-demo'
    ? generateKeyPairSync('rsa', {modulusLength: 2048}).privateKey
    : createPrivateKey(readFileSync(signingKey))
  if (key.asymmetricKeyType !== 'rsa' || ![2048,3072,4096].includes(key.asymmetricKeyDetails.modulusLength))
    throw Error('Use a 2048, 3072 or 4096 bit RSA private key')
  const der = createPublicKey(key).export({type:'spki', format:'der'})
  const signed = v5 ? [...entries.keys()].filter(n=>n!=='plugin.json').sort().flatMap(n=>
    [Buffer.from(n),Buffer.from([0]),createHash('sha256').update(entries.get(n)).digest()]) : [script]
  entries.set('public.der', der)
  entries.set('signature.bin', sign('sha256', Buffer.concat([manifest, Buffer.from([0]), ...signed]), key))
  console.log('Public key SHA-256:', createHash('sha256').update(der).digest('hex'))
}
const body = [], directory = []
let offset = 0
for (const [path, bytes] of entries) {
  const name = Buffer.from(path)
  const header = Buffer.alloc(30)
  header.writeUInt32LE(0x04034b50)
  header.writeUInt16LE(20, 4)
  header.writeUInt16LE(0x21, 12)
  header.writeUInt32LE(crc32(bytes), 14)
  header.writeUInt32LE(bytes.length, 18)
  header.writeUInt32LE(bytes.length, 22)
  header.writeUInt16LE(name.length, 26)
  const central = Buffer.alloc(46)
  central.writeUInt32LE(0x02014b50)
  central.writeUInt16LE(20, 4)
  header.copy(central, 6, 4)
  central.writeUInt32LE(offset, 42)
  body.push(header, name, bytes)
  directory.push(central, name)
  offset += header.length + name.length + bytes.length
}
const central = Buffer.concat(directory)
const footer = Buffer.alloc(22)
footer.writeUInt32LE(0x06054b50)
footer.writeUInt16LE(entries.size, 8)
footer.writeUInt16LE(entries.size, 10)
footer.writeUInt32LE(central.length, 12)
footer.writeUInt32LE(offset, 16)
const zip=Buffer.concat([...body, central, footer])
if(zip.length > (v5?1048576:262144)) throw Error('Package too large')
writeFileSync(file,zip)
console.log(file, signingKey ? 'signed' : 'unsigned developer build')
