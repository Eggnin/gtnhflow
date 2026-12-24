// UI fixtures only. These simplified ratios are not GTNH recipe data.
function createCraftingDemo(freeze, prefs, items, resolve) {
  const names=Object.fromEntries(items.map(({key,name})=>[key,name]))
  const ratings=[['手动',0],['LV',32],['MV',128],['HV',512]]
  const route = (name, seconds, eu, inputs, reason='') => {
    const [tier,voltage]=ratings.find(([,limit])=>eu<=limit)
    return {name,seconds,eu,inputs,reason,tier,voltage}
  }
  const {stores,stock,targetRoutes}=resourceDemo(items,resolve,route)
  const routes = {
    advanced:[
      route('电路组装机',12,96,{circuit:1,alloy:1,cable:2}),
      route('精密组装机',6,480,{},'缺少 HV 精密组装机，当前最高电压为 MV')
    ],
    circuit:[
      route('组装机',8,24,{raw:1,resistor:2}),
      route('工作台',12,0,{raw:1,resistor:3}),
      route('拆解机',6,24,{},'成品回收会引入循环依赖')
    ],
    alloy:[
      route('合金炉',10,16,{dust:4,copper:1}),
      route('感应炉',6,128,{},'未找到可用的感应炉')
    ],
    cable:[
      route('组装机',3,8,{wire:1,rubber:1}),
      route('工作台',3,0,{wire:1,rubber:1})
    ],
    aluminium:[route('电力高炉',20,120,{powder:1})]
  }
  const goals={...routes}
  for (const [id,spec] of Object.entries(targetRoutes)) goals[id]=[spec]
  const saved = prefs.read() || {}
  const pinned = Object.fromEntries(Object.entries(saved.pinned || {}).filter(
    ([id,i])=>Object.hasOwn(goals,id) && Number.isInteger(i) && goals[id][i]?.reason===''))
  const selected = {...pinned}
  const devices=deviceDemo(stores,goals,saved.devices,saved.bound)
  const save = ()=>prefs.save({pinned,devices:devices.profile()})
  let target='advanced', qty=8, table=false, compact=false, onlyMissing=false
  let inspected='dust', previous
  let orderId=143, version=0, pendingReview, mountedBefore=false
  const orders = [
    {id:142,item:'circuit',count:32,done:20,state:'运行中',gen:1},
    {id:143,item:'cable',count:16,done:0,state:'排队中',gen:1},
    {id:140,item:'wire',count:24,done:0,state:'排队中',gen:1},
    {id:139,item:'alloy',count:6,done:0,state:'排队中',gen:1},
    {id:138,item:'resistor',count:12,done:0,state:'排队中',gen:1},
    {id:137,item:'raw',count:4,done:0,state:'排队中',gen:1},
    {id:141,item:'alloy',count:8,done:3,state:'已取消',gen:1}
  ]
  const live = o=>['排队中','运行中','已暂停'].includes(o.state)
  function plan(id, amount, overrides={}) {
    const bill = new Map(), resources = new Map()
    let blocked
    const requireDevice=entry=>{
      // Keep the first rejection and the highest load for each instance on resume.
      if (entry.issue && !blocked) blocked=entry
      const eu=Math.max(resources.get(entry.id)?.eu??0,entry.eu)
      resources.set(entry.id,{id:entry.id,eu})
      return entry
    }

    let seconds = 0, energy = 0
    function visit(key,n) {
      const options = key===id ? goals[key] : routes[id] && routes[key]
      if (!options) {
        const total = n + (bill.get(key)?.need || 0)
        const {store}=stock[key]
        const source=requireDevice(devices.get(store))
        const qty=source.issue?0:stock[key].qty
        bill.set(key,{key,stock:qty,store,need:total,lack:Math.max(0,total-qty)})
        return {key,n,stock:qty,lack:bill.get(key).lack,children:[]}
      }
      const index = overrides[key] ?? selected[key] ?? 0
      const spec = options[index]
      const machine=requireDevice(devices.station(spec))
      seconds += spec.seconds*n
      energy += spec.seconds*n*20*spec.eu
      const children = Object.entries(spec.inputs).map(([k,v])=>visit(k,v*n))
      return {key,n,children,machine:spec.name,index,choices:options.filter(r=>!r.reason).length,
        machineId:machine.id,device:machine.name,blocked:machine.issue,pinned:index===pinned[key]}
    }
    const tree=visit(id,amount)
    const rows=[...bill.values()]
    const missing=rows.filter(r=>r.lack)
    const max=Math.min(64,...rows.map(r=>Math.floor(r.stock/(r.need/amount))))
    if (blocked) tree.blocked=blocked.issue
    return {tree,rows,missing,seconds,energy,max,resources:[...resources.values()],blockId:blocked?.id}
  }

  for (const o of orders) {
    const initial=plan(o.item,o.count)
    o.resources=initial.resources
    if (live(o) && initial.tree.blocked) o.state='已暂停'
  }
  // A persisted exclusion may have paused the initial running example.
  schedule()

  function read(flags) {
    const result=plan(target,qty)
    const tier=Object.fromEntries(Object.entries(goals).map(([key,list])=>[key,list[selected[key]??0].tier]))
    const choices = Object.fromEntries(Object.entries(goals).map(([key,list])=>[key,list.map((r,i)=>{
      if (list.length===1 && key!==target) return {...r,index:i,selected:true,pin:i===pinned[key]}
      const alt=!r.reason && plan(target,qty,{[key]:i})
      return {...r,index:i,selected:i===(selected[key]??0),pin:i===pinned[key],missing:alt?.missing?.length}
    })]))
    const warehouse=Object.fromEntries(Object.entries(stock).map(([k,item])=>{
      const {issue}=devices.get(item.store)
      return [k,{...item,issue,available:issue?0:item.qty}]
    }))
    const queue=orders.map(o=>({...o,blocked:live(o)?devices.blocked(o.resources):''}))
    return freeze(structuredClone({...result,target,qty,previous,table,compact,onlyMissing,names,tier,choices,stores,stock:warehouse,inspected,
      devices:devices.snapshot(result.resources),orders:queue,live:queue.filter(live),flags,version}))
  }
  function pauseAll() {
    orders.filter(live).forEach(o=>{o.state='已暂停'})
    pendingReview=undefined
  }
  function unavailable(flags) {
    if (flags.stopped) return {message:'已急停，请先复位',event:['GATE_REJECT','G01 · EMERGENCY_STOPPED']}
    if (flags.fault) return {message:'黑匣子故障，暂停接纳新动作',event:['GATE_REJECT','G02 · DIAGNOSTICS_DEGRADED']}
  }
  function schedule() {
    if (!orders.some(o=>o.state==='运行中')) {
      const first = orders.filter(o=>o.state==='排队中').at(-1)
      if (first) first.state='运行中'
    }
  }
  function command([op,key,arg,port],flags) {
    const setQuantity=n=>{qty=Math.max(1,Math.min(64,Math.round(n)||1)); version++; onlyMissing=false}
    switch(op) {
      case 'inspect': case 'look':
        if (Object.hasOwn(stock,key)) {
          inspected=key
          return {page:'warehouse'}
        }
        return {message:'模拟仓库里未找到该物品',local:true}
      case 'previous':
        if (previous) {
          target=previous.target
          setQuantity(previous.qty)
          previous=undefined
          pendingReview=undefined
          table=false
          return {page:'terminal',scrollTop:true}
        }
        break
      case 'target': case 'drop': case 'plan':
        if (!Object.hasOwn(goals,key)) {
          return {message:`${names[key]||'该物品'}没有可用的演示配方，已保留原计划`,
            event:['TASK_LIFECYCLE','预览未展开 · 无可用路线'],local:true}
        }
        if (op==='target' && arg!==undefined) {
          const index=Number(arg)
          if (!Number.isInteger(index) || goals[key][index]?.reason!=='') return {message:'设备示例路线不可用'}
          selected[key]=index
        }
        previous=op==='plan' && key!==target ? {target,qty} : undefined
        target=key
        setQuantity(op==='target'?8:op==='plan'?+arg:qty)
        table=false
        compact=false
        pendingReview=undefined
        return {page:'terminal',scrollTop:true}
      case 'qty': setQuantity(+key); break
      case 'max': {
        const max=plan(target,qty).max
        if (!max) return {message:'当前没有可用的库存来源'}
        setQuantity(max); return {close:true}
      }
      case 'table': table=key==='yes'; break
      case 'compact': compact=!compact; break
      case 'filter': onlyMissing=!onlyMissing; break
      case 'select': case 'pin': {
        const index=+arg
        if (goals[key]?.[index]?.reason!=='') return {message:'硬条件不满足，无法选用'}
        selected[key]=index
        if (op==='pin' && pinned[key]!==index) pinned[key]=index
        else delete pinned[key]
        save()
        version++
        return {close:true,message:pinned[key]===index?'路线已钉选到模拟档案':'已更新路线和物料需求'}
      }
      case 'unpin':
        Object.keys(pinned).forEach(k=>delete pinned[k]); save()
        return {message:'已清除档案偏好，保留本次选择'}
      case 'preview': pendingReview=version; return {open:'review'}
      case 'submit': {
        const blocked=unavailable(flags)
        if (blocked) return blocked
        const result=plan(target,qty)
        if (pendingReview!==version || result.missing.length || result.tree.blocked)
          return {open:'review',message:'条件已变化，请重新预览',event:['TASK_LIFECYCLE','提交前复核未通过']}
        pendingReview=undefined
        orders.unshift({id:++orderId,item:target,count:qty,done:0,state:'排队中',gen:1,resources:result.resources,device:result.tree.device})
        schedule()
        return {page:'queue',message:'已创建模拟订单 #0'+orderId,event:['TASK_LIFECYCLE','已创建任务 #0'+orderId]}
      }
      case 'order': {
        const task=orders.find(o=>o.id===+key)
        if (!task || !live(task)) return
        if (arg==='cancel') task.state='已取消'
        if (arg==='pause') task.state='已暂停'
        if (arg==='run' || arg==='step') {
          const blocked=unavailable(flags)
          if (blocked) return blocked
          const reason=devices.blocked(task.resources)
          if (reason) return {message:reason,event:['GATE_REJECT','模拟资源复核 · '+reason]}
          if (arg==='run' && task.state==='已暂停') { task.state='排队中'; task.gen++ }
          if (arg==='step' && task.state==='运行中') {
            task.done=Math.min(task.count,task.done+Math.ceil(task.count/4))
            if (task.done===task.count) task.state='已完成'
          }
        }
        schedule()
        return {event:['TASK_LIFECYCLE',`#0${key} · ${task.state} · ${task.done}/${task.count}`]}
      }
      case 'device': {
        const response=devices.change(key,arg,port)
        if (key==='visit') return response
        pendingReview=undefined
        version++
        save()
        for (const task of orders.filter(live)) {
          if (devices.blocked(task.resources)) task.state='已暂停'
        }
        schedule()
        return response
      }
    }
  }
  return {
    read, command, suspend:pauseAll,
    mount() { if (mountedBefore) pauseAll(); mountedBefore=true }
  }
}
