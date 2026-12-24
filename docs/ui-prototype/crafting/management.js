// The plugin renders lists from a snapshot. It never discovers or assigns ownership.
function managementView({icon}, art, schematic) {
  const groups=[['multi','多方块','factory'],['single','单方块','machine'],['storage','仓储','layers']]
  const num=i=>String(i+1).padStart(2,'0')
  const visit=id=>':device:visit:'+id
  const badge=d=>d.kind==='multi'?d.bound.length+' / '+d.positions.length:
    d.kind==='storage'?(d.access==='view'?'只读':'供料'):d.tier
  const header=d=>`<div class="spread wrap"><h3>${d.name}</h3>
    <span class="tag ${d.issue?'warn':'good'}">${d.issue?'不可用':'可用'}</span></div>
    <span class="row mid small">${icon('target','small')}主世界 <code>${d.pos}</code></span>`
  function station(d,v) {
    const picture=d.illustration==='furnace'?schematic(d):`<div class="station-icon">${art(d.example,64)}</div>`
    return `<div class="station-card">${picture}
      <div class="stack">
        ${header(d)}
        <div class="spread wrap"><span class="small dim">${d.tier} · WAILA 模拟 · tick ${4200+d.sample} · v${d.sample}</span>
          <button class="link small" data-act=":device:health:${d.id}">${d.healthy?'模拟停用':'模拟恢复'}</button></div>
        <div class="cluster">
          <button class="btn" data-act=":device:${d.pinned?'auto':'prefer'}:${d.id}" ${d.issue&&!d.pinned?'disabled':''}>${d.pinned?'恢复自动选择':'指定本台规划'}</button>
          ${d.chosen?`<button class="btn" data-act=":target:${d.example}:${d.routeIndex??0}">规划${v.names[d.example]}</button>`:''}
        </div>
      </div></div>
      <div class="spread wrap"><small class="${d.issue?'warn':'mid'}">${d.issue|| (d.pinned?'已指定本台，新计划使用此实例':d.chosen?'当前自动选用此实例':'已登记为候选实例')}</small>
        <button class="link small" data-act=":open:include">${d.included?'解除规划绑定':'绑定至规划'}</button></div>`
  }
  function ports(d,extra) {
    return `<div class="spread wrap"><h3>仓室绑定　${d.bound.length} / ${d.positions.length}</h3>
      ${extra.length?`<button class="btn" data-act=":open:extra">${icon('plus','small')} 添加仓室</button>`:''}</div>
      <small class="dim">${d.bound.length===d.positions.length?'绑定完成。':''}位置为模拟准星记录，请逐个确认归属。同类仓室可绑定多个。</small>
      <div class="port-grid">${d.positions.map((p,i)=>
        `<button class="port" data-act=":open:port:${p.id}">
          <span class="row"><span class="tag ${p.bound?'good':'accent'}">${num(i)}</span><b>${p.label}</b></span>
          <span class="spread"><code>${p.pos}</code><span class="${p.bound?'good':'accent'}">${p.bound?'已绑定':'手动绑定'}</span></span></button>`
      ).join('')}</div>`
  }
  function storage(d,v) {
    const count=Object.values(v.stock).filter(s=>s.store===d.id).length
    return `<div class="box stack">
      ${header(d)}
      <div class="spread"><span class="mid">独立库存</span><b>${count} 种</b></div>
      <div class="spread"><span class="mid">入口权限</span><span>${d.access==='view'?'仅查看':'查看、打开、取出'}</span></div>
      <small class="dim">容器同步 · 14:08:06 · v21 · 模拟快照</small>
      <div class="cluster">
        <button class="btn" data-act=":open:include">${d.included?'解除规划绑定':'绑定至规划'}</button>
        <button class="btn" data-act=":open:access">${d.access==='view'?'允许供料':'设为只读'}</button>
        <button class="btn primary" data-act=":store:${d.id}">浏览库存</button>
      </div>
    </div>
    <div class="notice ${d.issue?'warn':'good'}">${d.issue||'已纳入规划，供料前仍需核对实际槽位和权限。'}</div>
    <p>这里只调整此入口的模拟授权。其他入口和共享网络的权限保持不变。仅查看的数量不会计入可用库存。</p>`
  }
  function draw(v) {
    const {entries,active:d,extra,next}=v.devices
    return `<section class="management">
      <div class="spread wrap">
        <div class="group">${groups.map(([kind,label,glyph])=>`<button class="${d.kind===kind?'active':''}" data-act="${visit(kind)}">
          ${icon(glyph)}${label} ${entries.filter(e=>e.kind===kind).length}</button>`).join('')}</div>
        ${next?`<button class="btn" data-act=":open:register">${icon('plus','small')} ${({multi:'登记控制器',single:'登记同型机器',storage:'登记仓储'})[d.kind]}</button>`:''}
      </div>
      <div class="manager-body">
        <div class="device-list">${entries.filter(e=>e.kind===d.kind).map(e=>
          `<button class="device-entry ${e.id===d.id?'selected':''}" data-act="${visit(e.id)}">
            <span class="spread"><b class="row"><i class="pip ${e.issue?'warn':'good'}"></i>${e.name}</b>
            <span class="small dim">${badge(e)}</span></span>
            <span class="spread"><code class="dim">${e.pos}</code>${e.pinned?icon('pin','accent small'):e.chosen&&!e.issue?icon('check','good small'):''}</span>
          </button>`).join('')}</div>
        <div class="device-page stack">
          ${d.kind==='storage'?storage(d,v):station(d,v)}
          ${d.kind==='multi'?ports(d,extra):''}
          ${d.kind==='single'?`<div class="box stack"><h3>单方块设备</h3><p>按坐标区分同型号机器。输入输出位于本机，无需额外绑定仓室。</p>
            <small class="mid">模拟授权 · 查看、打开、取出、放入、交互</small></div>`:''}
        </div>
      </div></section>`
  }
  function dialog(v,kind,key) {
    const {active:d,extra,next}=v.devices
    if (kind==='register' && next) return {title:'登记模拟准星目标',body:`
      <div class="box stack"><h3>${next.name}</h3><code>主世界 · ${next.pos}</code></div>
      <p>${next.kind==='multi'?'新实例单独记录仓室。':next.kind==='storage'?'新箱为空，仅允许查看。':'本次仅登记此台已授权机器。'}已有同型设备的绑定与订单保持不变。</p>
      <button class="btn primary" data-act=":device:register:${next.id}">确认登记</button>`}
    if (kind==='extra') return {title:'添加仓室 · '+d.name,body:`
      <p>选择一条模拟准星采样记录，再核对归属。</p>
      ${extra.map(p=>`<button class="port" data-act=":open:port:${p.id}"><span class="spread">
        <b>${p.label}</b><code>${p.pos}</code>${icon('next','small')}</span></button>`).join('')}`}
    if (kind==='port') {
      const port=d.candidates.find(p=>p.id===key)
      return {title:port.bound?'解除绑定':'绑定准星目标',body:`<div class="box stack">
        <b>${d.name}　→　${port.label}</b><code>${port.pos}</code>
        <small class="dim">模拟准星 · v${d.revision} · 类型与范围符合</small></div>
        <p>${port.bound?'解除后使用此控制器的任务将暂停。':'请确认该仓室属于此控制器，且没有与其他机器共用。'}</p>
        <button class="btn ${port.bound?'danger':'primary'}" data-act=":device:bind:${d.id}:${port.id}">${port.bound?'确认解除':'确认归属并绑定'}</button>`}
    }
    if (kind==='include'||kind==='access') {
      const remove=kind==='include'?d.included:d.access!=='view'
      return {title:kind==='include'?(remove?'解除规划绑定':'绑定至规划'):(remove?'设为只读':'允许供料'),body:`
        <b>${d.name}　·　${d.pos}</b>
        <p>${remove?'将暂停依赖此实例的订单。':'只对该实例生效，不自动恢复旧任务。'}${kind==='access'?'此处只模拟玩家对该入口的取料授权。':''}</p>
        <button class="btn primary" data-act=":device:${kind}:${d.id}">确认更改</button>`}
    }
  }
  return {draw,dialog}
}
