// Column preferences belong to the game frame, independently of any plugin.
function createWorkspace(game, preview, prefs, record) {
  const app=game.querySelector('#app')
  const labels={left:'左侧',right:'右侧'}
  const clamp=(n,max)=>Math.min(Math.max(0,n),max)
  const stepper=side=>`<div class="spread">
    <span>${labels[side]}留位</span>
    <div class="column-step">
      <button data-act="layout:${side}-" aria-label="减少${labels[side]}留位">−</button>
      <output data-cols="${side}"></output>
      <button data-act="layout:${side}+" aria-label="增加${labels[side]}留位">+</button>
    </div></div>`
  const settings=()=>`<div class="stack box fit-settings">
    <div class="spread"><h4>面板与 NEI 留位</h4><button class="link small" data-act="layout:reset">恢复默认布局</button></div>
    ${stepper('left')}${stepper('right')}
    <button class="btn" data-act="layout:fill"><span></span><kbd>O</kbd></button>
    <small class="mid">外框按列为 NEI 留位，内部分隔条调整面板大小。双击分隔条复位，右下角的锁可防止误拖。</small>
  </div>`
  let sizes, shown, drag, blocked=false
  function measure() {
    const w=game.clientWidth
    const unit=w<720?26:Math.max(30,clamp(Math.round(game.clientHeight*.044),44))
    const min=w>=950?750:w>=720?594:Math.max(360,Math.floor(w*.75))
    const capacity=Math.max(0,Math.floor((w-min-32)/unit))
    const limit=Math.min(capacity,Math.floor(w*.34/unit))
    return {unit,capacity,limit}
  }
  const defaults=()=> {
    const panel=Math.max(930,game.clientWidth*.755)
    const right=Math.min(sizes.limit,Math.max(1,Math.round((game.clientWidth-panel-32)/(2*sizes.unit))),Math.floor(sizes.capacity/2)||sizes.capacity)
    return {left:Math.min(right,sizes.capacity-right),right,fill:!right}
  }
  sizes=measure()
  const saved=prefs.read()
  let desired=saved && [saved.left,saved.right].every(n=>Number.isInteger(n)&&n>=0&&n<=40)
    && saved.left+saved.right>0 ? {left:saved.left,right:saved.right,fill:saved.fill===true} : null
  const handles={}
  const other=side=>side==='left'?'right':'left'
  const maxFor=side=>Math.min(sizes.limit,sizes.capacity-shown[other(side)])
  function sync(inDialog=blocked) {
    blocked=inDialog
    const locked=app.classList.contains('layout-locked')
    const reset=app.querySelector('[data-act="layout:reset"]')
    if(reset) reset.disabled=locked
    const full=shown.left+shown.right===0
    for (const button of app.querySelectorAll('[data-act="layout:fill"]')) {
      const caption=full?'恢复 NEI':'铺满'
      button.querySelector('span').textContent=caption
      button.setAttribute('aria-label',caption)
      button.title=full?'恢复上次的 NEI 留位 (O)':'铺满窗口，收起两侧 NEI (O)'
      button.disabled=!sizes.capacity||locked
    }
    for (const side of Object.keys(labels)) {
      const count=shown[side], max=maxFor(side)
      const grip=handles[side]
      grip.hidden=!sizes.capacity || blocked || locked
      grip.classList.toggle('flush',count===0)
      grip.setAttribute('aria-valuenow',count)
      grip.setAttribute('aria-valuemax',max)
      grip.setAttribute('aria-valuetext',count+' 列')
      grip.dataset.hint=labels[side]+' NEI · '+count+' 列　↔ 拖动调整'
      const output=app.querySelector(`[data-cols="${side}"]`)
      if (output) {
        output.value=count+' 列'
        output.previousElementSibling.disabled=locked||count===0
        output.nextElementSibling.disabled=locked||count>=max
      }
    }
    preview.inert(blocked)
  }
  function draw() {
    const {unit,capacity,limit}=sizes
    const pref=desired||defaults()
    let left=clamp(pref.left,limit), right=clamp(pref.right,limit)
    if (left+right>capacity) {
      left=Math.round(capacity*left/(left+right))
      right=capacity-left
    }
    if (pref.fill) left=right=0
    shown={left,right}
    game.classList.toggle('full',!left&&!right)
    for (const side of Object.keys(labels)) {
      game.style.setProperty('--'+side,(shown[side]?shown[side]*unit+16:0)+'px')
    }
    preview.layout(shown,unit)
    sync()
  }
  function adjust(side,value) {
    const next={...shown,[side]:clamp(value,maxFor(side))}
    if (!next.left && !next.right) {
      // Keep the layout from before this gesture, not its last one-column sample.
      desired={...((drag?drag.before:desired)||defaults()),fill:true}
    } else desired={...next,fill:false}
    draw()
  }
  function commit() {
    record(`调整面板 · 左 ${shown.left} 列 / 右 ${shown.right} 列`)
    prefs.save(desired)
  }
  function change(key) {
    if (key==='reset') { desired=null; draw() }
    else if (!sizes.capacity) return
    else if (key==='fill') {
      desired={...(desired||defaults()),fill:!!(shown.left||shown.right)}
      draw()
    } else {
      const side=key.slice(0,-1)
      adjust(side,shown[side]+(key.endsWith('+')?1:-1))
    }
    commit()
  }
  for (const side of Object.keys(labels)) {
    const grip=document.createElement('div')
    const sign=side==='left'?1:-1
    handles[side]=grip
    grip.className='grip '+side
    grip.tabIndex=0
    grip.setAttribute('role','separator')
    grip.setAttribute('aria-orientation','vertical')
    grip.setAttribute('aria-valuemin','0')
    grip.setAttribute('aria-label',labels[side]+' NEI 留位，拖动或按左右方向键调整')
    grip.innerHTML='<i></i>'
    app.append(grip)
    grip.onpointerdown=e=>{
      if (e.button!==0 || drag) return
      e.preventDefault()
      grip.setPointerCapture(e.pointerId)
      grip.classList.add('moving')
      drag={start:e.clientX,id:e.pointerId,cols:shown[side],before:desired}
    }
    grip.onpointermove=e=>{
      if (drag?.id!==e.pointerId) return
      const n=drag.cols+Math.round(sign*(e.clientX-drag.start)/sizes.unit)
      if (clamp(n,maxFor(side))!==shown[side]) adjust(side,n)
    }
    grip.onlostpointercapture=e=>{
      if (drag?.id!==e.pointerId) return
      grip.classList.remove('moving')
      if (desired!==drag.before) commit()
      drag=null
    }
    grip.onpointercancel=()=>{ if (drag) {desired=drag.before; draw()} }
    grip.onkeydown=e=>{
      const keys={ArrowLeft:shown[side]-sign,ArrowRight:shown[side]+sign,Home:0,End:maxFor(side)}
      if (!Object.hasOwn(keys,e.key)) return
      e.preventDefault()
      adjust(side,keys[e.key]);commit()
    }
  }
  window.addEventListener('resize',()=>{sizes=measure();draw()})
  draw()
  return {settings,change,sync}
}
