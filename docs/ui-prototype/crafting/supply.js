// In the wide terminal a compact view shares the warehouse and order snapshots.
function supplyView({icon,bar,divider},art) {
  let query='',scroll=0
  function draw(v) {
    const needs=new Map(v.rows.map(r=>[r.key,r]))
    const keys=Object.keys(v.stock).sort((a,b)=>Number(needs.has(b))-Number(needs.has(a)))
    return `<section class="supply" data-pane="left">
      <button class="spread supply-title" data-act=":page:warehouse" data-item-drop="inspect">
        <b class="row">${icon('layers')} 仓库终端</b><span class="row">${keys.length} 种 ${icon('next','small')}</span>
      </button>
      <label class="search field" data-item-drop="inspect">${icon('search')}<input type="search" aria-label="筛选仓库" placeholder="搜索库存…"></label>
      <div class="supply-grid">
        ${keys.map(key=>{
          const item=v.stock[key], row=needs.get(key), label=`${v.names[key]} × ${item.qty} · ${v.stores[item.store].name}`
          return `<button class="wh-slot" data-item-key="${key}" aria-label="${label}" title="${label}" data-name="${v.names[key]}" data-act=":inspect:${key}">
            ${art(key,36)}${row?`<i class="pip ${row.lack?'bad':'good'}"></i>`:''}<span>${item.qty}</span></button>`
        }).join('')}<p class="empty" hidden>没有匹配的物品</p>
      </div>
      <small class="slot-caption">点击查看来源 · 拖至合成目标</small>
      ${divider('queue','上下拖动调整订单区高度',true)}
      <button class="spread supply-title" data-act=":page:queue"><b class="row">${icon('queue')} 订单队列</b>
        <span class="row">${v.live.length} 项 ${icon('next','small')}</span></button>
      <div class="short-queue" data-pane="queue">${v.live.map(o=>
        `<button class="row" data-act=":page:queue">${art(o.item,32)}
          <span class="grow"><span class="spread"><b>${v.names[o.item]}</b><code>${o.done}/${o.count}</code></span>
            ${bar(100*o.done/o.count,'good')}</span><small>${o.state}</small></button>`
      ).join('')||'<small class="dim">暂无活动订单</small>'}</div>
    </section>`
  }
  function bind(main) {
    const grid=main.querySelector('.supply-grid')
    const input=main.querySelector('.supply input')
    const caption=main.querySelector('.slot-caption')
    const hint=caption.textContent
    function filter() {
      query=input.value
      for (const el of grid.querySelectorAll('button')) el.hidden=!el.dataset.name.includes(query.trim())
      grid.querySelector('p').hidden=!!grid.querySelector('button:not([hidden])')
    }
    input.value=query
    filter()
    grid.scrollTop=scroll
    grid.onscroll=()=>scroll=grid.scrollTop
    input.oninput=()=>{filter();grid.scrollTop=0}
    grid.onpointerover=e=>caption.textContent=e.target.closest('button')?.title||hint
    grid.onpointerleave=()=>caption.textContent=hint
  }
  return {draw,bind}
}
