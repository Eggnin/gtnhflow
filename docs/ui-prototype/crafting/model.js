// UI fixtures only. These simplified ratios are not GTNH recipe data.
function createCraftingDemo(freeze, prefs) {
  const names = {
    advanced:'进阶电路', circuit:'电子电路', raw:'基础电路板', resistor:'电阻',
    dust:'红石粉', copper:'铜锭', alloy:'红石合金锭', wire:'铜导线', rubber:'橡胶片',
    cable:'绝缘铜线', aluminium:'铝锭', powder:'铝粉'
  }
  const tier = {advanced:'MV',circuit:'LV',alloy:'LV',cable:'LV',aluminium:'MV'}
  const inventory = {raw:24, resistor:64, dust:24, copper:128, wire:48, rubber:32, powder:48}
  const route = (name, seconds, eu, inputs, reason='') => ({name,seconds,eu,inputs,reason})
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
  const positions = [
    {id:'in',label:'物品输入总线',pos:'1291 / 64 / -735',face:[-1,2,3]},
    {id:'out',label:'物品输出总线',pos:'1292 / 67 / -735',face:[-1,1,0]},
    {id:'liquidIn',label:'流体输入仓',pos:'1293 / 64 / -736',face:[1,1,3]},
    {id:'liquidOut',label:'流体输出仓',pos:'1293 / 67 / -736',face:[1,1,0]}
  ]
  const saved = prefs.read() || {}
  const pinned = Object.fromEntries(Object.entries(saved.pinned || {}).filter(
    ([id,i])=>Number.isInteger(i) && routes[id]?.[i]?.reason===''))
  const selected = {...pinned}
  const bound = positions.filter(p=>saved.bound?.includes(p.id)).map(p=>p.id)
  const save = ()=>prefs.save({pinned,bound})
  let healthy=true, target='advanced', qty=8, table=false, compact=false, onlyMissing=false
  let orderId=143, version=0, pendingReview, mountedBefore=false
  const orders = [
    {id:142,item:'circuit',count:32,done:20,state:'运行中',gen:1},
    {id:143,item:'cable',count:16,done:0,state:'排队中',gen:1},
    {id:141,item:'alloy',count:8,done:3,state:'已取消',gen:1}
  ]
  const live = o=>['排队中','运行中','已暂停'].includes(o.state)
  const boundAll = () => positions.every(p=>bound.includes(p.id))
  const rejection = ()=> !boundAll() ? '仓室未绑定，请先手动绑定电力高炉的四个仓室' :
    !healthy ? '电力高炉已停用 · 1292 / 64 / -735 · isAllowedToWork = false' : ''

  function plan(id, amount, overrides={}) {
    const bill = new Map()
    let seconds = 0, energy = 0
    function visit(key,n) {
      const options = routes[key]
      if (!options) {
        const total = n + (bill.get(key)?.need || 0)
        const stock = inventory[key]
        bill.set(key,{key,stock,need:total,lack:Math.max(0,total-stock)})
        return {key,n,stock,lack:bill.get(key).lack,children:[]}
      }
      const index = overrides[key] ?? selected[key] ?? 0
      const spec = options[index]
      seconds += spec.seconds*n
      energy += spec.seconds*n*20*spec.eu
      const children = Object.entries(spec.inputs).map(([k,v])=>visit(k,v*n))
      return {key,n,children,machine:spec.name,index,choices:options.filter(r=>!r.reason).length,
        blocked:key==='aluminium'?rejection():'', pinned:index===pinned[key]}
    }
    const tree=visit(id,amount)
    const rows=[...bill.values()]
    const missing=rows.filter(r=>r.lack)
    const max=Math.min(64,...rows.map(r=>Math.floor(r.stock/(r.need/amount))))
    return {tree,rows,missing,seconds,energy,max}
  }

  function read(flags) {
    const result=plan(target,qty)
    const choices = Object.fromEntries(Object.entries(routes).map(([key,list])=>[key,list.map((r,i)=>{
      const alt=!r.reason && plan(target,qty,{[key]:i})
      return {...r,index:i,selected:i===(selected[key]??0),pin:i===pinned[key],missing:alt?.missing?.length}
    })]))
    return freeze(structuredClone({...result,target,qty,table,compact,onlyMissing,names,tier,choices,
      positions,bound,healthy,orders,live:orders.filter(live),flags,version}))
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
  function command([op,key,arg],flags) {
    const setQuantity=n=>{qty=Math.max(1,Math.min(64,Math.round(n)||1)); version++; onlyMissing=false}
    switch(op) {
      case 'target':
        if (routes[key]) {target=key; setQuantity(8); table=false; return {page:'terminal'}}
        break
      case 'qty': setQuantity(+key); break
      case 'max': setQuantity(plan(target,qty).max); return {close:true}
      case 'table': table=key==='yes'; break
      case 'compact': compact=!compact; break
      case 'filter': onlyMissing=!onlyMissing; break
      case 'select': case 'pin': {
        const index=+arg
        if (routes[key]?.[index]?.reason!=='') return {message:'硬条件不满足，无法选用'}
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
        orders.unshift({id:++orderId,item:target,count:qty,done:0,state:'排队中',gen:1})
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
          if (task.item==='aluminium' && rejection())
            return {message:rejection(),event:['GATE_REJECT','G05 · '+rejection()]}
          if (arg==='run' && task.state==='已暂停') { task.state='排队中'; task.gen++ }
          if (arg==='step' && task.state==='运行中') {
            task.done=Math.min(task.count,task.done+Math.ceil(task.count/4))
            if (task.done===task.count) task.state='已完成'
          }
        }
        schedule()
        return {event:['TASK_LIFECYCLE',`#0${key} · ${task.state} · ${task.done}/${task.count}`]}
      }
      case 'bind': {
        const i=bound.indexOf(key)
        if (i!==-1) bound.splice(i,1)
        else if (positions.some(p=>p.id===key)) bound.push(key)
        save()
        version++
        break
      }
      case 'health': healthy=!healthy; version++; break
    }
    if (rejection()) {
      for (const task of orders.filter(o=>live(o)&&o.item==='aluminium')) task.state='已暂停'
      schedule()
    }
  }
  return {
    read, command, suspend:pauseAll,
    mount() { if (mountedBefore) pauseAll(); mountedBefore=true }
  }
}
