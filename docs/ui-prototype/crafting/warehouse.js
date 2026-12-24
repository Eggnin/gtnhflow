// Presentation-only filters. Selection and planning are plugin commands.
function warehouseView({icon},art) {
  const initial=()=>({query:'',source:'all',filter:'all',sort:'default',scroll:0})
  let filters=initial()

  function draw(v,sample) {
    const goal=sample?.nodes[0]||{key:v.target,name:v.names[v.target],qty:v.qty}
    return `<div class="warehouse">
      <section class="stock-browser">
        <div class="spread wrap">
          <h3 class="row">${icon('layers','accent')} 仓库终端</h3>
          <button class="mid small" data-act=":page:terminal">${art(goal.key,26)} ${goal.name} × ${goal.qty} ${icon('next','small')}</button>
        </div>
        <div class="row wh-query">
          <label class="search field" data-item-drop="inspect">${icon('search')}<input type="search" placeholder="搜索库存或从 NEI 拖入" aria-label="搜索仓库"></label>
          <select aria-label="库存来源"><option value="all">全部来源</option>
            ${Object.entries(v.stores).map(([id,s])=>`<option value="${id}">${s.name}</option>`).join('')}</select>
        </div>
        <div class="spread wrap">
          <div class="group" aria-label="库存筛选">
            <button data-filter="all" data-log="库存 · 全部">全部</button>
            ${sample?`<button data-filter="missing" data-log="库存 · 示例缺料">示例缺料 ${sample.shortages.length}</button>`:`
            <button data-filter="need" data-log="库存 · 本单用料">本单用料 ${v.rows.length}</button>
            <button data-filter="missing" data-log="库存 · 仅缺料">仅缺料 ${v.missing.length}</button>`}
          </div>
          <select aria-label="排序"><option value="default">默认排序</option><option value="desc">数量降序</option>
            <option value="asc">数量升序</option><option value="name">名称排序</option></select>
        </div>
        <div class="stock-grid" aria-label="仓库物品"></div>
        <div class="spread small dim"><span class="stock-total"></span><span class="stock-hover"></span></div>
      </section>
      <aside class="stock-details stack" aria-live="polite"></aside>
    </div>`
  }

  function details(v,key,row,sample) {
    if (!key) return '<p class="empty">没有匹配的库存物品</p>'
    const item=v.stock[key], source=v.stores[item.store], spec=v.choices[key]?.find(r=>r.selected)
    const amount=Math.min(row?.lack||1,64)
    return `<div class="spread"><h3>物品详情</h3><span class="dim small">模拟快照</span></div>
      <div class="row"><div class="goal-art">${art(key,44)}</div>
        <div><h2>${v.names[key]}</h2><span class="${item.issue?'warn':'good'}">可用 ${item.available} 件</span></div></div>
      <div class="box stack">
        <div class="spread"><span class="mid">${sample?'示例需求':'本单需求'}</span><b>${row?row.need+' 件':sample?'未列入示例缺料':'未使用'}</b></div>
        ${row?`<div class="spread"><span class="mid">${sample?'示例缺口':'缺口'}</span><b class="${row.lack?'bad':'good'}">${row.lack} 件</b></div>`:''}
        ${sample?'<small class="dim">示例缺料固定，仅供浏览。仓储授权只影响普通配方。</small>':''}
      </div>
      <div class="stack wh-source">
        <div class="spread"><button class="link" data-act=":device:visit:${item.store}">${icon('cube','small')}${source.name}${icon('next','small')}</button><span class="tag ${item.issue?'warn':'good'}">${item.issue?'未计入':'已计入'}</span></div>
        ${item.issue?`<small class="warn">实测 ${item.qty} 件 · ${item.issue}</small>`:''}
        <code class="mid">${source.pos}</code>
        <small class="dim">容器同步 · 14:08:06 · v21</small>
      </div>
      ${item.store==='drawers'?`<div class="stack wh-source">
        <div class="spread"><b>AE2 终端</b><span class="tag dim">共享视图</span></div>
        <small class="mid">${v.stores.network.pos} · 与抽屉共享同一批库存，未重复计入。</small></div>`:''}
      ${key==='dust'?'<div class="notice warn">旧缓存估算 40 件 · 14:05:12 · v18<br>以最新同步的 24 件为准。</div>':''}
      <div class="wh-action stack">
        ${sample&&spec?`<button class="btn primary" data-act=":target:${key}">设为普通配方目标 ${icon('arrow')}</button>`:
          spec?`<div class="spread small"><span class="dim">可用工艺</span><span>${spec.name}</span></div>
          <button class="btn primary" data-act=":plan:${key}:${amount}">${row?.lack?'规划补缺 × '+amount:'设为合成目标'} ${icon('arrow')}</button>
          <small class="dim">${row?.lack>64?'单次最多规划 64 件。':''}仅展开配方树，不取物或下单。</small>`:
        '<p class="small">该原料暂无演示配方。</p>'}
      </div>`
  }

  function bind(main,v,sample) {
    const grid=main.querySelector('.stock-grid')
    const input=main.querySelector('.wh-query input')
    const [source,sort]=main.querySelectorAll('.warehouse select')
    const toggles=main.querySelectorAll('[data-filter]')
    const hover=main.querySelector('.stock-hover')
    // Other nodes in the large example reuse sprites and are not inventory identities.
    const rows=sample?new Map(sample.shortages.map(n=>[n.key,{need:n.qty,lack:n.lack}])):
      new Map(v.rows.map(r=>[r.key,r]))
    input.value=filters.query
    source.value=filters.source
    sort.value=filters.sort
    const stockKeys=Object.keys(v.stock)
    function display() {
      const query=filters.query.trim().toLowerCase()
      const keys=stockKeys.filter(k=>
        (filters.source==='all'||v.stock[k].store===filters.source) &&
        (filters.filter==='all'||(filters.filter==='need'?rows.has(k):rows.get(k)?.lack)) &&
        v.names[k].toLowerCase().includes(query))
      const cmp={
        default:(a,b)=>Number(rows.has(b))-Number(rows.has(a)),
        desc:(a,b)=>v.stock[b].qty-v.stock[a].qty,
        asc:(a,b)=>v.stock[a].qty-v.stock[b].qty,
        name:(a,b)=>v.names[a].localeCompare(v.names[b],'zh-CN')
      }
      keys.sort(cmp[filters.sort])
      const selected=keys.includes(v.inspected)?v.inspected:keys[0]
      grid.innerHTML=keys.map(k=>{
        const row=rows.get(k), qty=v.stock[k].qty
        return `<button class="wh-slot" data-act=":look:${k}" data-key="${k}" aria-pressed="${k===selected}"
          title="${v.names[k]} × ${qty} · ${v.stores[v.stock[k].store].name}" aria-label="${v.names[k]} ${qty} 件">
          ${art(k,40)}${row?`<i class="pip ${row.lack?'bad':'good'}"></i>`:''}<span>${qty}</span></button>`
      }).join('')||'<div class="empty">没有匹配的物品，试试其他来源或关键词。</div>'
      main.querySelector('.stock-details').innerHTML=details(v,selected,rows.get(selected),sample)
      main.querySelector('.stock-total').textContent=`${keys.length} / ${stockKeys.length} 种`
      for (const el of toggles) el.classList.toggle('active',filters.filter===el.dataset.filter)
      hover.textContent='已合并共享库存'
      grid.scrollTop=filters.scroll
      if (!filters.scroll && selected===v.inspected) {
        const el=grid.querySelector('[aria-pressed=true]')
        if (el.offsetTop+el.offsetHeight>grid.clientHeight) grid.scrollTop=el.offsetTop
      }
    }
    const change=(key,value)=>{ filters[key]=value; filters.scroll=0; display() }
    grid.onscroll=()=>filters.scroll=grid.scrollTop
    grid.onpointerover=e=>{
      const key=e.target.closest('[data-key]')?.dataset.key
      if (key) hover.textContent=v.names[key]+' × '+v.stock[key].qty
    }
    grid.onpointerleave=()=>hover.textContent='已合并共享库存'
    input.oninput=()=>change('query',input.value)
    source.onchange=()=>change('source',source.value)
    sort.onchange=()=>change('sort',sort.value)
    for (const button of toggles) button.onclick=()=>change('filter',button.dataset.filter)
    display()
  }
  return {draw,bind,reset(source='all'){filters={...initial(),source}}}
}
