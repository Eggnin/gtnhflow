// Renderer receives only a read-only snapshot. Controls emit commands to the demo.
function craftingPlugin(artFactory, modelFactory, schematic) {
  let model
  return {id:'craft', label:'自动合成', install(kit, prefs) {
    const {icon, square, bar} = kit
    model ??= modelFactory(kit.freeze,prefs)
    model.mount()
    const art = artFactory()
    const time = s => (s>=60?Math.floor(s/60)+' 分 ':'')+(s%60?s%60+' 秒': '')
    const energy = eu => eu>=1000 ? +(eu/1000).toFixed(2)+' kEU' : eu+' EU'
    const label = o => '#0'+o.id
    const percent = o => Math.floor(o.done/o.count*100)
    const title = (v,k) => `<b>${v.names[k]}</b><span class="tag ${v.tier[k]==='MV'?'info':'good'}">${v.tier[k]}</span>`
    const artRow = (v,k,n=36) => `<span class="row">${art(k,n)} ${title(v,k)}</span>`
    const badge = v => v.live.length ? `<span class="tag">${v.live.length}</span>` : ''
    const status = v=>{
      const task = v.live.find(o=>o.state==='运行中') || v.live[0]
      return `<button class="row" data-act=":page:queue">${icon('pulse','accent')}
        ${task?`<span class="label">订单</span><span class="mono">${label(task)}</span>
          ${task.state==='运行中'?bar(percent(task))+'<span class="mono">'+percent(task)+'%</span>':task.state}`:'暂无活动订单'}
        ${icon('next','dim')}</button>`
    }

    // The background and the nodes share a single pan / zoom transform.
    let zoom=1, dx=0, dy=0, observer
    function graph(v) {
      const levels = v.tree.children.some(c=>c.children.length)?3:2
      const columns = Array.from({length:levels},()=>[])
      const layout = (node,depth=0)=>{
        columns[depth].push(node)
        node.children.forEach(c=>layout(c,depth+1))
      }
      layout(v.tree)
      return `<div class="viewport" aria-label="配方树，拖动平移，滚轮缩放">
        <div class="stage" style="--levels:${levels}"><svg class="wires" aria-hidden="true"></svg>
        ${columns.map((column,depth)=>column.map((n,i)=>{
          const root = depth===0, raw = !n.children.length
          const type = root?'output':raw?'source':'process'
          const hue = n.lack||n.blocked?'bad':raw?'good':root?'accent':'info'
          const where = `top:${100*(i+.5)/column.length}%`
          const op = raw?'stock':'route'
          return `<button class="node ${type} ${n.lack||n.blocked?'short':''}" style="${where}" data-node="${n.key}"
            data-act=":open:${op}:${n.key}" title="${raw?'查看库存与需求':'查看工艺与可用路线'}">
            <span class="node-top">
              ${art(n.key,root?52:raw?38:44)}
              <span class="item-copy"><b>${v.names[n.key]}</b>
              <span class="count mono">× ${n.n}${n.lack?`<small class="bad">缺 ${n.lack}</small>`:''}</span></span>
              ${raw?icon(n.lack?'warn':'check',hue+' state-icon'):root?'':n.pinned?icon('pin','accent small'):''}
            </span>
            ${raw?'':`<span class="machine ${n.blocked?'bad':''}">${icon(n.blocked?'warn':'machine','small')} ${n.machine}
              <span class="grow"></span>${n.choices>1?`<span class="alternates">${icon('branch','small')}${n.choices} 路线</span>`:''}${icon('next','small')}</span>`}
          </button>`
        }).join('')).join('')}
        </div></div>`
    }

    function drawWires(stage,tree) {
      const svg=stage.querySelector('svg')
      const at = node=>{
        const el=stage.querySelector(`[data-node="${node.key}"]`)
        return {left:el.offsetLeft,right:el.offsetLeft+el.offsetWidth,y:el.offsetTop}
      }
      function links(parent) {
        const end=at(parent)
        return parent.children.map(child=>{
          const start=at(child)
          const x=start.right, y=start.y, b=end.left, t=end.y
          const mid=Math.round((x+b)/2), s=Math.sign(t-y)
          const r=Math.min(12,(b-x)/4,Math.abs(t-y)/2)
          const wire = `M${x} ${y} H${mid-r} Q${mid} ${y} ${mid} ${y+s*r} V${t-s*r} Q${mid} ${t} ${mid+r} ${t} H${b}`
          const hue=child.lack?'bad':child.children.length?'accent':'good'
          return `<g class="${hue}"><path class="wire" d="${wire}"/>
            <path class="runner" d="${wire}"/><circle cx="${x}" cy="${y}" r="4"/>
            <path d="M${b-15} ${t-4}l6 4 -6 4z" fill="currentColor"/>
            <circle cx="${b}" cy="${t}" r="4"/></g>` + links(child)
        }).join('')
      }
      svg.innerHTML=links(tree)
    }
    function applyZoom() {
      const stage=document.querySelector('.stage')
      if (!stage) return
      const area=stage.parentElement
      const boundX=area.clientWidth*.42*zoom, boundY=area.clientHeight*.42*zoom
      dx=Math.min(boundX,Math.max(-boundX,dx))
      dy=Math.min(boundY,Math.max(-boundY,dy))
      stage.style.transform=`translate(${dx}px,${dy}px) scale(${zoom})`
      document.querySelector('.zoom-value').textContent=Math.round(zoom*100)+'%'
    }
    function scale(action) {
      if (action==='reset') {zoom=1; dx=dy=0}
      else zoom=Math.min(1.8,Math.max(.5,Math.round(zoom*10+(action==='in'?1:-1))/10))
      applyZoom()
    }
    function afterDraw(main,v) {
      observer?.disconnect()
      const stage=main.querySelector('.stage')
      if (!stage) return
      const area=stage.parentElement
      observer=new ResizeObserver(()=>{drawWires(stage,v.tree);applyZoom()})
      observer.observe(stage)
      applyZoom()
      let drag
      area.onpointerdown=e=>{
        if (e.target.closest('button') || e.button!==0) return
        drag={x:e.clientX-dx,y:e.clientY-dy}
        area.setPointerCapture(e.pointerId)
        area.classList.add('dragging')
      }
      area.onpointermove=e=>{
        if (!drag) return
        dx=e.clientX-drag.x; dy=e.clientY-drag.y; applyZoom()
      }
      area.onlostpointercapture=()=>{drag=null;area.classList.remove('dragging')}
      area.addEventListener('wheel',e=>{
        if (e.ctrlKey || innerWidth<=820) return
        e.preventDefault()
        scale(e.deltaY<0?'in':'out')
      },{passive:false})
    }

    function bill(v) {
      return `<div class="material-table scroll"><div class="box">
        <div class="spread"><h3>物料清单</h3><small class="dim">模拟库存 · 已合并重复来源</small></div>
        <table><thead><tr><th>物料</th><th>来源</th><th>库存</th><th>需求</th><th>缺口</th></tr></thead>
        <tbody>${v.rows.map(r=>`<tr><td class="row">${art(r.key,32)} ${v.names[r.key]}</td>
        <td class="mid">${sourceOf(r.key)}</td><td>${r.stock}</td><td>${r.need}</td>
        <td class="${r.lack?'bad':'good'}">${r.lack||icon('check')}</td></tr>`).join('')}</tbody></table>
      </div></div>`
    }
    function sourceOf(key) { return ['dust','rubber','powder'].includes(key)?'储物抽屉 B':'原版箱 A' }

    function terminal(v) {
      return `<div class="terminal ${v.compact?'focus-mode':''}">
        <section class="blueprint">
          <div class="canvas-head spread">
            <button class="search" aria-keyshortcuts="/" data-act=":open:search">${icon('search')} 搜索目标物品… <kbd>/</kbd></button>
            <div class="row">
              <div class="group"><button class="${v.table?'':'active'}" data-act=":table:no">${icon('tree')}配方树</button>
                <button class="${v.table?'active':''}" data-act=":table:yes">${icon('list')}物料表</button></div>
              ${square('split',v.compact?'显示合成计划':'收起合成计划',':compact')}
            </div>
          </div>
          ${v.table?bill(v):graph(v)}
          ${v.table?'':`<div class="canvas-foot spread">
            <div class="legend row"><span><i class="pip good"></i>库存充足</span><span><i class="pip bad"></i>缺料</span>
              <span><i class="pip accent"></i>合成目标</span></div>
            <div class="zoom row">
              <div class="row">${square('minus','缩小',':zoom:out','ghost')}
              <button class="zoom-value mono" data-act=":zoom:reset" title="重置缩放">100%</button>${square('plus','放大',':zoom:in','ghost')}</div>
              ${square('fit','适应画布',':zoom:reset')}
            </div></div>`}
        </section>${v.compact?'':panel(v)}
      </div>`
    }
    function panel(v) {
      const rows=v.onlyMissing?v.missing:v.rows
      return `<aside class="plan">
        <section class="goal">
          <div class="spread"><h3>合成目标</h3><button class="small mid" data-act=":open:search">${icon('swap','small')} 更换</button></div>
          <div class="target-name row"><div class="goal-art">${art(v.target,64)}</div>
            <div><h1>${v.names[v.target]}</h1><div class="row"><span class="tag ${v.tier[v.target]==='MV'?'info':'good'}">${v.tier[v.target]}</span><span class="dim">GregTech</span></div></div></div>
          <div class="spread quantity"><span class="mid">合成数量</span>
            <div class="stepper row"><button data-act=":qty:${v.qty-1}" aria-label="减少数量" ${v.qty===1?'disabled':''}>${icon('minus','small')}</button>
            <input aria-label="合成数量" data-number=":qty:" inputmode="numeric" maxlength="2" title="输入 1 至 64" value="${v.qty}">
            <button data-act=":qty:${v.qty+1}" aria-label="增加数量" ${v.qty===64?'disabled':''}>${icon('plus','small')}</button></div></div>
          <div class="quick row">${[1,8,16,64].map(n=>`<button class="${v.qty===n?'active':''}" data-act=":qty:${n}">${n}</button>`).join('')}
          <button data-act=":max" title="按当前库存计算，上限 64">最大</button></div>
        </section>
        <section class="materials">
          <div class="spread"><h3>基础物料 <span class="dim mono">${v.rows.length}</span></h3>
            <button class="filter ${v.onlyMissing?'active':''}" role="checkbox" aria-checked="${v.onlyMissing}" data-act=":filter"><i>${v.onlyMissing?icon('check','small'):''}</i> 只看缺料</button></div>
          <div class="spread captions"><span>物品</span><span>库存 / 需求</span></div>
          ${rows.map(r=>`<button class="spread material" data-act=":open:stock:${r.key}">
            <span class="row">${art(r.key,28)} ${v.names[r.key]}</span>
            <span class="row mono"><span class="${r.lack?'bad':'mid'}">${r.stock}</span><span class="dim">/</span>${r.need}
            ${icon(r.lack?'warn':'check',r.lack?'bad small':'good small')}</span></button>`).join('')||'<p class="empty">所有物料充足</p>'}
        </section>
        <section class="cost">
          <div class="spread"><span class="row mid">${icon('clock','small')}预计耗时</span><b>${time(v.seconds)}</b></div>
          <div class="spread"><span class="row mid">${icon('bolt','small')}预计耗电</span><b class="mono">${energy(v.energy)}</b></div>
          ${v.tree.blocked?`<button class="row warn" data-act=":page:binding">${icon('warn','small')} 请检查电力高炉 ${icon('next','small')}</button>`:
            v.missing.length?`<button class="missing" data-act=":max">${icon('warn','small')} ${v.missing.length} 种物料不足 <span class="grow"></span>调整为 ${v.max} 件 ${icon('next','small')}</button>`:
            `<span class="row good">${icon('check','small')} 物料充足</span>`}
          <button class="btn primary preview" data-act=":preview">预览订单 ${icon('arrow')}</button>
        </section>
      </aside>`
    }

    function queue(v) {
      return `<section class="page">
        <div class="spread"><h1>订单队列</h1><button class="btn primary" data-act=":page:terminal">${icon('plus')} 新建订单</button></div>
        <p>离线演示按「推进一步」更新已核实的产量。暂停或急停后，恢复需重新核验。</p>
        ${v.orders.map(o=>{
          const active=v.live.some(t=>t.id===o.id)
          const running=o.state==='运行中'
          const action=`:order:${o.id}:`
          return `<article class="box stack">
            <div class="spread wrap">
              <div class="row">${art(o.item,46)} <div><h3>${v.names[o.item]} × ${o.count}</h3>
              <code class="dim small">${label(o)} · GEN ${o.gen}</code></div></div>
              <div class="cluster"><span class="${running?'good':active?'warn':'dim'} tag">${o.state}</span>
              ${active?`${running?`<button class="btn" data-act="${action}step">推进一步 ${icon('next','small')}</button>`:''}
              <button class="btn" data-act="${action}${o.state==='已暂停'?'run':'pause'}">${o.state==='已暂停'?'恢复':'暂停'}</button>
              <button class="btn ghost" data-act=":open:cancel:${o.id}">取消</button>`:''}</div>
            </div>
            <div class="spread small"><span class="mid">已核实产量　${o.done} / ${o.count}</span>
              <code>${percent(o)}%</code></div>${bar(percent(o),running?'accent':'dim')}
            ${o.id===141?'<button class="link small" data-act="open:logs">查看异常摘要</button>':''}
          </article>`
        }).join('')}</section>`
    }
    function binding(v) {
      return `<section class="page">
        <div class="spread wrap"><h1>仓室绑定</h1>
          <button class="btn" data-act=":target:aluminium">${art('aluminium',24)} 规划铝锭 ${icon('arrow','small')}</button></div>
        <article class="box furnace-panel">
          ${schematic(v)}<div class="stack">
          <div class="spread wrap"><div class="row">${icon('factory','accent')}<h2>电力高炉</h2><span class="tag info">MV</span></div>
            <span class="tag ${v.healthy?'good':'bad'}">${v.healthy?'已成型 · 运行正常':'机器已停用'}</span></div>
          <p>控制器　<code>X 1292　Y 64　Z -735</code>　·　主世界</p>
          <div class="spread wrap"><small class="dim">WAILA · 14:08:12 · v${22+v.version} · 模拟快照</small>
            <button class="link small" data-act=":health">${v.healthy?'模拟停用':'模拟恢复'}</button></div>
          ${v.healthy?'':'<div class="notice bad">机器已停用，实测 isAllowedToWork = false。请检查控制器后再试。</div>'}
          </div>
        </article>
        <div class="spread"><h3>已绑定仓室　${v.bound.length} / 4</h3>
          <span class="${v.bound.length===4?'good':'warn'}">${v.bound.length===4?'绑定完成':'待手动绑定'}</span></div>
        <p>逐个选择模拟准星指向的仓室，确认它属于此控制器。绑定按模拟存档保留，执行前仍需核对类型与范围。</p>
        <div class="chambers">${v.positions.map((p,i)=>`<div class="box stack">
          <div class="spread"><b class="row"><span class="tag ${v.bound.includes(p.id)?'good':'accent'}">0${i+1}</span>${p.label}</b>
          <span class="${v.bound.includes(p.id)?'good':'dim'}">${v.bound.includes(p.id)?'已绑定':'未绑定'}</span></div>
          <div class="spread wrap"><code class="mid">${p.pos}</code>
          <button class="btn" data-act=":open:port:${p.id}">${v.bound.includes(p.id)?'解除绑定':'手动绑定'}</button></div>
        </div>`).join('')}</div>
      </section>`
    }
    function dialog(v,name) {
      const [kind,key]=name.split(':')
      if (kind==='search') return {title:'选择合成目标',body:`
        <label class="search field">${icon('search')}<input type="search" placeholder="按物品名称或电压等级筛选" aria-label="搜索物品" autofocus></label>
        <div class="catalog">${Object.keys(v.choices).map(k=>`<button class="spread" data-act=":target:${k}">${artRow(v,k)}
          ${v.target===k?icon('check','accent'):icon('next','dim')}</button>`).join('')}
          <p class="empty" hidden>没有匹配的演示物品</p></div>
          <small class="dim">示例配方仅用于界面评审，数量和工时均为模拟值。</small>`}
      if (kind==='stock') {
        const r=v.rows.find(row=>row.key===key)
        return {title:'物料详情',body:`
          <div class="spread"><h3 class="row">${art(key,48)}${v.names[key]}</h3>
          <span class="tag ${r.lack?'bad':'good'}">${r.lack?'缺 '+r.lack+' 件':'库存充足'}</span></div>
          <div class="box stack"><div class="spread"><span>库存来源</span><b>${sourceOf(key)}</b></div>
            <div class="spread"><span>可用库存</span><code>${r.stock}</code></div>
            <div class="spread"><span>本次需求</span><code>${r.need}</code></div>
            <small class="dim">容器同步 · 14:08:06 · v21 · 模拟快照</small></div>
          ${r.lack?`<button class="btn primary" data-act=":max">将合成数量调整为 ${v.max} 件</button>`:''}`}
      }
      if (kind==='route') return {title:'工艺路线',body:`
        <div class="spread">${artRow(v,key)}<small class="dim">按单次产出比较</small></div>
        ${key==='cable'?'<div class="notice warn">两条路线工时相同，可按耗电量选择并钉选。</div>':''}
        ${v.choices[key].map(r=>`<div class="box stack ${r.selected?'chosen':''}">
          <div class="spread"><b>${r.name}</b>${r.reason?'<span class="tag dim">已淘汰</span>':`<span class="row small accent">${r.pin?'已钉选':r.selected?'当前路线':''}</span>`}</div>
          ${r.reason?`<p class="small">${r.reason}</p>`:`
          <p class="small">${Object.entries(r.inputs).map(([id,n])=>v.names[id]+' × '+n).join('　')}</p>
          <div class="spread"><code>${r.seconds} s　${r.eu} EU/t</code>
          <small class="${r.missing?'bad':'good'}">全单缺料 ${r.missing} 种</small></div>
          <div class="spread"><button class="link small" data-act=":pin:${key}:${r.index}">${icon('pin','small')} ${r.pin?'取消钉选':'钉选到此档案'}</button>
          ${r.selected?'':`<button class="btn" data-act=":select:${key}:${r.index}">使用路线</button>`}</div>`}
        </div>`).join('')}
        ${key==='aluminium'?'<button class="btn" data-act=":page:binding">查看仓室绑定</button>':''}`}
      if (kind==='review') {
        const block = v.flags.stopped?'急停生效，请先复位':v.flags.fault?'诊断异常，请先恢复写入':v.tree.blocked
        return {title:'订单预览',body:`
          <div class="spread">${artRow(v,v.target,44)}<b>× ${v.qty}</b></div>
          <div class="box stack">
            <div class="spread"><span class="mid">最终工艺</span><b>${v.tree.machine}</b></div>
            <div class="spread"><span class="mid">预计耗时</span>${time(v.seconds)}</div>
            <div class="spread"><span class="mid">预计耗电</span>${energy(v.energy)}</div>
          </div>
          ${block?`<div class="notice bad">${block}</div>${v.tree.blocked?'<button class="btn" data-act=":page:binding">检查仓室绑定</button>':''}`:
            v.missing.length?`<div class="notice bad">物料不足，暂不能提交。${v.missing.map(r=>`<div class="spread"><span>${v.names[r.key]}</span><b>缺 ${r.lack} 件</b></div>`).join('')}</div>
              <button class="btn primary" data-act=":max">调整为可合成的 ${v.max} 件</button>`:
            `<p>库存满足当前计划。提交仅创建模拟订单，不会操作游戏。</p>
            <button class="btn primary" data-act=":submit">确认提交订单 ${icon('arrow')}</button>`}`}
      }
      if (kind==='cancel') return {title:'取消订单 #0'+key, body:`<p>停止后续步骤，保留已核实的产量和未决限制。</p>
        <button class="btn danger" data-act=":order:${key}:cancel">确认取消</button>`}
      if (kind==='port') {
        const port=v.positions.find(p=>p.id===key)
        const remove=v.bound.includes(key)
        return {title:remove?'解除绑定':'绑定准星目标',body:`<div class="box stack">
          <b>电力高炉　→　${port.label}</b><code>${port.pos}</code>
          <small class="dim">模拟准星 · v${22+v.version} · 类型与范围符合</small></div>
          <p>${remove?'解除后该机器相关任务将暂停。':'请确认该仓室属于此控制器，且没有与其他机器共用。'}</p>
          <button class="btn ${remove?'danger':'primary'}" data-act=":bind:${key}">${remove?'确认解除':'确认归属并绑定'}</button>`}
      }
    }
    return {
      nav:[
        {id:'terminal',label:'合成终端',icon:'grid',draw:terminal},
        {id:'queue',label:'订单队列',icon:'queue',draw:queue,badge},
        {id:'binding',label:'仓室绑定',icon:'cube',draw:binding}
      ],
      hud:[{id:'progress',draw:status}],
      tools:[{id:'shortcut',draw:()=>square('plus','新建合成计划',':open:search','ghost shortcut')}],
      settings:[{id:'preferences',draw:v=>`<div class="spread box"><span class="mid">已钉选路线 · ${Object.values(v.choices).flat().filter(r=>r.pin).length}</span>
        <button class="link" data-act=":unpin">清除偏好</button></div>`}],
      read:model.read, dialog, afterDraw,
      afterDialog(layer) {
        const search=layer.querySelector('input[type="search"]')
        if (!search) return
        search.oninput=()=>{
          const text=search.value.trim().toLowerCase()
          for (const item of layer.querySelectorAll('.catalog button')) {
            item.hidden=!item.textContent.toLowerCase().includes(text)
          }
          layer.querySelector('.catalog p').hidden=!!layer.querySelector('.catalog button:not([hidden])')
        }
        search.onkeydown=e=>{
          if (e.key==='Enter' && !e.isComposing) {
            e.preventDefault()
            layer.querySelector('.catalog button:not([hidden])')?.click()
          }
        }
      },
      suspend(reason) {model.suspend(); if (reason==='停用') observer?.disconnect()},
      command(parts,flags) {
        const [op,key,arg] = parts
        if (op==='page') return {page:key}
        if (op==='open') return {open:parts.slice(1).join(':')}
        if (op==='zoom') {scale(key);return {local:true}}
        if (op==='target') scale('reset')
        const result=model.command(parts,flags)
        if (op==='bind' || arg==='cancel') return {...result,close:true}
        return result
      }
    }
  }}
}
