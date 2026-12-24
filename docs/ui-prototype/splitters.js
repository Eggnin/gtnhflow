// Shared presentation control. Only dimension ratios and the lock are persisted.
function createSplitters(app,prefs,record) {
  const initial={left:23,right:25,queue:21,map:19,locked:false}
  const saved=prefs.read()||{}
  let layout={...initial}
  for(const k of ['left','right','queue','map']) {
    if (Number.isFinite(saved[k])&&saved[k]>=0&&saved[k]<=100) layout[k]=saved[k]
  }
  layout.locked=saved.locked===true
  const clamp=(n,a,b)=>Math.max(a,Math.min(n,b))
  const rounded=n=>Math.round(n*100)/100
  let drag
  function apply() {
    const w=app.querySelector('main').clientWidth
    const track=app.querySelector('[data-split-grid]')
    app.classList.toggle('layout-locked',layout.locked)
    const lock=app.querySelector('[data-act="layout:lock"]')
    if(lock) {
      lock.title=layout.locked?'解锁布局，允许拖动面板':'锁定布局，防止误拖'
      lock.setAttribute('aria-label',layout.locked?'解锁布局':'锁定布局')
      lock.setAttribute('aria-pressed',String(layout.locked))
    }
    if(!track)return
    const first=track.querySelector('[data-pane="left"]')
    const leftVisible=first&&getComputedStyle(first).display!=='none'
    const minMain=track.dataset.splitGrid==='small'&&leftVisible?Math.min(410,w-406):333
    const sideSpace=Math.max(0,w-minMain-16)
    const leftMin=leftVisible?172:0
    let right=clamp(layout.right*w/100,218,sideSpace-leftMin)
    const left=leftVisible?clamp(layout.left*w/100,leftMin,sideSpace-right):0
    if (leftVisible) right=Math.min(right,sideSpace-left)
    track.style.setProperty('--first-pane',left+'px')
    track.style.setProperty('--last-pane',right+'px')
    for (const el of track.querySelectorAll('[data-divider]')) {
      const key=el.dataset.divider
      el.tabIndex=layout.locked?-1:0
      el.setAttribute('aria-disabled',layout.locked)
      el.setAttribute('aria-valuenow',Math.round(layout[key]))
      el.setAttribute('aria-valuetext',Math.round(layout[key])+'%')
      if(key==='queue'||key==='map') el.parentElement.style.setProperty('--split-'+key,layout[key]+'%')
    }
  }
  function set(el,pixels) {
    const key=el.dataset.divider
    const owner=el.parentElement
    const x=el.getAttribute('aria-orientation')==='vertical'
    const size=x?owner.clientWidth:owner.clientHeight
    let min=key==='left'?172:218, max=size*.56
    if (x) {
      const other=owner.querySelector(key==='left'?'[data-pane="right"]':'[data-pane="left"]')
      const hasLeft=owner.querySelector('[data-pane="left"]')?.offsetWidth
      const spare=size-(owner.dataset.splitGrid==='small'&&hasLeft?Math.min(410,size-406):333)-16
      max=Math.min(max,spare-(other?.offsetWidth||0))
    } else {
      min=key==='queue'?43:75
      max=key==='queue'?size-216:size*.38
    }
    if(size) layout[key]=rounded(clamp(pixels,min,max)*100/size)
    apply()
  }
  function storeLayout() {
    prefs.save(layout)
    record(`布局 · ${layout.locked?'锁定':'解锁'} · ${layout.left}/${layout.right}/${layout.queue}/${layout.map}`)
  }
  app.addEventListener('pointerdown',e=>{
    const el=e.target.closest('[data-divider]')
    if (!el||e.button!==0||layout.locked||drag) return
    e.preventDefault()
    const key=el.dataset.divider
    const pane=el.parentElement.querySelector(`[data-pane="${key}"]`)
    const x=el.getAttribute('aria-orientation')==='vertical'
    drag={id:e.pointerId,el,x,key,start:x?e.clientX:e.clientY,size:x?pane.offsetWidth:pane.offsetHeight,prior:layout[key]}
    el.setPointerCapture(e.pointerId)
    el.classList.add('resizing')
  })
  app.addEventListener('pointermove',e=>{
    if (drag?.id!==e.pointerId||layout.locked)return
    const {el,x,key,start,size}=drag
    set(el,size+(key==='left'?1:-1)*((x?e.clientX:e.clientY)-start))
  })
  function end(e) {
    if(drag?.id!==e.pointerId)return
    const {key,prior,el}=drag
    drag=null
    el.classList.remove('resizing')
    if(e.type==='pointercancel'){layout[key]=prior;apply()}
    else storeLayout()
  }
  for(const event of ['pointerup','pointercancel','lostpointercapture']) document.addEventListener(event,end,true)
  app.addEventListener('keydown',e=>{
    const el=e.target.closest('[data-divider]')
    if (!el||layout.locked)return
    const x=el.getAttribute('aria-orientation')==='vertical'
    const step=(x?{ArrowLeft:-1,ArrowRight:1}:{ArrowUp:-1,ArrowDown:1})[e.key]
    if (!step)return
    e.preventDefault()
    const key=el.dataset.divider
    const pane=el.parentElement.querySelector(`[data-pane="${key}"]`)
    set(el,(x?pane.offsetWidth:pane.offsetHeight)+step*12*(key==='left'?1:-1))
    storeLayout()
  })
  app.addEventListener('dblclick',e=>{
    const key=e.target.closest('[data-divider]')?.dataset.divider
    if (!key||layout.locked)return
    layout[key]=initial[key];apply();storeLayout()
  })
  app.addEventListener('click',e=>{
    if(e.target.closest('[data-ui="wide"]'))apply()
  })
  const observer=new ResizeObserver(apply)
  observer.observe(app.querySelector('main'))
  return {
    get locked(){return layout.locked},
    apply,
    toggle(){layout.locked=!layout.locked;apply();storeLayout()},
    reset(){if(!layout.locked){layout={...initial};apply();storeLayout()}}
  }
}
