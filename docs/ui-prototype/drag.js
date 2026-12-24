// Local pointer gesture only. No system clipboard, external drops or game input.
function bindItemDrag(sides, app, dispatch) {
  let gesture
  const ghost=document.createElement('div')
  ghost.className='carried-item'
  ghost.hidden=true
  ghost.setAttribute('aria-hidden','true')
  sides.append(ghost)
  const available=()=>!app.querySelector('main').inert && app.querySelector('[data-item-drop]')
  function end() {
    if (!gesture) return
    const {button,id,active,over}=gesture
    gesture=null
    over?.classList.remove('drop-over')
    delete sides.dataset.dragging
    app.classList.remove('item-drag')
    ghost.hidden=true
    if (button.hasPointerCapture(id)) button.releasePointerCapture(id)
    // A drag ending on the original slot may still synthesize a click.
    if (active) {
      const suppress=e=>{ e.preventDefault(); e.stopImmediatePropagation() }
      button.addEventListener('click',suppress,{capture:true,once:true})
      setTimeout(()=>button.removeEventListener('click',suppress,true),0)
    }
  }
  const zoneAt=e=>{
    const zone=document.elementFromPoint(e.clientX,e.clientY)?.closest('[data-item-drop]')
    return zone && app.contains(zone) && available() ? zone : null
  }
  sides.addEventListener('pointerdown',e=>{
    const button=e.target.closest('[data-item-key]')
    if (!button || !available() || gesture || e.button!==0 || !e.isPrimary) return
    gesture={button,id:e.pointerId,x:e.clientX,y:e.clientY}
    button.setPointerCapture(e.pointerId)
  })
  sides.addEventListener('pointermove',e=>{
    if (gesture?.id!==e.pointerId) return
    if (!gesture.active) {
      if (Math.hypot(e.clientX-gesture.x,e.clientY-gesture.y)<5) return
      gesture.active=true
      sides.dataset.dragging=''
      app.classList.add('item-drag')
      ghost.replaceChildren(gesture.button.querySelector('svg').cloneNode(true))
      ghost.hidden=false
    }
    ghost.style.transform=`translate(${e.clientX+10}px,${e.clientY+10}px)`
    const zone=zoneAt(e)
    if (gesture.over!==zone) {
      gesture.over?.classList.remove('drop-over')
      gesture.over=zone
      zone?.classList.add('drop-over')
    }
  })
  sides.addEventListener('pointerup',e=>{
    if (gesture?.id!==e.pointerId) return
    const zone=gesture.active && zoneAt(e)
    const key=gesture.button.dataset.itemKey
    end()
    if (zone) dispatch(zone,key)
  })
  sides.addEventListener('lostpointercapture',e=>{if (gesture?.id===e.pointerId) end()})
  window.addEventListener('resize',end)
  window.addEventListener('blur',end)
  document.addEventListener('keydown',e=>{
    if (gesture && ['Escape','F8','o','O','/'].includes(e.key)) end()
    const button=e.target.closest('[data-item-key]')
    if (button && e.key==='Enter' && e.shiftKey && available()) {
      e.preventDefault()
      dispatch(available(),button.dataset.itemKey)
    }
  },true)
}
