// Run from the repository root with node --test docs/ui-prototype/tests/prototype.test.cjs
const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')

const dir = path.join(__dirname, '..')
const text = file => fs.readFileSync(path.join(dir, file), 'utf8')
const html = text('index.html')
const scripts = [...html.matchAll(/<script src="([^"]+)"/g)].map(m=>m[1])
const flags = {stopped:false, fault:false}

function demo(saved, customize) {
  const scope = vm.createContext({structuredClone, document:{querySelector:()=>null}})
  for (const file of scripts) vm.runInContext(text(file),scope,{filename:file})
  customize?.(scope)
  const kit = scope.createKit(scope.terminalIcons())
  const catalog = kit.freeze(scope.createDemoCatalog(scope.itemArt()))
  const prefs = {read:()=>structuredClone(saved),save:v=>{saved=structuredClone(v)},child:()=>({read(){},save(){}})}
  const factory = (freeze,p)=>scope.createCraftingDemo(freeze,p,catalog.items,catalog.resolve)
  const plugin = scope.craftingPlugin(catalog.draw,factory,scope.furnaceSchematic)
  let handle = plugin.install(kit,prefs)
  const read = ()=>handle.read(flags)
  const act = (action,state=flags)=>handle.command(action.split(':'),state)
  const page = id=>handle.nav.find(e=>e.id===id).draw(read())
  return {scope,kit,catalog,read,act,page,profile:()=>prefs.read(),
    preview:()=>handle.dialog(read(),'review').body,
    remount(){handle.suspend('停用');handle=plugin.install(kit,prefs)},
    warehouse(){
      // Minimal targets for the actual warehouse bind/filter handlers. No layout engine.
      const grid={querySelector:()=>({offsetTop:0,offsetHeight:0}),clientHeight:400}
      const fields={'.warehouse':{},'.stock-grid':grid,'.wh-query input':{},
        '.stock-details':{},'.stock-total':{},'.stock-hover':{}}
      const buttons=[...page('warehouse').matchAll(/data-filter="(\w+)"/g)].map(m=>({
        dataset:{filter:m[1]},classList:{toggle(){}}
      }))
      handle.afterDraw({querySelector:k=>fields[k],querySelectorAll:k=>k==='[data-filter]'?buttons:[{},{}]},read())
      return {details:()=>fields['.stock-details'].innerHTML,
        filter:key=>buttons.find(b=>b.dataset.filter===key).onclick(),
        keys:()=>[...grid.innerHTML.matchAll(/data-key="([^"]+)"/g)].map(m=>m[1])}
    }}
}

test('离线入口、样式资源、复杂示例拓扑和图标完整',()=>{
  new vm.Script(html.match(/<script>([\s\S]+?)<\/script>/)[1])
  for (const [,file] of html.matchAll(/<link rel="stylesheet" href="([^"]+)"/g)) {
    for (const [,url] of text(file).matchAll(/url\(([^)]+)\)/g))
      assert.ok(fs.statSync(path.join(dir,path.dirname(file),url)).isFile())
  }
  const {scope,kit,catalog,read,page,act}=demo()
  const sample=scope.createSampleTree(kit.freeze)
  assert.equal(sample.nodes.length,254)
  assert.equal(sample.depth,36)
  assert.equal(sample.nodes.reduce((n,item)=>n+item.children.length,0),253)
  assert.equal(sample.shortages.length,6)
  assert.equal(sample.seconds,2159)
  assert.equal(sample.energy,28491360)
  for(const item of [...sample.nodes,...catalog.items]) assert.doesNotMatch(catalog.draw(item.key),/undefined/)
  assert.doesNotMatch(page('terminal'),/data-act=":(preview|submit)"/)
  const count=read().orders.length
  for (const cmd of ['preview','submit']) assert.match(act(cmd).message,/仅供浏览/)
  assert.equal(read().orders.length,count)
})

test('仓库的标题、筛选、缺口和补缺操作跟随复杂示例或普通计划',()=>{
  const {page,act,warehouse,read}=demo()
  assert.match(page('warehouse'),/量子阵列主机 × 1/)
  assert.doesNotMatch(page('warehouse'),/本单用料/)
  const large=warehouse()
  large.filter('missing')
  assert.deepEqual(large.keys().sort(),['dust','ore-11','ore-8','ore-9','plate-15','rod-2'])
  assert.match(large.details(),/示例需求.*64 件[\s\S]*示例缺口.*40 件/)
  assert.doesNotMatch(large.details(),/:plan:/)
  act('sample:close')
  const normal=warehouse()
  assert.equal(normal.keys().length,Object.keys(read().stock).length)
  assert.match(page('warehouse'),/进阶电路 × 8/)
  normal.filter('missing')
  assert.deepEqual(normal.keys(),['dust'])
  assert.match(normal.details(),/本单需求.*32 件[\s\S]*:plan:dust:8/)
  normal.filter('need')
  act('sample:open')
  assert.equal(warehouse().keys().length,Object.keys(read().stock).length)
  act('inspect:ore-11')
  assert.match(warehouse().details(),/示例需求.*80 件[\s\S]*示例缺口.*32 件/)
  warehouse().filter('missing')
  act('drop:advanced')
  assert.equal(warehouse().keys().length,Object.keys(read().stock).length)
})

