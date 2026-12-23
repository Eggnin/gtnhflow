// Neighbouring game UI, outside the mod. Stand-in sprites and bookmarks only.
function createSidePreview(host, art) {
  const metals=[
    ['铁','#c3c8ce'],['铜','#ed8a47'],['金','#f3d452'],['锡','#dde9fd'],
    ['铅','#8081ac'],['银','#afd3de'],['青铜','#cd813e'],['精钢','#858f9d'],
    ['铝','#a4c1e2'],['钛','#c89bd5'],['钨','#54576a'],['镍','#d8d6ab'],
    ['铂','#88dee9'],['锌','#e8e0bf'],['钴','#4779dc'],['铱','#c4e4ec'],
    ['铬','#e395ae'],['铍','#70cda8'],['锰','#989aab'],['钯','#bcac7b']
  ]
  const wrap=(color,paths)=>`<svg viewBox="0 0 24 24" aria-hidden="true" shape-rendering="crispEdges"
    style="color:${color}" fill="currentColor">${paths}</svg>`
  const block=(color,front)=>wrap(color,`<path d="M1 6 12 1 23 6v12l-11 5-11-5Z"/>
    <path fill="#ffffff50" d="M1 6 12 1 23 6l-11 5Z"/>
    <path fill="#0005" d="M23 6v12l-11 5V11Z"/><path fill="#0002" d="M1 6v12l11 5V11Z"/>
    <path fill="none" stroke="#0007" d="M1 6 12 1 23 6v12l-11 5-11-5Z"/>
    <g transform="matrix(1 .45 0 1 2 7)">${front}</g>`)
  const shapes=[
    ['机壳',c=>block(c,'<path fill="#15142077" d="M1 1h8v8H1z"/><path d="M2 2h6v6H2z"/><path fill="#fff6" d="M2 2h6v1H2z"/>')],
    ['发电机',c=>block(c,'<path fill="#111827" d="M1 1h8v8H1z"/><path fill="#ff9939" d="M2 3h6v2H2z"/><path fill="#cddce3" d="M2 6h5v1H2z"/>')],
    ['矿石',c=>block('#808084',`<path fill="#444" d="M1 2h7v2H1zm1 4h5v3H2z"/><path fill="${c}" d="M0 1h3v3H0zm5 1h3v2H5zM2 5h4v3H2zm5 3h2v2H7z"/><path transform="matrix(1 -.9 0 1 11 0)" fill="${c}" d="M0 3h3v3H0zm4-1h3v2H4zM4 6h4v3H4z"/>`)],
    ['锭',c=>wrap(c,'<path d="M2 13 13 5h7l2 7-11 8H2z"/><path fill="#fff6" d="M2 13 13 5h7l-11 8z"/><path fill="#fff9" d="M3 13 14 5h3L6 13z"/><path fill="#0004" d="M9 13 20 5l2 7-11 8z"/>')],
    ['板',c=>wrap(c,'<path d="M1 14 14 4l9 6v3L10 22l-9-5z"/><path fill="#0005" d="M1 14l9 5 13-9v3L10 22l-9-5z"/><path fill="#fff9" d="M2 14 14 4l2 2L5 15z"/>')],
    ['齿轮',c=>wrap(c,'<path fill-rule="evenodd" d="M9 1h6v3h2l2-1 3 4-2 2v1h3v5h-3v2l2 2-4 3-2-2h-1v3H9v-3H7l-2 2-3-4 2-2v-1H1v-5h3V8L2 6l4-3 2 2h1zM9 9v6h6V9z"/><path fill="#0005" d="M4 12h2v4h3v2h6v-2h3v-4h2v5h-3v3H7v-3H4z"/><path fill="#fff8" d="M8 5h8v2H8zM5 7h2v4H5z"/>')],
    ['粉',c=>wrap(c,'<path d="M1 16h4v-4h3V8h2V4h4v4h3v4h3v3h3v4h-4v2H5v-1H1z"/><path fill="#0004" d="M1 17h8v2h7v-3h-2v-3h4v2h4v4h-3v2H5v-1H1z"/><path fill="#fff8" d="M6 14h3v3H6zm5-9h2v3h-2zm-2 5h3v2H9z"/>')],
    ['杆',c=>wrap(c,'<path d="M2 18 18 2h4v4L6 22H2z"/><path fill="#fff8" d="M2 18 18 2h2L4 18z"/><path fill="#0005" d="M6 18 22 2v4L6 22z"/>')]
  ]
  const favorites=['进阶电路','电子电路','红石合金锭','绝缘铜线','铝锭','基础电路板','电阻','红石粉','铜锭','铜导线','橡胶片','铝粉']
    .map((name,i)=>({name,sprite:art(['advanced','circuit','alloy','cable','aluminium','raw','resistor','dust','copper','wire','rubber','powder'][i])}))
  const catalog=[...favorites,...shapes.flatMap(([suffix,draw])=>metals.map(([name,c])=>
    ({name:name+suffix,sprite:draw(c)})))]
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
      `<button data-index="${i}" aria-label="${catalog[i].name}" aria-pressed="${saved.has(i)}">${catalog[i].sprite}</button>`).join('')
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
    tip.hidden=!el
    if (!el) return
    const i=Number(el.dataset.index)
    tip.textContent=catalog[i].name+'　·　'+(saved.has(i)?'移出收藏':'加入收藏')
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
