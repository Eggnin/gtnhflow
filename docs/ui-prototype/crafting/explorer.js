// Interactive drawing of a static fixture, isolated from the normal order UI.
function recipeExplorer(kit,art,supply,fixture) {
  const {nodes,shortages,depth}=fixture
  const {icon}=kit
  const W=154,H=74,DX=193,DY=91,P=16
  const path=id=>{
    const ids=[]
    for(let k=id;k!=null;k=nodes[k].parent) ids.unshift(k)
    return ids
  }
  const initial=()=>({scope:0,selected:0,mode:'smart',fold:{},cx:0,cy:0,z:1,fit:true})
  let state=initial(), history=[], wide=false, cleanup
  const btn=(op,body,title,cls='')=>`<button type="button" data-ui="${op}" class="${cls}" title="${title}" aria-label="${title}" data-log="配方图 / ${op}">${body}</button>`
  function draw(v) {
    return `<div class="terminal explorer ${wide?'map-wide':''}">
      ${supply.draw({...v,rows:shortages})}
      <section class="map-body">
        <div class="map-head">
          <label class="node-search">${icon('search','small')}<input type="search" placeholder="查找节点 / 机器" aria-label="查找节点或机器">
            <span class="result-count mono"></span></label>
          ${btn('prev',icon('next','small'),'上一个匹配（Shift + Enter）','reverse')}
          ${btn('next',icon('next','small'),'下一个匹配（Enter）')}
          ${btn('wide',icon('split','small'),'切换仓库侧栏')}
          <button class="switch-recipe" data-act=":sample:close" title="切换至普通合成终端">普通配方</button>
        </div>
        <div class="map-modes">
          ${btn('smart','智能折叠','折叠已满足和远端工序')}
          ${btn('all','全部展开','展开当前范围内的全部节点')}
          ${btn('issues','仅缺料','压缩路径，只看缺料分支')}
          <span class="grow"></span><span class="map-count mono"></span>
        </div>
        <div class="trail">
          ${btn('back','↶ 返回','返回上一次视图（Esc）')}
          ${btn('root',icon('target','small'),'回到成品')}
          <select aria-label="当前路径，选择上级节点"></select>
          ${btn('focus','聚焦','把所选节点设为局部中心（双击）')}
        </div>
        <div class="map-screen" tabindex="0" aria-label="拖动画布平移，滚轮缩放，双击节点聚焦">
          <div class="map-world"></div>
          <div class="overview-key" hidden>
            <strong>全局概览</strong>
            <span>点击色块放大 · 滚轮缩放</span>
            <div><i class="pip" style="color:#5bd2a1"></i>有货　<i class="pip" style="color:#81b6e9"></i>齐备　<i class="pip" style="color:#ffaa59"></i>待补　<i class="pip" style="color:#ff7680"></i>缺料</div>
          </div>
          <div class="branch-index" hidden></div>
          <div class="map-hint" hidden></div>
        </div>
        <div class="map-controls">
          ${btn('less',icon('minus','small'),'缩小')}
          ${btn('one','100%','以选中节点为中心恢复 100%','read-zoom mono')}
          ${btn('more',icon('plus','small'),'放大')}
          ${btn('fit',icon('fit','small'),'适应当前内容')}
          ${btn('overview','全图','查看所有节点，含折叠分支')}
          <small class="map-help">双击聚焦 · 拖动平移</small>
        </div>
      </section>
      <aside class="map-side">
        <div class="sample-target row" data-item-drop="drop" title="从 NEI 拖入物品可切回普通配方">
          ${art(nodes[0].key,44)}<div><b>${nodes[0].name}</b>
          <div class="small mid">模拟 · ${nodes.length} 节点 · ${depth} 层</div></div>
        </div>
        <div class="chosen-node"></div>
        <div class="spread issue-title"><b>缺料定位 · ${shortages.length}</b><small class="dim">层级 / 缺口</small></div>
        <div class="issue-scroll">
          ${shortages.map(n=>btn('jump-'+n.id,
            `${art(n.key,26)}<span>${n.name}</span><code>L${n.depth}</code><b>−${n.lack}</b>`,
            `定位 ${n.name}，第 ${n.depth} 层，缺 ${n.lack} 件`,'issue-item')).join('')}
        </div>
        <div class="navigator">
          <div class="spread"><b>小地图</b><small>点击跳转 · 拖动视口</small></div>
          <svg class="mini" preserveAspectRatio="none" viewBox="0 0 300 160" role="img" aria-label="当前配方图小地图"></svg>
        </div>
      </aside>
    </div>`
  }

  // Work in graph coordinates, independently of the viewport and current zoom.
  // Pack adjacent branches by their per-level contours, leaving room for long spines.
  function layout() {
    const entries=new Map(),edges=[]
    function walk(id,level) {
      const n=nodes[id]
      const item={id,n,x:-level*DX,y:0,open:false}
      entries.set(id,item)
      const children=state.mode==='issues'?n.children.filter(k=>nodes[k].issues):n.children
      const open=state.fold[id]??(state.mode!=='smart'||level===0||(level===1&&n.issues>0))
      item.open=!!children.length&&open
      if (!item.open) return {list:[item],lo:[0],hi:[0]}
      const list=[],lo=[],hi=[],heads=[]
      for (let kid of children) {
        let skipped=0
        while (state.mode==='issues' && level>=1 && !nodes[kid].lack) {
          const next=nodes[kid].children.filter(k=>nodes[k].issues)
          if (next.length!==1) break
          kid=next[0];skipped++
        }
        const branch=walk(kid,level+1)
        let offset=0
        for(let j=0;j<Math.min(hi.length,branch.lo.length);j++)
          offset=Math.max(offset,hi[j]+DY-branch.lo[j])
        for(const el of branch.list) el.y+=offset
        branch.lo.forEach((v,j)=>{
          lo[j]=Math.min(lo[j]??Infinity,v+offset)
          hi[j]=Math.max(hi[j]??-Infinity,branch.hi[j]+offset)
        })
        heads.push(entries.get(kid))
        edges.push({a:entries.get(kid),b:item,skipped})
        list.push(...branch.list)
      }
      const center=(heads[0].y+heads.at(-1).y)/2
      for (const el of list) el.y-=center
      return {list:[item,...list],lo:[0,...lo.map(v=>v-center)],hi:[0,...hi.map(v=>v-center)]}
    }
    const {list}=walk(state.scope,0)
    const minY=Math.min(...list.map(e=>e.y)),minX=Math.min(...list.map(e=>e.x))
    for(const el of list) {el.x+=P-minX;el.y+=P-minY}
    return {list,edges,entries,w:W+2*P-minX,h:Math.max(...list.map(e=>e.y))+H+P}
  }

  function bind(main) {
    const host=main.querySelector('.explorer')
    const get=s=>host.querySelector(s)
    const screen=get('.map-screen'),world=get('.map-world'),mini=get('.mini')
    const search=get('.node-search input'), trail=get('.trail select')
    let graph,frame=0,drag,miniDrag,avoidClick=false,match=-1,matches=[]
    const clamp=(x,min,max)=>Math.max(min,Math.min(max,x))
    const width=()=>screen.clientWidth, height=()=>screen.clientHeight
    const fitZoom=()=>Math.min(Math.max(1,width())/graph.w,Math.max(1,height())/graph.h,1.12)
    function fit() {
      state.fit=true
      state.z=fitZoom()
      state.cx=graph.w/2;state.cy=graph.h/2
    }
    function center(id,edgeAware=false) {
      const n=graph.entries.get(id)
      if (!n) return
      state.cx=n.x+W/2;state.cy=n.y+H/2
      if (edgeAware && graph.w*state.z>width()) {
        const half=width()/2/state.z
        state.cx=clamp(state.cx,half,graph.w-half)
      }
      state.fit=false
    }
    function remember() {
      history.push({...state,fold:{...state.fold}})
      if(history.length>80) history.shift()
    }
    function color(n) {
      return n.lack?'#ff7680':!n.id?'#ffbe64':n.issues?'#ffaa59':n.children.length?'#81b6e9':'#5bd2a1'
    }
    function mapBackground() {
      const x=e=>(e.x+W/2)*300/graph.w,y=e=>(e.y+H/2)*160/graph.h
      const dot=clamp(80/Math.sqrt(graph.list.length),4,13)
      get('.branch-index').innerHTML=nodes[state.scope].children.map(id=>
        btn('jump-'+id,art(nodes[id].key,21)+nodes[id].name,'定位 '+nodes[id].name)).join('')
      mini.innerHTML=graph.edges.map(({a,b})=>`<path stroke="${color(a.n)}" opacity=".6" fill="none" d="M${x(a)} ${y(a)}H${(x(a)+x(b))/2}V${y(b)}H${x(b)}"/>`).join('')+
        graph.list.map(e=>`<rect x="${x(e)-dot/2}" y="${y(e)-dot/3}" width="${dot}" height="${dot*.72}" fill="${color(e.n)}"/>`).join('')+
        '<rect class="mini-frame" fill="#9fe8ff22" stroke="#c3f3ff" stroke-width="2" vector-effect="non-scaling-stroke"/><circle class="mini-selected" fill="#fff" stroke="#ffad3e" stroke-width="2" r="4"/>'
    }
    function updateInfo() {
      const n=nodes[state.selected]
      const ancestors=path(n.id)
      trail.innerHTML=ancestors.map(id=>`<option value="${id}">L${nodes[id].depth}　${nodes[id].name}</option>`).join('')
      trail.value=String(n.id)
      trail.title=ancestors.map(i=>nodes[i].name).join(' → ')
      get('.chosen-node').innerHTML=`<div class="spread"><b>${n.name}</b><code>× ${n.qty}</code></div>
        <div class="spread"><span>${n.operation||'基础原料'}</span>
        <span>${n.lack?'缺 '+n.lack+' 件':n.children.length?'子节点共 '+(n.size-1)+' 项':'库存已满足'}</span></div>
        ${n.parent==null?'':btn('parent',icon('arrow','small')+' 用于 '+nodes[n.parent].name,'聚焦直接使用该物品的工序','parent-link')}`
      get('[data-ui="back"]').disabled=!history.length
      for (const el of host.querySelectorAll('.issue-item')) el.classList.toggle('selected',el.dataset.ui==='jump-'+n.id)
      for (const el of host.querySelectorAll('.map-modes button')) el.setAttribute('aria-pressed',String(el.dataset.ui===state.mode))
      get('.map-count').textContent=graph.list.length+' / '+nodes.length
      get('.map-count').title='当前展开 / 全图节点'
      const chosen=graph.entries.get(n.id)
      get('.mini-selected').setAttribute('cx',(chosen.x+W/2)*300/graph.w)
      get('.mini-selected').setAttribute('cy',(chosen.y+H/2)*160/graph.h)
    }
    function renderNode(el,detail) {
      const {n,open,x,y}=el
      const kind=n.lack?'missing':!n.id?'goal-node':n.issues?'pending':n.children.length?'processing':'ready'
      const text=n.lack?'缺 '+n.lack:n.issues?'缺 '+n.issues+' 种':n.children.length?'齐备':'有货'
      const note=!open&&n.children.length?'折叠 '+(n.size-1)+' 项':n.operation||'基础原料'
      return `<div class="part ${kind}" data-part="${n.id}" style="left:${x}px;top:${y}px" title="${n.name} × ${n.qty} · L${n.depth} · ${note} · ${text} · 双击聚焦">
        <button class="part-core" aria-label="${n.name}，第 ${n.depth} 层" data-log="查看节点 ${n.id}">
        ${detail>0?art(n.key,36):''}
        ${detail===2?`<span><b>${n.name}</b><small>× ${n.qty}　${text}</small></span><i>${note}</i>`:''}
        </button>
        ${detail===2&&n.children.length?btn('fold-'+n.id,open?'−':'+',open?'收起分支':'展开下一层','fold-part'):''}
      </div>`
    }
    let detail=-1
    function paint() {
      frame=0
      if(!host.isConnected) return
      const {z}=state
      state.cx=clamp(state.cx,0,graph.w);state.cy=clamp(state.cy,0,graph.h)
      const l=state.cx-width()/2/z,t=state.cy-height()/2/z
      const r=l+width()/z,b=t+height()/z
      const active=new Set(path(state.selected))
      world.style.transform=`translate(${-l*z}px,${-t*z}px) scale(${z})`
      const nextDetail=z<.24?0:z<.63?1:2
      const overview=nextDetail===0&&graph.list.length>30&&state.fit
      get('.overview-key').hidden=!overview
      get('.branch-index').hidden=!overview||state.scope!==0
      get('.map-hint').hidden=true
      get('.map-help').textContent=nextDetail===2?'双击聚焦 · 拖动平移':'单击节点放大'
      if (nextDetail!==detail) {
        detail=nextDetail
        world.dataset.detail=detail
        world.querySelectorAll('.part').forEach(el=>el.remove())
      }
      // Keep hit targets stable between the first click and a double click.
      const present=new Map([...world.querySelectorAll('.part')].map(el=>[+el.dataset.part,el]))
      for(const el of graph.list) {
        if (el.x+W<l-55||el.x>r+55||el.y+H<t-55||el.y>b+55) continue
        let node=present.get(el.id)
        if(!node) {
          world.insertAdjacentHTML('beforeend',renderNode(el,detail))
          node=world.lastElementChild
        }
        present.delete(el.id)
        node.classList.toggle('in-path',active.has(el.id))
        node.classList.toggle('selected',state.selected===el.id)
      }
      present.forEach(el=>el.remove())
      for(const line of world.querySelectorAll('[data-edge]')) line.classList.toggle('hot',active.has(+line.dataset.edge))
      const rect=get('.mini-frame')
      for(const [k,v] of Object.entries({x:Math.max(0,l)*300/graph.w,y:Math.max(0,t)*160/graph.h,
        width:(Math.min(graph.w,r)-Math.max(0,l))*300/graph.w,height:(Math.min(graph.h,b)-Math.max(0,t))*160/graph.h}))
        rect.setAttribute(k,v)
      get('.read-zoom').textContent=Math.round(z*100)+'%'
    }
    const schedule=()=>{if(!frame) frame=requestAnimationFrame(paint)}
    function rebuild() {
      graph=layout()
      if (!graph.entries.has(state.selected)) state.selected=state.scope
      if (state.fit) fit()
      world.innerHTML=`<svg class="branches" width="${graph.w}" height="${graph.h}">
        ${graph.edges.map(({a,b,skipped})=>{
          const x=a.x+W,y=a.y+H/2,X=b.x,Y=b.y+H/2,m=(x+X)/2
          return `<g data-edge="${a.id}" style="color:${color(a.n)}">
            <path d="M${x} ${y} H${m} V${Y} H${X}" ${skipped?'stroke-dasharray="5 3"':''}/>
            <circle cx="${x}" cy="${y}" r="4"/>
            <path class="arrow" d="M${X-10} ${Y-5} l9 5 -9 5z"/>
            ${skipped?`<text x="${x+2}" y="${y-10}">+${skipped}</text>`:''}</g>`
        }).join('')}</svg>`
      mapBackground()
      updateInfo()
      paint()
    }
    function magnify(factor,x=0,y=0) {
      const old=state.z
      state.z=clamp(old*factor,Math.min(.06,fitZoom()),2.4)
      state.cx+=x*(1/old-1/state.z)
      state.cy+=y*(1/old-1/state.z)
      state.fit=false
      paint()
    }
    function select(id) {
      state.selected=id
      if(state.z<.63) {state.z=1;center(id,true)}
      updateInfo();paint()
    }
    function focus(id) {
      remember()
      const n=nodes[id]
      state={...initial(),scope:n.children.length?id:n.parent,selected:id}
      rebuild()
    }
    function jump(id) {
      remember()
      if (state.mode==='issues'||!graph.entries.has(id)) {
        state={...initial(),selected:id,fit:false}
        for (const k of path(id).slice(0,-1)) state.fold[k]=true
        rebuild()
      }
      state.selected=id
      state.z=1
      center(id,true)
      updateInfo();paint()
    }
    function back() {
      if (!history.length) return
      state=history.pop()
      rebuild()
    }
    function fold(id) {
      const before=graph.entries.get(id)
      remember()
      state.fold[id]=!before.open
      state.fit=false
      state.selected=id
      rebuild()
      const after=graph.entries.get(id)
      state.cx+=after.x-before.x;state.cy+=after.y-before.y
      // Expanding at the left edge should reveal the new children immediately.
      if (after.open) {
        const children=graph.edges.filter(e=>e.b===after).map(e=>e.a)
        const half=width()/2/state.z
        if (children[0].x<state.cx-half+P) {
          state.cx=children[0].x-P+half
          if (2*half < W+DX+2*P) state.cx=after.x+(W-DX)/2
        }
        const top=children[0].y-P,bottom=children.at(-1).y+H+P
        const margin=height()/2/state.z
        if (bottom-top<=2*margin) state.cy=clamp(state.cy,bottom-margin,top+margin)
      }
      paint()
    }
    function find(delta) {
      if(!matches.length) return
      match=match<0?(delta>0?0:matches.length-1):(match+delta+matches.length)%matches.length
      get('.result-count').textContent=(match+1)+'/'+matches.length
      jump(matches[match].id)
    }
    function setMode(mode) {
      remember()
      const scope=mode==='overview'?0:state.scope
      const selected=mode==='all'?state.selected:scope
      state={...initial(),scope,selected,mode:mode==='overview'?'all':mode}
      if (mode==='issues'&&!nodes[scope].issues) { state.scope=0;state.selected=0 }
      rebuild()
      if (mode==='all'&&state.z<.72) {
        state.z=.9
        center(selected,true)
        paint()
      }
    }
    function onClick(e) {
      const node=e.target.closest('[data-part]')
      if(node&&avoidClick) {avoidClick=false;return}
      const op=e.target.closest('[data-ui]')?.dataset.ui
      if (!op) {
        if(node) {
          if(state.z<.63) remember()
          select(+node.dataset.part)
        }
        return
      }
      if (op.startsWith('fold-')) return fold(Number(op.slice(5)))
      if (op.startsWith('jump-')) return jump(Number(op.slice(5)))
      switch(op) {
        case 'prev':return find(-1)
        case 'next':return find(1)
        case 'focus':return focus(state.selected)
        case 'parent':return focus(nodes[state.selected].parent)
        case 'root':remember();state=initial();return rebuild()
        case 'back':return back()
        case 'fit':remember();fit();updateInfo();return paint()
        case 'one':state.z=1;center(state.selected,true);return paint()
        case 'more':return magnify(1.22)
        case 'less':return magnify(1/1.22)
        case 'wide':
          wide=!wide
          host.classList.toggle('map-wide',wide)
          get('[data-ui="wide"]').setAttribute('aria-pressed',String(wide))
          return
        default:return setMode(op)
      }
    }
    host.onclick=onClick
    world.ondblclick=e=>{
      const node=e.target.closest('.part-core')
      if(node&&!avoidClick)focus(+node.parentElement.dataset.part)
    }
    trail.onchange=()=>focus(+trail.value)
    search.oninput=()=>{
      const term=search.value.trim().toLowerCase()
      matches=term?nodes.filter(n=>[n.name,n.operation,'#'+n.id].some(s=>s.toLowerCase().includes(term))):[]
      match=-1
      get('.result-count').textContent=term?(matches.length?'共 '+matches.length:'无匹配'):''
      get('[data-ui="next"]').disabled=get('[data-ui="prev"]').disabled=!matches.length
    }
    search.onkeydown=e=>{
      if(e.key==='Enter'&&!e.isComposing){e.preventDefault();find(e.shiftKey?-1:1)}
    }
    search.oninput()
    get('[data-ui="wide"]').setAttribute('aria-pressed',String(wide))
    screen.onpointerdown=e=>{
      if(e.button!==0||e.target.closest('[data-ui]'))return
      avoidClick=false
      drag={x:e.clientX,y:e.clientY,cx:state.cx,cy:state.cy}
    }
    const hint=get('.map-hint')
    screen.onpointerleave=()=>hint.hidden=true
    screen.onpointermove=e=>{
      const block=e.target.closest('[data-part]')
      hint.hidden=!block||e.buttons||detail===2
      if(!hint.hidden) {
        const n=nodes[+block.dataset.part]
        hint.textContent=`L${n.depth}　${n.name} × ${n.qty}${n.lack?' · 缺 '+n.lack:''}`
        const rect=screen.getBoundingClientRect()
        hint.style.left=clamp(e.clientX-rect.x+12,4,width()-hint.offsetWidth-4)+'px'
        hint.style.top=clamp(e.clientY-rect.y-36,4,height()-hint.offsetHeight-4)+'px'
      }
      if(!drag||!e.buttons)return
      const x=e.clientX-drag.x,y=e.clientY-drag.y
      if(!avoidClick&&Math.hypot(x,y)<4)return
      if(!avoidClick) screen.setPointerCapture(e.pointerId)
      avoidClick=true
      state.fit=false
      state.cx=drag.cx-x/state.z;state.cy=drag.cy-y/state.z
      schedule()
    }
    screen.onpointerup=screen.onpointercancel=screen.onlostpointercapture=()=>{drag=null}
    screen.onwheel=e=>{
      if(e.ctrlKey)return
      e.preventDefault()
      const box=screen.getBoundingClientRect()
      magnify(e.deltaY>0?1/1.16:1.16,e.clientX-box.left-box.width/2,e.clientY-box.top-box.height/2)
    }
    function mapPoint(e) {
      const area=mini.getBoundingClientRect()
      return [(e.clientX-area.left)/area.width*graph.w,(e.clientY-area.top)/area.height*graph.h]
    }
    mini.onpointerdown=e=>{
      if(e.button!==0)return
      remember()
      get('[data-ui="back"]').disabled=false
      mini.setPointerCapture(e.pointerId)
      const [x,y]=mapPoint(e)
      const moveFrame=e.target.classList.contains('mini-frame')&&!state.fit
      miniDrag={x,y,dx:moveFrame?state.cx-x:0,dy:moveFrame?state.cy-y:0,moved:false}
    }
    mini.onpointermove=e=>{
      if(!miniDrag)return
      const [x,y]=mapPoint(e)
      if(!miniDrag.moved && Math.abs(x-miniDrag.x)+Math.abs(y-miniDrag.y)<2) return
      miniDrag.moved=true
      if (state.fit && state.z<.63) state.z=1
      state.fit=false
      state.cx=x+miniDrag.dx;state.cy=y+miniDrag.dy
      schedule()
    }
    mini.onpointerup=e=>{
      if(!miniDrag)return
      if(!miniDrag.moved) {
        const [x,y]=mapPoint(e)
        const distance=n=>Math.hypot((n.x+W/2-x)/graph.w,(n.y+H/2-y)/graph.h)
        const nearest=graph.list.reduce((a,b)=>distance(a)<distance(b)?a:b)
        state.z=Math.max(state.z,1)
        center(nearest.id,true)
        select(nearest.id)
      }
      miniDrag=null
    }
    mini.onpointercancel=mini.onlostpointercapture=()=>miniDrag=null
    function keydown(e) {
      if(main.inert||e.defaultPrevented) return
      if(e.target.matches('input,select,textarea')) {
        if (e.key==='Escape' && host.contains(e.target)) e.target.blur()
        return
      }
      if(e.key==='Escape')back()
      if(e.key==='/'&&!e.ctrlKey) {e.preventDefault();search.focus()}
    }
    document.addEventListener('keydown',keydown)
    rebuild()
    const observer=new ResizeObserver(()=>{if(state.fit)fit();schedule()})
    observer.observe(screen)
    cleanup=()=>{
      document.removeEventListener('keydown',keydown)
      observer.disconnect();cancelAnimationFrame(frame)
    }
  }
  return {draw,bind,detach(){cleanup?.();cleanup=null}}
}
