// Renderer receives only a read-only snapshot. Controls emit commands to the demo.
function craftingPlugin(art, modelFactory, schematic) {
  let model
  return {id:'craft', label:'自动合成', install(kit, prefs) {
    const {icon, square, bar} = kit
    model ??= modelFactory(kit.freeze,prefs)
    model.mount()
    const picker=targetPicker(kit,art,prefs.child("picker"))
    const fixture=createSampleTree(kit.freeze)
    const warehouse = warehouseView(kit,art)
    const management = managementView(kit,art,schematic)
    const supply = supplyView(kit,art)
    const time = s => s>=60 ? Math.floor(s/60)+' 分 '+String(s%60).padStart(2,'0')+' 秒':s+' 秒'
    const energy = eu => eu>=1e6 ? +(eu/1e6).toFixed(2)+' MEU' : eu>=1000 ? +(eu/1000).toFixed(2)+' kEU' : eu+' EU'
    const explorer = recipeExplorer(kit,art,supply,fixture,{time,energy},prefs.child('diagram'))
    const power=r=>r.eu===0?'手动':r.tier+' · '+r.voltage+' V'
    let large=true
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
    let zoom=1, dx=0, dy=0, observer, vertical=false
    function graph(v) {
      const levels = v.tree.children.some(c=>c.children.length)?3:2
      const columns = Array.from({length:levels},()=>[])
      const layout = (node,depth=0)=>{
        columns[depth].push(node)
        node.children.forEach(c=>layout(c,depth+1))
      }
      layout(v.tree)
      return `<div class="viewport ${vertical?'upright':''}" aria-label="配方树，拖动平移，滚轮缩放">
        <div class="stage" style="--levels:${levels}"><svg class="wires" aria-hidden="true"></svg>
        ${columns.map((column,depth)=>column.map((n,i)=>{
          const root = depth===0, raw = !n.children.length
          const type = root?'output':raw?'source':'process'
          const hue = n.lack||n.blocked?'bad':raw?'good':root?'accent':'info'
          const where = vertical?`top:${depth===0?14:depth===1&&levels===3?44:levels===3?71+(i%2)*18:64}%;left:${100*((column.length>3?Math.floor(i/2):i)+.5)/Math.min(3,column.length)}%`:
            `top:${100*(i+.5)/column.length}%`
          const op = raw?'stock':'route'
          return `<button class="node ${type} ${n.lack||n.blocked?'short':''}" style="${where}" data-node="${n.key}" ${root?'data-item-drop="drop"':''}
            data-act=":open:${op}:${n.key}" title="${raw?'查看库存与需求':'查看工艺与可用路线'}">
            <span class="node-top">
              ${art(n.key,root?52:raw?38:44)}
              <span class="item-copy"><b>${v.names[n.key]}</b>
              <span class="count mono">× ${n.n}${n.lack?`<small class="bad">缺 ${n.lack}</small>`:''}</span>
              <small class="node-extra">${raw?`可用 ${n.stock}`:`${v.choices[n.key][n.index].seconds*n.n} s · ${v.choices[n.key][n.index].eu} EU/t`}</small></span>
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
        return {left:el.offsetLeft,right:el.offsetLeft+el.offsetWidth,y:el.offsetTop,h:el.offsetHeight}
      }
      function links(parent) {
        const end=at(parent)
        return parent.children.map((child,index)=>{
          const start=at(child)
          const x=start.right, y=start.y, b=end.left, t=end.y
          const mid=Math.round((x+b)/2), s=Math.sign(t-y)
          const r=Math.min(12,(b-x)/4,Math.abs(t-y)/2)
          const wire = `M${x} ${y} H${mid-r} Q${mid} ${y} ${mid} ${y+s*r} V${t-s*r} Q${mid} ${t} ${mid+r} ${t} H${b}`
          const hue=child.lack?'bad':child.children.length?'accent':'good'
          if(vertical) {
            const from=start.y-start.h/2,to=end.y+end.h/2
            const bend=to+Math.max(5,(from-to)*.42)
            const side=child.children.length===0&&tree!==parent&&index===1
            const route=side?`M${start.left} ${from}v-6H${start.left-(start.right-start.left)/2-6}V${to+10}H${end.left}V${to}`:
              `M${start.left} ${from}V${bend}H${end.left}V${to}`
            return `<g class="${hue}"><path class="wire" d="${route}"/><circle cx="${start.left}" cy="${from}" r="3"/>
              <path d="M${end.left-4} ${to+9}l4 -7 4 7z" fill="currentColor"/></g>`+links(child)
          }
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
      explorer.detach()
      if (main.querySelector('.supply')) supply.bind(main)
      if (main.querySelector('.explorer')) return explorer.bind(main)
      const selected=main.querySelector('.device-entry.selected')
      if (selected) {
        const list=selected.parentElement
        if (selected.offsetTop+selected.offsetHeight>list.clientHeight) list.scrollTop=selected.offsetTop
        if (selected.offsetLeft+selected.offsetWidth>list.clientWidth) list.scrollLeft=selected.offsetLeft
      }
      if (main.querySelector('.warehouse')) warehouse.bind(main,v,large?fixture:null)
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
        <div class="spread"><h3>物料清单</h3><small class="dim">可用库存 · 已合并重复来源</small></div>
        <table><thead><tr><th>物料</th><th>来源</th><th>库存</th><th>需求</th><th>缺口</th></tr></thead>
        <tbody>${v.rows.map(r=>`<tr><td class="row">${art(r.key,32)} ${v.names[r.key]}</td>
        <td class="mid">${v.stores[r.store].name}</td><td>${r.stock}</td><td>${r.need}</td>
        <td class="${r.lack?'bad':'good'}">${r.lack||icon('check')}</td></tr>`).join('')}</tbody></table>
      </div></div>`
    }

    function terminal(v) {
      if (large) return explorer.draw(v)
      return `<div class="terminal ${v.compact?'focus-mode':''}" data-split-grid="small">
        ${v.compact?'':supply.draw(v)+kit.divider('left','调整仓库宽度')}
        <section class="blueprint">
          <div class="canvas-head spread">
            <button class="search" aria-label="选择合成目标" aria-keyshortcuts="/" data-act=":open:search" data-item-drop="drop">${icon('search')} 选择目标 <kbd>/</kbd></button>
            <div class="row">
              <div class="group"><button class="${v.table?'':'active'}" data-act=":table:no">${icon('tree')}配方树</button>
                <button class="${v.table?'active':''}" data-act=":table:yes">${icon('list')}物料表</button></div>
              ${v.table?'':square('tree',vertical?'切换为横向树':'切换为纵向树',':direction',vertical?'rotated':'')}
              ${square('split',v.compact?'显示仓库和合成计划':'只看配方树',':compact')}
            </div>
          </div>
          ${v.table?bill(v):graph(v)}
          ${v.table?'':`<div class="canvas-foot spread">
            ${v.compact?`<small class="compact-cost">${time(v.seconds)} · ${energy(v.energy)}</small>`:''}
            <div class="legend row"><span><i class="pip good"></i>库存充足</span><span><i class="pip bad"></i>缺料</span>
              <span><i class="pip accent"></i>合成目标</span></div>
            <button class="sample-return" data-act=":sample:open">复杂示例</button>
            <div class="zoom row">
              <div class="row">${square('minus','缩小',':zoom:out','ghost')}
              <button class="zoom-value mono" data-act=":zoom:reset" title="重置缩放">100%</button>${square('plus','放大',':zoom:in','ghost')}</div>
              ${square('fit','适应画布',':zoom:reset')}
            </div></div>`}
        </section>${v.compact?'':kit.divider('right','调整计划宽度')+panel(v)}
      </div>`
    }
    function panel(v) {
      const rows=v.onlyMissing?v.missing:v.rows
      return `<aside class="plan" data-pane="right">
        <section class="goal" data-item-drop="drop">
          <div class="spread"><h3>合成目标</h3>
            ${v.previous?`<button class="small link" data-act=":previous" title="返回 ${v.names[v.previous.target]} × ${v.previous.qty}">${icon('reset','small')} 返回上个计划</button>`:
            `<button class="small mid" data-act=":open:search">${icon('swap','small')} 更换</button>`}</div>
          <div class="target-name row"><div class="goal-art">${art(v.target,64)}</div>
            <div><h1>${v.names[v.target]}</h1><div class="row"><span class="tag ${v.tier[v.target]==='MV'?'info':'good'}">${v.tier[v.target]}</span><button class="mid small" data-act=":device:visit:${v.tree.machineId}">${v.tree.device}</button></div></div></div>
          <div class="spread quantity"><span class="mid">合成数量</span>
            <div class="stepper row"><button data-act=":qty:${v.qty-1}" aria-label="减少数量" ${v.qty===1?'disabled':''}>${icon('minus','small')}</button>
            <input aria-label="合成数量" data-number=":qty:" inputmode="numeric" maxlength="2" title="输入 1 至 64" value="${v.qty}">
            <button data-act=":qty:${v.qty+1}" aria-label="增加数量" ${v.qty===64?'disabled':''}>${icon('plus','small')}</button></div></div>
          <div class="quick row">${[1,8,16,64].map(n=>`<button class="${v.qty===n?'active':''}" data-act=":qty:${n}">${n}</button>`).join('')}
          <button data-act=":max" title="按当前库存计算，上限 64" ${v.max?'':'disabled'}>最大</button></div>
        </section>
        <section class="materials">
          <div class="spread"><h3>基础物料 <span class="dim mono">${v.rows.length}</span></h3>
            <button class="filter ${v.onlyMissing?'active':''}" role="checkbox" aria-checked="${v.onlyMissing}" data-act=":filter"><i>${v.onlyMissing?icon('check','small'):''}</i> 只看缺料</button></div>
          <div class="spread captions"><span>物品</span><span>库存 / 需求</span></div>
          ${rows.map(r=>`<button class="spread material" data-act=":open:stock:${r.key}">
            <span class="row">${art(r.key,28)}<span class="ingredient">${v.names[r.key]}<small>${v.stores[r.store].name}</small></span></span>
            <span class="row mono"><span class="${r.lack?'bad':'mid'}">${r.stock}</span><span class="dim">/</span>${r.need}
            ${icon(r.lack?'warn':'check',r.lack?'bad small':'good small')}</span></button>`).join('')||'<p class="empty">所有物料充足</p>'}
        </section>
        <section class="cost">
          <div class="spread"><span class="row mid">${icon('clock','small')}预计耗时</span><b>${time(v.seconds)}</b></div>
          <div class="spread"><span class="row mid">${icon('bolt','small')}预计耗电</span><b class="mono">${energy(v.energy)}</b></div>
          <div class="spread small"><span>末步</span><code>${power(v.choices[v.target][v.tree.index])} · ${v.choices[v.target][v.tree.index].eu} EU/t</code></div>
          ${v.tree.blocked?`<button class="row warn" data-act=":device:visit:${v.blockId}">${icon('warn','small')} 检查设备或仓储 ${icon('next','small')}</button>`:
            !v.max?`<button class="missing" data-act=":inspect:${v.missing[0].key}">库存不足，查看仓库 ${icon('next','small')}</button>`:
            v.missing.length?`<button class="missing" data-act=":max">${icon('warn','small')} ${v.missing.length} 种物料不足 <span class="grow"></span>调整为 ${v.max} 件 ${icon('next','small')}</button>`:
            `<span class="row good">${icon('check','small')} 物料充足</span>`}
          <button class="btn primary preview" data-act=":preview">预览订单 ${icon('arrow')}</button>
        </section>
      </aside>`
    }

    function queue(v) {
      return `<section class="page">
        <div class="spread"><h1>订单队列</h1><button class="btn primary" data-act=":open:search">${icon('plus')} 新建订单</button></div>
        <p>离线演示按「推进一步」更新已核实的产量。暂停或急停后，恢复需重新核验。</p>
        ${v.orders.map(o=>{
          const active=v.live.some(t=>t.id===o.id)
          const running=o.state==='运行中'
          const action=`:order:${o.id}:`
          return `<article class="box stack">
            <div class="spread wrap">
              <div class="row">${art(o.item,46)} <div><h3>${v.names[o.item]} × ${o.count}</h3>
              <code class="dim small">${label(o)} · GEN ${o.gen}${o.device?' · '+o.device:''}</code></div></div>
              <div class="cluster"><span class="${running?'good':active?'warn':'dim'} tag">${o.state}</span>
              ${active?`${running?`<button class="btn" data-act="${action}step">推进一步 ${icon('next','small')}</button>`:''}
              <button class="btn" data-act="${action}${o.state==='已暂停'?'run':'pause'}">${o.state==='已暂停'?'恢复':'暂停'}</button>
              <button class="btn ghost" data-act=":open:cancel:${o.id}">取消</button>`:''}</div>
            </div>
            <div class="spread small"><span class="mid">已核实产量　${o.done} / ${o.count}</span>
              <code>${percent(o)}%</code></div>${bar(percent(o),running?'accent':'dim')}
            ${o.blocked?`<span class="warn small">${o.blocked}</span>`:''}
            ${o.id===141?'<button class="link small" data-act="open:logs">查看异常摘要</button>':''}
          </article>`
        }).join('')}</section>`
    }
    function dialog(v,name) {
      const [kind,key]=name.split(':')
      if (kind==='search') return picker.draw()
      if (kind==='stock') {
        const r=v.rows.find(row=>row.key===key)
        return {title:'物料详情',body:`
          <div class="spread"><h3 class="row">${art(key,48)}${v.names[key]}</h3>
          <span class="tag ${r.lack?'bad':'good'}">${r.lack?'缺 '+r.lack+' 件':'库存充足'}</span></div>
          <div class="box stack"><div class="spread"><span>库存来源</span><b>${v.stores[r.store].name}</b></div>
            <div class="spread"><span>可用库存</span><code>${r.stock}</code></div>
            <div class="spread"><span>本次需求</span><code>${r.need}</code></div>
            <small class="dim">${v.stock[key].issue||'容器同步 · 14:08:06 · v21 · 模拟快照'}</small></div>
          <button class="btn" data-act=":inspect:${key}">在仓库终端查看 ${icon('arrow')}</button>
          ${r.lack && v.max?`<button class="btn primary" data-act=":max">将合成数量调整为 ${v.max} 件</button>`:''}`}
      }
      if (kind==='route') return {title:'工艺路线',body:`
        <div class="spread">${artRow(v,key)}<small class="dim">按单次产出比较</small></div>
        ${key==='cable'?'<div class="notice warn">两条路线工时相同，可按耗电量选择并钉选。</div>':''}
        ${v.choices[key].map(r=>`<div class="box stack ${r.selected?'chosen':''}">
          <div class="spread"><b>${r.name}</b>${r.reason?'<span class="tag dim">已淘汰</span>':`<span class="row small accent">${r.pin?'已钉选':r.selected?'当前路线':''}</span>`}</div>
          ${r.reason?`<p class="small">${r.reason}</p>`:`
          <p class="small">${Object.entries(r.inputs).map(([id,n])=>v.names[id]+' × '+n).join('　')}</p>
          <div class="spread wrap"><code>${power(r)}　${r.seconds} s　${r.eu} EU/t</code>
          <small class="${r.missing?'bad':'good'}">全单缺料 ${r.missing} 种</small></div>
          <div class="spread"><button class="link small" data-act=":pin:${key}:${r.index}">${icon('pin','small')} ${r.pin?'取消钉选':'钉选到此档案'}</button>
          ${r.selected?'':`<button class="btn" data-act=":select:${key}:${r.index}">使用路线</button>`}</div>`}
        </div>`).join('')}
          ${[v.tree,...v.tree.children].filter(n=>n.key===key&&n.machineId).map(n=>`<button class="btn" data-act=":device:visit:${n.machineId}">${n.device} · 设备管理</button>`).join('')}`}
      if (kind==='review') {
        const block = v.flags.stopped?'急停生效，请先复位':v.flags.fault?'诊断异常，请先恢复写入':v.tree.blocked
        return {title:'订单预览',body:`
          <div class="spread">${artRow(v,v.target,44)}<b>× ${v.qty}</b></div>
          <div class="box stack">
            <div class="spread"><span class="mid">最终工艺</span><b>${v.tree.device}</b></div>
            <div class="spread"><span class="mid">预计耗时</span>${time(v.seconds)}</div>
            <div class="spread"><span class="mid">预计耗电</span>${energy(v.energy)}</div>
          </div>
          ${block?`<div class="notice bad">${block}</div>${v.tree.blocked?`<button class="btn" data-act=":device:visit:${v.blockId}">检查设备或仓储</button>`:''}`:
            v.missing.length?`<div class="notice bad">物料不足，暂不能提交。${v.missing.map(r=>`<div class="spread"><span>${v.names[r.key]}</span><b>缺 ${r.lack} 件</b></div>`).join('')}</div>
              ${v.max?`<button class="btn primary" data-act=":max">调整为可合成的 ${v.max} 件</button>`:
              `<button class="btn" data-act=":inspect:${v.missing[0].key}">查看仓库</button>`}`:
            `<p>库存满足当前计划。提交仅创建模拟订单，不会操作游戏。</p>
            <button class="btn primary" data-act=":submit">确认提交订单 ${icon('arrow')}</button>`}`}
      }
      if (kind==='cancel') return {title:'取消订单 #0'+key, body:`<p>停止后续步骤，保留已核实的产量和未决限制。</p>
        <button class="btn danger" data-act=":order:${key}:cancel">确认取消</button>`}
      return management.dialog(v,kind,key)
    }
    return {
      nav:[
        {id:'terminal',label:'合成终端',icon:'hammer',draw:terminal,drop:'drop'},
        {id:'warehouse',label:'仓库终端',icon:'layers',draw:v=>warehouse.draw(v,large?fixture:null),drop:'inspect'},
        {id:'queue',label:'订单队列',icon:'queue',draw:queue,badge},
        {id:'binding',label:'设备管理',icon:'machine',draw:management.draw}
      ],
      hud:[{id:'progress',draw:status}],
      tools:[{id:'shortcut',draw:()=>`<button class="side-button" data-act=":open:search" title="选择合成目标" aria-label="选择合成目标">${kit.glyph('plus')}</button>`}],
      settings:[{id:'preferences',draw:v=>`<div class="spread box"><span class="mid">已钉选路线 · ${Object.values(v.choices).flat().filter(r=>r.pin).length}</span>
        <button class="link" data-act=":unpin">清除偏好</button></div>`}],
      read:model.read, dialog, afterDraw,
      afterDialog(layer,v) {picker.bind(layer,v)},
      suspend(reason) {model.suspend(); if (reason==='停用') { observer?.disconnect(); explorer.detach() }},
      command(parts,flags) {
        const [op,key,arg] = parts
        if (op==='sample') {large=key==='open';warehouse.reset();return {page:'terminal'}}
        if (large && (op==='preview'||op==='submit')) return {message:'复杂示例仅供浏览，请先选择普通配方'}
        if (op==='direction') {vertical=!vertical;scale('reset');return}
        if (op==='page') return {page:key}
        if (op==='open') return {open:parts.slice(1).join(':')}
        if (op==='zoom') {scale(key);return {local:true}}
        const result=model.command(parts,flags)
        if (result?.page==='terminal') {
          if (['target','drop','plan'].includes(op)) picker.remember(key)
          if (large) warehouse.reset()
          large=false;scale('reset')
        }
        if (op==='inspect' && result?.page) warehouse.reset()
        if (op==='store') {warehouse.reset(key);return {page:'warehouse'}}
        if (arg==='cancel') return {...result,close:true}
        return result
      }
    }
  }}
}
