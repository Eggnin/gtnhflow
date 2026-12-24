// A compact target browser, with direct selection and a separate favourite toggle.
function targetPicker(kit,art,prefs) {
  const {icon}=kit
  const saved=prefs.read()||{}
  const keys=list=>Array.isArray(list)?list.filter(k=>typeof k==='string'):[]
  let recent=[...new Set(keys(saved.recent))].slice(0,8)
  const favorites=new Set(keys(saved.favorites))
  const save=()=>prefs.save({recent,favorites:[...favorites]})
  const groups=['全部','收藏','电路','金属','零件','机器','其他']
  function group(k) {
    const prefix=k.split('-')[0]
    if (['raw','circuit','advanced','resistor','wire','cable'].includes(k))return '电路'
    if (['powder','plate','ingot','copper','aluminium','alloy'].includes(prefix))return '金属'
    if (['gear','rod'].includes(prefix))return '零件'
    if (['case','generator'].includes(prefix))return '机器'
    return '其他'
  }
  const draw=()=>({title:'选择合成目标',wide:true,body:`<div class="picker">
    <label class="search field">${icon('search')}<input type="search" placeholder="物品、机器或电压等级" aria-label="搜索物品" autofocus></label>
    <div class="recents"></div>
    <div class="cluster pick-groups">${groups.map((g,i)=>`<button data-group="${i}" data-log="目标分类 · ${g}">${g}</button>`).join('')}</div>
    <div class="picker-items"></div>
    <div class="spread wrap"><small class="dim pick-total"></small>
      <div class="row"><button class="square" data-turn="-1" aria-label="上一页" data-log="目标上一页">◀</button>
      <code class="pick-page"></code><button class="square" data-turn="1" aria-label="下一页" data-log="目标下一页">▶</button></div></div>
    </div>`})
  function bind(layer,v) {
    const root=layer.querySelector('.picker')
    if(!root)return
    const items=root.querySelector('.picker-items'),input=root.querySelector('input')
    const all=Object.keys(v.choices)
    const last=recent.filter(k=>all.includes(k))
    const quick=last.length?last:['advanced','circuit','alloy','cable','aluminium','gear-0','case-1']
    root.querySelector('.recents').innerHTML=`<small>${last.length?'最近使用':'常用示例'}</small>`+quick.map(k=>
      `<button title="${v.names[k]}" data-act=":target:${k}">${art(k,30)}</button>`).join('')
    let page=0,category=0
    function filter(){
      const value=input.value.trim().toLowerCase()
      const shown=all.filter(k=>(!category||(category===1?favorites.has(k):group(k)===groups[category]))&&
        [v.names[k],...v.choices[k].flatMap(r=>[r.name,r.tier])].some(t=>t.toLowerCase().includes(value)))
      const perPage=root.clientWidth<410?8:12
      const pages=Math.max(1,Math.ceil(shown.length/perPage))
      page=Math.min(pages-1,Math.max(0,page))
      root.querySelectorAll('[data-group]').forEach(el=>el.setAttribute('aria-pressed',Number(el.dataset.group)===category))
      items.innerHTML=shown.slice(page*perPage,(page+1)*perPage).map(k=>`<div>
        <button class="pick-target" data-act=":target:${k}" title="${v.names[k]} · ${v.tier[k]}">
          ${art(k,38)}<span>${v.names[k]}<small>${v.tier[k]}</small></span>
        </button>
        <button class="pin-item" data-fav="${k}" aria-label="收藏${v.names[k]}" aria-pressed="${favorites.has(k)}" data-log="切换收藏 · ${v.names[k]}">${icon('star','small')}</button>
        </div>`).join('')||`<div class="empty">${category===1&&!favorites.size?'点击物品旁的星标，收藏常用目标':'没有匹配的演示配方'}</div>`
      root.querySelector('.pick-total').textContent=`${shown.length} 种 · 点击星标收藏`
      root.querySelector('.pick-page').textContent=`${page+1} / ${pages}`
      root.querySelector('[data-turn="-1"]').disabled=page===0
      root.querySelector('[data-turn="1"]').disabled=page+1===pages
    }
    root.onclick=e=>{
      const el=e.target.closest('button')
      if(!el)return
      const {fav,turn,group}=el.dataset
      if(fav) {
        if(favorites.has(fav))favorites.delete(fav)
        else favorites.add(fav)
        save()
      } else if(turn)page+=Number(turn)
      else if(group) {category=Number(group);page=0}
      else return
      filter()
    }
    input.oninput=()=>{page=0;filter()}
    input.onkeydown=e=>{
      if(e.key==='Enter'&&!e.isComposing) {e.preventDefault();items.querySelector('.pick-target')?.click()}
    }
    filter()
  }
  return {draw,bind,remember(k){recent=[k,...recent.filter(id=>id!==k)].slice(0,8);save()}}
}
