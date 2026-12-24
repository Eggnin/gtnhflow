// Generic host for the offline review. All state is scoped to this instance.
function mountPrototype(root, kit, plugins, createFrame) {
  const {icon, glyph, square, toggle, freeze} = kit
  const themes = {alloy:['合金灰','#a6bedc'],foundry:['熔炉橙','#ff923e'], cryogenic:['冷却蓝','#53d9f5'], quartz:['石英白','#c8e3e3']}
  const registry = new Map()
  const slots = ['nav','hud','tools','settings']
  const events = []
  let current, modal, lastTrigger, timer
  let restricted = true, stopped = false, fault = false, gap = false
  let theme = 'alloy'
  const flags = () => freeze({stopped, fault})
  const log = (category, message) => {
    const now = new Date()
    const time = now.toTimeString().slice(0,8) + '.' + String(now.getMilliseconds()).padStart(3,'0')
    events.unshift(freeze({time,category,message}))
  }
  const prefs = id => {
    const key = 'flow.demo.world-01.' + id
    return {
      child(name) {return prefs(id+'.'+name)},
      read() {
        try { return JSON.parse(localStorage.getItem(key)) }
        catch { log('DIAGNOSTICS_HEALTH','无法读取演示偏好，使用初始值') }
      },
      save(value) {
        try { localStorage.setItem(key,JSON.stringify(value)) }
        catch { log('DIAGNOSTICS_HEALTH','无法保存演示偏好，仅在本页生效') }
      }
    }
  }
  function connect(plugin) {
    if (registry.has(plugin.id)) throw Error('插件 ID 重复')
    const handle = plugin.install(kit, prefs(plugin.id))
    const ids = new Set()
    for (const key of slots) {
      for (const item of handle[key] || []) {
        if (ids.has(item.id)) throw Error('插座 ID 重复')
        ids.add(item.id)
      }
    }
    registry.set(plugin.id,handle)
  }
  function suspend(reason) {
    for (const handle of registry.values()) handle.suspend(reason)
    log('TASK_LIFECYCLE',reason + '，停止派发并释放模拟输入')
  }
  function emergency() {
    if (stopped) return
    stopped = true
    suspend('急停')
    modal = null
    log('UI_ACTION','急停')
    render()
    notify('已急停。任务已暂停，待核对资源保留。')
  }
  function notify(message) {
    const el = root.querySelector('#toast')
    el.textContent = message
    clearTimeout(timer)
    timer = setTimeout(()=>el.textContent='',3200)
  }

  root.innerHTML = `<header></header><div id="alert" role="alert"></div><main></main><footer></footer>
    <div id="layer"></div><div id="toast" role="status"></div>`
  const main = root.querySelector('main')
  const layer = root.querySelector('#layer')
  const panes=createSplitters(root,prefs('panes'),message=>log('UI_ACTION',message))
  const frame = createFrame(prefs('layout'), message=>log('UI_ACTION',message))
  const tool=(id,label,op,extra='')=>`<button class="side-button" data-act="${op}" title="${label}" aria-label="${label}">${glyph(id)}${extra}</button>`
  function render() {
    const views = [...registry].map(([id,h])=>({id,h,vm:h.read(flags())}))
    const entries = key => views.flatMap(({id,h,vm})=>
      (h[key]||[]).map(e=>({...e, owner:id, vm, key:id+':'+e.id})))
    const blocks = key => entries(key).map(e=>`<div class="row" data-owner="${e.owner}">${e.draw(e.vm)}</div>`).join('')
    const pages = entries('nav')
    const active = pages.find(e=>e.key===current) || pages[0]
    current = active?.key
    document.documentElement.dataset.theme = theme
    root.querySelector('header').innerHTML = `
      <div class="rack" ${pages.length?'':'hidden'}>
        <nav aria-label="工作区">${pages.map(e=>`
          <button aria-label="${e.label}" title="${e.label}" class="side-button ${current===e.key?'active':''}" data-act="nav:${e.key}"
            ${e.drop?`data-item-drop="${e.drop}" data-owner="${e.owner}"`:''}>${glyph(e.icon)}${e.badge?.(e.vm)||''}</button>
        `).join('')}</nav>
      </div>
      <div class="tools">
        ${tool('stop',stopped?'复位急停':'急停 (F8)',stopped?'open:resume':'stop')}
        ${tool(restricted?'warn':'shield','待核对资源','open:verify',`<span class="tag">${+restricted}</span>`)}
        ${blocks('tools')}
      </div>`
    root.querySelector('#alert').innerHTML = fault || stopped ?
      `<button data-act="open:${fault?'logs':'resume'}">${icon('warn','small')}${fault?'黑匣子写入失败 · 记录有缺口，已停止接纳新动作':'急停生效 · 已释放控制权，查看复位选项'} ${icon('next','small')}</button>` : ''
    main.dataset.owner = active?.owner || ''
    main.innerHTML = active ? active.draw(active.vm) : `<div class="page">
      <h1>平台状态</h1><div class="box stack"><h3 class="row">${icon('plug','accent')} 暂无启用的插件</h3>
      <p>导航、工具栏、状态栏和设置中的插件入口已移除。仍可核对资源、查看本地日志或急停。</p>
      <div><button class="btn primary" data-act="open:settings">管理插件</button></div></div></div>`
    root.querySelector('footer').innerHTML =
      `<b class="wordmark">GTNH Flow</b>
      <span class="row ${fault||stopped?'bad':'good'}"><i class="pip"></i>${stopped?'已急停':fault?'诊断异常':'就绪'}</span>
      <span class="grow"></span>${blocks('hud')}
      <div class="utilities" role="group" aria-label="平台工具">
        <button data-act="open:logs:dir" class="${fault?'bad':''}" title="黑匣子 · 本地日志" aria-label="黑匣子 · 本地日志">${glyph('log')}<span class="label">${fault?'写入异常':'黑匣子'}</span></button>
        <button data-act="open:settings" title="设置" aria-label="设置">${glyph('gear')}</button>
        <button data-act="layout:fill" aria-keyshortcuts="O">${glyph('width')}<span hidden></span></button>
        <button data-act="layout:lock">${glyph(panes.locked?'locked':'unlock')}</button>
      </div>`
    const dialog = modal && (modal.owner
      ? registry.get(modal.owner)?.dialog(views.find(v=>v.id===modal.owner).vm, modal.name)
      : platformDialog(modal.name,entries('settings')))
    layer.innerHTML = dialog ? `<section class="dialog ${dialog.wide?'wide':''}" role="dialog" aria-labelledby="dialog-title" data-owner="${modal.owner||''}">
      <div class="dialog-head spread"><h2 id="dialog-title">${dialog.title}</h2>${square('x','关闭','close','ghost')}</div>
      <div class="dialog-body stack">${dialog.body}</div></section>` : ''
    main.inert = !!dialog
    root.querySelector('footer').inert = !!dialog
    panes.apply()
    frame.sync(!!dialog)
    if (dialog) (layer.querySelector('[autofocus]')||layer.querySelector('button'))?.focus({preventScroll:true})
    if (active) registry.get(active.owner).afterDraw?.(main,active.vm)
    if (modal?.owner) registry.get(modal.owner).afterDialog?.(layer,views.find(v=>v.id===modal.owner).vm)
  }

  function platformDialog(name,settings) {
    if (name==='settings') return {title:'设置', body:`
      ${frame.settings()}
      <h4>界面主题</h4>
      <div class="row wrap">${Object.entries(themes).map(([id,[label,color]])=>
        `<button class="swatch ${theme===id?'active':''}" data-act="theme:${id}"><i style="background:${color}"></i>${label}</button>`).join('')}</div>
      <hr class="line"><h4>插件管理</h4>
      ${plugins.map(p=>`<div class="spread"><div><b>${p.label}</b><p class="small">${registry.has(p.id)?'已接入导航、状态栏、快捷工具和设置':'未启用 · 保留当前档案偏好'}</p></div>
        ${toggle(p.label,registry.has(p.id),'toggle:'+p.id)}</div>`).join('')}
      ${settings.map(e=>`<div data-owner="${e.owner}">${e.draw(e.vm)}</div>`).join('')}
      <hr class="line"><div class="spread"><span class="dim">离线交互原型 · 无游戏连接</span>
      <button class="link" data-act="open:logs">诊断演示 ${icon('next','small')}</button></div>`}
    if (name==='resume') return {title:'急停已生效',body:`<p>已停止派发，旧任务代次失效。复位后仍需手动恢复每个任务，尚未核对的资源继续隔离。</p>
      <button class="btn primary" data-act="reset">复位急停</button>`}
    if (name==='verify') return {title:'待核对资源',body:restricted ? `
      <div class="spread"><h3>大箱 · 槽位 12</h3><span class="tag warn">UNKNOWN</span></div>
      <div class="box stack"><span class="row">${icon('target','accent')} 主世界 <code>X 1280　Y 64　Z -742</code></span>
        <hr class="line"><div class="spread"><span class="dim">预期数量</span><b>铁锭 × 15</b></div>
        <div class="spread"><span class="dim">实测数量</span><b class="warn">铁锭 × 16</b></div>
        <small class="dim">容器同步 · 14:06:32 · v18 · 证据冲突</small></div>
      <div class="notice warn">回执超时，无法确认操作是否生效。仅隔离该大箱及其另一半，不重发操作。解除后不会自动续跑。</div>
      <label class="row"><input type="checkbox" id="verified">我已在现场核对过两侧箱子和背包</label>
      <button class="btn primary" data-act="release" disabled>确认并解除限制</button>` :
      `<div class="empty">${icon('shield','good')} 当前没有待核对的资源</div>`}
    if (name.startsWith('logs')) return logsDialog(name)
  }

  function logsDialog(name) {
    const tab = name.split(':')[1] || 'summary'
    const summary = `<div class="box stack">
      <div class="spread"><b>任务 #0141　·　中文摘要</b><span class="tag warn">待确认</span></div>
      <p>14:06:32　大箱源槽与预期差一件，等待同步超时。无法确认物品是否已取出，已停止操作。</p>
      <code class="small mid">A-181　UNKNOWN　/　X 1280　Y 64　Z -742</code>
      <hr class="line"><div class="spread"><span class="dim small">${restricted?'相关资源仍在隔离':'玩家已核对，原结论保留'}</span>
      <button class="link" data-act="open:verify">待核对资源 ${icon('next','small')}</button></div></div>`
    const directory = `<div class="box stack">
      <h4 class="row">${icon('folder','accent')} logs/gtnhflow/</h4>
      <code>world-sessions/20261223_S01/</code><button class="link" data-act="open:logs:events">timeline.jsonl　·　世界时间线</button>
      <hr class="line"><code>sessions/20261223_T0141/</code>
      <button class="link" data-act="open:logs:summary">summary.md　·　首因复盘</button>
      <code class="dim">timeline.jsonl　 snapshots/</code>
      <p class="small">模拟目录。游戏中按原始坐标本地保存，不采集凭据或聊天，不自动上传。此页面不访问磁盘上的游戏日志。</p></div>`
    return {title:'黑匣子 · 本地日志',wide:true,body:`
      <div class="group">${[['summary','任务摘要'],['events','世界时间线'],['dir','本地目录']].map(([key,label])=>
        `<button class="${tab===key?'active':''}" data-act="open:logs:${key}">${label}</button>`).join('')}</div>
      ${gap?`<div class="notice bad">${fault?'写入失败，已暂停新动作':'写入已恢复，旧任务需手动恢复'} · 模拟归档不完整，缺失序号 182–186。</div>`:''}
      ${tab==='dir'?directory:tab==='events'?`<div class="events">${events.map(e=>
        `<div class="row"><span class="mono dim">${e.time}</span><code class="info">${e.category}</code><span>${e.message}</span></div>`).join('')}</div>`:summary}
      <div class="spread wrap"><span class="row ${fault?'bad':'good'}"><i class="pip"></i>${fault?'写入异常':'写入正常'}<span class="dim small">· 本地模拟</span></span>
      <button class="btn" data-act="fault">${fault?'模拟恢复写入':'模拟写入故障'}</button></div>`}
  }

  function act(action,owner) {
    const [op,...parts] = action.split(':')
    const key = parts.join(':')
    if (op==='stop') return emergency()
    if (op==='layout') {
      if(key==='lock') {
        panes.toggle()
        root.querySelector('[data-act="layout:lock"]').innerHTML=glyph(panes.locked?'locked':'unlock')
        frame.sync(!!modal)
        notify(panes.locked?'布局已锁定 · 仍可浏览配方图':'布局已解锁 · 拖动分隔条调整大小')
        return
      }
      if(panes.locked) return notify('请先点击右下角的锁，解锁布局')
      if(key==='reset') panes.reset()
      return frame.change(key)
    }
    if (!op && !registry.has(owner)) return
    const before = modal
    const oldPage = current
    let scrollTop=false
    log('UI_ACTION', (owner || '平台') + ' / ' + action)
    if (!op) {
      const response = registry.get(owner).command(parts,flags()) || {}
      scrollTop=response.scrollTop
      if (response.page) { current=owner+':'+response.page; modal=null }
      if (response.open) modal={owner,name:response.open}
      if (response.close) modal=null
      if (response.message) notify(response.message)
      if (response.event) log(...response.event)
      if (response.local) return
    } else if (op==='open') modal={name:key}
    else if (op==='close') modal=null
    else if (op==='nav') { current=key; modal=null }
    else if (op==='theme') { theme=key; prefs('theme').save(key) }
    else if (op==='toggle') {
      if (registry.has(key)) {
        registry.get(key).suspend('停用')
        registry.delete(key)
        log('TASK_LIFECYCLE','插件已停用 · '+key)
      } else connect(plugins.find(p=>p.id===key))
    } else if (op==='release' && layer.querySelector('#verified')?.checked) {
      restricted=false
      modal=null
      log('TASK_LIFECYCLE','已手动解除大箱限制')
      notify('已解除大箱限制，未重发操作')
    } else if (op==='reset') { stopped=false; modal=null; notify('急停已复位，任务保持暂停') }
    else if (op==='fault') {
      fault = !fault
      if (fault) { gap=true; suspend('诊断故障') }
      log('DIAGNOSTICS_HEALTH',fault?'写入失败，归档有缺口':'写入恢复，已标记缺口')
    }
    if (!before && modal) lastTrigger = action
    render()
    if (oldPage!==current || scrollTop) main.scrollTop=0
    if (before && !modal && lastTrigger) root.querySelector(`[data-act="${lastTrigger}"]`)?.focus({preventScroll:true})
  }
  root.addEventListener('click', e=>{
    if (e.target===layer) return act('close')
    const control=e.target.closest('[data-log]')
    if (control) log('UI_ACTION',control.dataset.log)
    const el = e.target.closest('button[data-act]')
    if (el) act(el.dataset.act, el.closest('[data-owner]')?.dataset.owner)
  })
  root.addEventListener('input', e=>{
    const field=e.target
    if (!field.dataset.number) return
    const caret=field.selectionStart
    field.value=field.value.replace(/\D/g,'')
    if (!field.value) return
    act(field.dataset.number + Number(field.value),field.closest('[data-owner]').dataset.owner)
    const next=main.querySelector('input[data-number]')
    next?.focus({preventScroll:true})
    next?.setSelectionRange(caret,caret)
  })
  root.addEventListener('focusout', e=>{
    if (e.target.dataset.number && !e.target.value) e.target.value=e.target.defaultValue
  })
  root.addEventListener('change', e=>{
    if (e.target.matches('select[aria-label],input[aria-label]:not([data-number])')) log('UI_ACTION',e.target.getAttribute('aria-label'))
    if (e.target.id==='verified') layer.querySelector('[data-act="release"]').disabled=!e.target.checked
  })
  document.addEventListener('keydown',e=>{
    if (e.defaultPrevented || e.repeat || e.altKey || e.ctrlKey || e.metaKey) return
    if (e.key==='F8') { e.preventDefault(); emergency() }
    if (e.key==='Escape' && modal) act('close')
    if (e.key.toLowerCase()==='o' && !e.isComposing && !e.target.matches('input,select,textarea')) {
      e.preventDefault()
      act('layout:fill')
    }
    if (!modal && e.key==='/' && !e.target.matches('input,select,textarea')) {
      const trigger = root.querySelector('[aria-keyshortcuts="/"]')
      if (trigger) { e.preventDefault(); trigger.click() }
    }
  })
  const stored = prefs('theme').read()
  if (typeof stored==='string' && Object.hasOwn(themes,stored)) theme=stored
  plugins.forEach(connect)
  log('TASK_LIFECYCLE','世界会话 S01 · 模拟数据')
  render()
  return (zone,key)=>{
    if (modal || !root.contains(zone) || !/^[a-zA-Z0-9-]+$/.test(key)) return
    act(':'+zone.dataset.itemDrop+':'+key,zone.closest('[data-owner]')?.dataset.owner)
  }
}
