// Simulated neighbouring game UI. No access to plugin state or execution.
function createSidePreview(host, catalog, art) {
  const saved=new Set([0,1,2,3,4,6,7,8,10,12,15,20,34,38,46,51])
  const rail=(side,label)=>`<section class="rail ${side}" aria-label="${label}模拟">
    <div class="rail-head"><strong>${label}</strong>
    <div class="paging"><button aria-label="${label}上一页" data-step="-1">◀</button><span></span>
    <button aria-label="${label}下一页" data-step="1">▶</button></div></div>
    <div class="slots"></div></section>`
  host.innerHTML=rail('left','NEI 收藏')+rail('right','NEI 物品')+
    '<label class="item-search"><span>NEI</span><input type="search" placeholder="搜索物品" aria-label="NEI 物品搜索" autocomplete="off"></label><div class="game-tip" hidden></div>'
  const search=host.querySelector('input'), tip=host.querySelector('.game-tip')
  const pages={left:0,right:0}
  let cols,unit
  function populate(side) {
    const rail=host.querySelector('.'+side)
    rail.hidden=!cols[side]
    if (rail.hidden) return
    const list=side==='left'?[...saved]:catalog.map((_,i)=>i).filter(i=>catalog[i].name.includes(search.value.trim()))
    const slots=rail.querySelector('.slots')
    const perPage=Math.max(1,Math.floor(slots.clientHeight/unit))*cols[side]
    const count=Math.max(1,Math.ceil(list.length/perPage))
    const page=pages[side]=Math.min(count-1,pages[side])
    rail.querySelector('.paging span').textContent=`${page+1}/${count}`
    for (const b of rail.querySelectorAll('[data-step]')) {
      b.disabled=count===1
      b.onclick=()=>{pages[side]=(page+Number(b.dataset.step)+count)%count;populate(side)}
    }
    slots.innerHTML=list.slice(page*perPage,(page+1)*perPage).map(i=>
      `<button data-index="${i}" data-item-key="${catalog[i].key}" aria-label="${catalog[i].name}" aria-pressed="${saved.has(i)}">${art(catalog[i].key)}</button>`).join('')
    if (!list.length) slots.innerHTML='<small style="grid-column:1/-1;text-align:center">无物品</small>'
  }
  host.addEventListener('click',e=>{
    const el=e.target.closest('[data-index]')
    if (!el) return
    const i=Number(el.dataset.index)
    if (saved.has(i)) saved.delete(i)
    else saved.add(i)
    populate('left'); populate('right')
    tip.hidden=true
  })
  host.onpointermove=e=>{
    const el=e.target.closest('[data-index]')
    tip.hidden=!el || host.hasAttribute('data-dragging')
    if (tip.hidden) return
    const i=Number(el.dataset.index)
    tip.textContent=catalog[i].name+'　·　拖至合成目标 / 单击'+(saved.has(i)?'移出收藏':'加入收藏')
    tip.style.left=Math.max(4,Math.min(innerWidth-tip.offsetWidth-6,e.clientX+15))+'px'
    tip.style.top=Math.min(innerHeight-tip.offsetHeight-6,e.clientY+15)+'px'
  }
  host.onpointerleave=()=>tip.hidden=true
  search.oninput=()=>{pages.right=0;populate('right')}
  return {
    inert(on) {host.inert=on;tip.hidden=true},
    layout(next,size) {
      cols=next;unit=size
      host.style.setProperty('--slot',size+'px')
      host.querySelector('label').hidden=!cols.right
      populate('left'); populate('right')
    }
  }
}
