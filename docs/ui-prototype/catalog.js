// Stable fixture keys are shared across the simulated game views. Names are display-only.
function createDemoCatalog(art) {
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

  const names={
    advanced:'进阶电路', circuit:'电子电路', alloy:'红石合金锭', cable:'绝缘铜线',
    aluminium:'铝锭', raw:'基础电路板', resistor:'电阻', dust:'红石粉', copper:'铜锭',
    wire:'铜导线', rubber:'橡胶片', powder:'铝粉'
  }
  const items=Object.entries(names).map(([key,name])=>({key,name}))
  const sprites=new Map()
  const types=['case','generator','ore','ingot','plate','gear','powder','rod']
  const aliases={'ingot-1':'copper','ingot-8':'aluminium','powder-8':'powder'}
  shapes.forEach(([suffix,draw],s)=>metals.forEach(([name,c],i)=>{
    const key=types[s]+'-'+i
    if (aliases[key]) return
    items.push({key,name:name+suffix,type:types[s],metal:i})
    sprites.set(key,draw(c))
  }))
  for (const [key,name,sprite] of [
    ['redOre','红石矿石',shapes[2][1]('#f93340')],
    ['carbon','碳粉',shapes[6][1]('#4e5062')],
    ['resin','黏性树脂',shapes[6][1]('#eba435')]
  ]) {
    items.push({key,name})
    sprites.set(key,sprite)
  }
  const draw=(key,n=36)=>sprites.has(key)
    ? sprites.get(key).replace('<svg ',`<svg class="sprite" width="${n}" height="${n}" `)
    : art(key,n)
  return {items,draw,resolve:key=>aliases[key]||key}
}
