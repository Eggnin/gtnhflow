// Offline world profile. Ids, per-instance port lists and effective availability
// belong to the model. UI selection and the device chosen for a plan are independent.
function deviceDemo(stores, goals, saved, legacyPorts) {
  const devices=[]
  const add=d=>{
    const config=saved?.entries?.[d.id]
    d.included=config?.included!==false
    d.healthy=true
    // Only the pre-authorized fixtures start with supply access. An existing
    // entry with a missing or unrecognized permission is read-only.
    const preset=config===undefined&&!d.newStore
    d.access=preset||config?.access==='supply'?'supply':'view'
    d.revision=1
    d.sample=1
    devices.push(d)
  }
  const serial=n=>String(n).padStart(2,'0')
  // Explicit mock crosshair samples, never inferred from controller telemetry.
  const portSamples=[
    ['in','物品输入总线',-1,0,0,[-1,2,3]],
    ['out','物品输出总线',0,3,0,[-1,1,0]],
    ['liquidIn','流体输入仓',1,0,-1,[1,1,3]],
    ['liquidOut','流体输出仓',1,3,-1,[1,1,0]],
    ['in2','物品输入总线',1,0,-2,[1,2,3]],
    ['out2','物品输出总线',-1,3,0,[-1,2,0]],
    ['liquidIn2','流体输入仓',1,0,0,[1,0,3]],
    ['liquidOut2','流体输出仓',1,3,-2,[1,2,0]]
  ]
  function furnace(number) {
    const id='furnace-'+number
    const x=1292+(number-1)*8
    const config=saved?.entries?.[id]
    const initial=number===1?4:number===2?6:2
    const legacy=number===1 && Array.isArray(legacyPorts)?legacyPorts:[]
    const records=Array.isArray(config?.bindings)?config.bindings:[]
    const candidates=portSamples.map(([key,type,dx,dy,dz,face],i)=>{
      const pos=[x+dx,64+dy,-735+dz].join(' / ')
      const entry=records.find(r=>r?.id===key && r.pos===pos && r.type===type)
      const label=type+' '+serial(portSamples.slice(0,i+1).filter(p=>p[1]===type).length)
      return {id:key,type,label,pos,face,listed:i<initial||!!entry,bound:entry?.bound===true||legacy.includes(key)}
    })
    return {id,kind:'multi',model:'电力高炉',name:'电力高炉 '+serial(number),tier:'MV',voltage:128,
      pos:[x,64,-735].join(' / '),candidates,example:'aluminium',illustration:'furnace'}
  }
  let count=2
  while (saved?.entries?.['furnace-'+(count+1)]) count++
  for (let i=1;i<=count;i++) add(furnace(i))
  // A model can have separate instances at different ratings. Keep the
  // original instance numbers stable by ordering variants by voltage.
  const machineModels=new Map()
  for (const [key,options] of Object.entries(goals)) {
    for (const [routeIndex,spec] of options.entries()) {
      if (spec.reason || spec.name==='电力高炉') continue
      if (!machineModels.has(spec.name)) machineModels.set(spec.name,new Map())
      const variants=machineModels.get(spec.name)
      if (!variants.has(spec.tier)) variants.set(spec.tier,{
        tier:spec.tier,voltage:spec.voltage,example:key,routeIndex
      })
    }
  }
  let index=0
  for (const [model,variants] of machineModels) {
    let n=0
    for (const variant of [...variants.values()].sort((a,b)=>a.voltage-b.voltage)) {
      n++
      add({id:'station-'+model+'-'+n,kind:'single',model,name:model+' '+serial(n),...variant,
        pos:[1284+index++,64,-728].join(' / ')})
    }
  }
  for (const [id,s] of Object.entries(stores)) add({id,kind:'storage',...s})

  const additions=[]
  function sample(kind,model,tier) {
    if (kind==='multi') return furnace(count+1)
    const pos=[1284+additions.length,64,-720].join(' / ')
    if (kind==='storage') {
      const n=devices.filter(d=>d.newStore).length+1
      return {id:'box-'+n,kind,name:'原版箱 '+serial(n),pos,newStore:true}
    }
    if (kind!=='single'||!machineModels.has(model)) return
    const n=devices.filter(d=>d.model===model).length+1
    const variants=machineModels.get(model)
    const variant=tier===undefined?variants.values().next().value:variants.get(tier)
    if (variant) return {id:'station-'+model+'-'+n,kind,model,name:model+' '+serial(n),...variant,pos}
  }
  function register(d) {
    if (d.kind==='multi') count++
    else {
      additions.push({kind:d.kind,model:d.model,tier:d.tier})
      if (d.newStore) stores[d.id]={pos:d.pos,name:d.name}
    }
    add(d)
  }
  if (Array.isArray(saved?.additions)) {
    for (const entry of saved.additions) {
      const d=sample(entry?.kind,entry?.model,entry?.tier)
      if (d && d.kind!=='multi') register(d)
    }
  }

  const byId=id=>devices.find(d=>d.id===id)
  const preferred=Object.fromEntries(devices.filter(d=>d.model && saved?.preferred?.[d.model]===d.id)
    .map(d=>[d.model,d.id]))
  let current=devices[0]
  function issue(d,eu=0) {
    if (!d) return '目标实例已失效'
    if (!d.included) return d.name+' 未纳入规划'
    if (!d.healthy) return d.name+' 已停用 · '+d.pos+' · isAllowedToWork = false'
    if (eu>d.voltage) return d.name+' 电压不足 · '+d.tier+' '+d.voltage+' V，工艺需要 '+eu+' EU/t'
    if (d.kind==='storage' && d.access==='view') return d.name+' 仅允许查看，不能供料'
    const unbound=d.candidates?.filter(p=>p.listed&&!p.bound)
    if (unbound?.length) return d.name+' 有 '+unbound.length+' 个仓室未绑定，请逐个核对归属'
    return ''
  }
  function resolve(model,eu=0) {
    const candidates=devices.filter(d=>d.model===model)
    return candidates.find(d=>d.id===preferred[model])||candidates.find(d=>!issue(d,eu))||
      candidates.find(d=>d.voltage>=eu)||candidates[0]
  }
  const info=(d,eu=0)=>({id:d.id,name:d.name,eu,issue:issue(d,eu)})
  function snapshot(resources=[]) {
    const selected=new Map(resources.map(r=>byId(r.id)).filter(d=>d?.model).map(d=>[d.model,d.id]))
    const entries=devices.map(d=>{
      const positions=d.candidates?.filter(p=>p.listed)||[]
      const bound=positions.filter(p=>p.bound).map(p=>p.id)
      const chosen=!!d.model && (selected.get(d.model)??resolve(d.model).id)===d.id
      return {...d,positions,bound,issue:issue(d),chosen,pinned:preferred[d.model]===d.id}
    })
    const active=entries.find(d=>d.id===current.id)
    return {entries,active,extra:active.candidates?.filter(p=>!p.listed)||[],
      next:sample(active.kind,active.model,active.tier)}
  }
  function profile() {
    return {additions,preferred,entries:Object.fromEntries(devices.map(d=>[d.id,{
      included:d.included,access:d.access,bindings:d.candidates?.filter(p=>p.listed).map(
        ({id,pos,type,bound})=>({id,pos,type,bound}))
    }]))}
  }
  function change(op,id,portId) {
    if (op==='visit') {
      const d=byId(id)||devices.find(other=>other.kind===id)
      if (d) current=d
      return {page:'binding'}
    }
    if (op==='register') {
      const next=sample(current.kind,current.model,current.tier)
      if (id!==next.id || byId(id)) return {close:true,message:'登记目标已变化，请重新核对'}
      register(next)
      current=next
      return {close:true,message:'已登记 '+current.name+(current.kind==='multi'?'，请逐仓确认':'')}
    }
    const d=byId(id)
    if (!d || d!==current) return {close:true,message:'设备已变化，请重新选择'}
    if (op==='include') d.included=!d.included
    else if (op==='access' && d.kind==='storage') d.access=d.access==='view'?'supply':'view'
    else if (op==='health' && d.kind!=='storage') {d.healthy=!d.healthy; d.sample++}
    else if (op==='prefer' && d.model && !issue(d)) preferred[d.model]=d.id
    else if (op==='auto' && d.model) delete preferred[d.model]
    else if (op==='bind') {
      const p=d.candidates?.find(c=>c.id===portId)
      if (!p || devices.some(other=>other!==d&&other.candidates?.some(c=>c.bound&&c.pos===p.pos)))
        return {message:'仓室失效或已由其他控制器占用',close:true,event:['TASK_LIFECYCLE','仓室归属冲突']}
      p.listed=true
      p.bound=!p.bound
    } else return {message:'当前设备不满足条件，请重新检查',close:true}
    d.revision++
    return {close:true,event:['TASK_LIFECYCLE',d.name+' · '+op+' · '+(issue(d)||'可用')]}
  }
  return {snapshot,profile,change,station:spec=>info(resolve(spec.name,spec.eu),spec.eu),get:id=>info(byId(id)),
    blocked:resources=>resources?.map(({id,eu})=>issue(byId(id),eu)).find(Boolean)}
}