test('8 件进阶电路缺 8 份红石粉，最大 6 件，复核后仅提交一次，停用重装不续跑',()=>{
  const {act,read,preview,remount}=demo()
  act('sample:close')
  assert.equal(read().qty,8)
  assert.equal(read().missing[0].lack,8)
  assert.equal(read().max,6)
  act('preview')
  assert.doesNotMatch(preview(),/:submit/)
  act('max')
  assert.equal(read().qty,6)
  assert.equal(read().missing.length,0)
  assert.equal(act('submit').open,'review')
  act('preview')
  assert.match(preview(),/:submit/)
  assert.equal(act('submit').page,'queue')
  assert.equal(act('submit').open,'review')
  assert.equal(read().orders[0].count,6)
  assert.equal(read().orders[0].id,144)
  remount()
  assert.ok(read().live.every(o=>o.state==='已暂停'))
  assert.match(act('order:144:run',{stopped:true}).event[1],/G01/)
  assert.match(act('order:144:run',{fault:true}).event[1],/G02/)
  act('order:144:run')
  assert.equal(read().orders[0].gen,2)
  assert.equal(read().orders[0].state,'运行中')
})

test('同名组装机按工序选电压，指定 LV 后阻止 MV 预览提交',()=>{
  const {read,act,preview}=demo()
  for(let i=0;i<20;i++){
    act('target:generator-'+i)
    const v=read()
    const station=v.devices.entries.find(d=>d.id===v.tree.machineId)
    assert.ok(station.chosen && station.voltage>=v.choices[v.target][0].eu)
  }
  act('target:generator-1')
  act('qty:1')
  act('preview')
  assert.match(preview(),/:submit/)
  act('device:visit:station-组装机-1')
  act('device:prefer:station-组装机-1')
  act('preview')
  assert.match(preview(),/电压不足.*96 EU\/t/)
  assert.doesNotMatch(preview(),/:submit/)
  assert.equal(act('submit').open,'review')
  act('device:auto:station-组装机-1')
  act('preview')
  assert.equal(act('submit').page,'queue')
  assert.equal(read().orders[0].device,'组装机 02')
})

test('同一实例先高负载后低负载，后一步不能覆盖先前的电压拒绝',()=>{
  const {read,act}=demo({devices:{preferred:{组装机:'station-组装机-1'}}},scope=>{
    // Only this fixture uses the same assembler for a 96 EU/t step followed by 8 EU/t.
    const install=scope.deviceDemo
    scope.deviceDemo=(stores,goals,...rest)=>{
      const devices=install(stores,goals,...rest)
      Object.assign(goals.circuit[0],{eu:96,tier:'MV',voltage:128})
      return devices
    }
  })
  act('sample:close')
  act('max')
  const {tree}=read()
  assert.equal(tree.children[0].machineId,tree.children[2].machineId)
  assert.match(tree.blocked,/电压不足/)
  assert.equal(read().resources.find(r=>r.id===tree.children[0].machineId).eu,96)
  assert.match(act('order:142:run').message,/电压不足/)
  act('preview')
  assert.equal(act('submit').open,'review')
})

test('旧档同名机序号不变，新登记的同型机重载后保留电压和指定实例',()=>{
  const {read,act,profile}=demo({devices:{additions:[{kind:'single',model:'组装机'}],
    preferred:{组装机:'station-组装机-3'}}})
  assert.equal(read().tree.children[0].machineId,'station-组装机-3')
  act('target:generator-1')
  assert.match(read().tree.blocked,/电压不足/)
  act('device:visit:station-组装机-2')
  act('device:register:station-组装机-4')
  act('device:prefer:station-组装机-4')
  const restored=demo(profile())
  restored.act('target:generator-1')
  assert.equal(restored.read().tree.machineId,'station-组装机-4')
  assert.equal(restored.read().tree.blocked,'')
})

test('无效绑定、过期钉选和不完整的仓储授权不会破坏启动或开放供料',()=>{
  const {read}=demo({pinned:{advanced:1,circuit:99},devices:{
    entries:{'furnace-1':{bindings:[null,{},false]},'box-1':{},chest:{access:'unknown'}},
    additions:[null,{kind:'storage'}],preferred:{组装机:'不存在'}}})
  const v=read()
  assert.equal(v.tree.index,0)
  assert.equal(v.devices.active.bound.length,0)
  assert.equal(v.stock.raw.available,0)
  assert.equal(v.devices.entries.find(d=>d.id==='box-1').access,'view')
})

test('持久排除组装机后仍有可推进的独立订单，工作台入口选中工作台路线',()=>{
  const {act,profile}=demo()
  for(const id of ['station-组装机-1','station-组装机-2']){
    act('device:visit:'+id)
    act('device:include:'+id)
  }
  const restored=demo(profile())
  assert.match(restored.page('queue'),/:order:139:step/)
  restored.act('device:visit:station-工作台-1')
  const action=restored.page('binding').match(/data-act=":(target:[^"]+)"/)[1]
  restored.act(action)
  assert.equal(restored.read().tree.machine,'工作台')
})
