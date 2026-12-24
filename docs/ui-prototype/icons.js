// Replace this pack at assembly time without changing button commands or layout.
// Each drawing uses a 20 × 20 grid and opaque layers, ordered back to front.
function terminalIcons() {
  const colors={
    k:'#212333',s:'#424b65',m:'#76849b',l:'#a9c0d4',w:'#e6f4ff',
    b:'#226598',c:'#51d5ec',a:'#c0742a',g:'#ffb845',y:'#fff2a0',
    r:'#a52836',f:'#f45143',h:'#ffb79c',t:'#42b697'
  }
  const rect=(color,x,y,w,h)=>`<rect fill="${colors[color]}" x="${x}" y="${y}" width="${w}" height="${h}"/>`
  const boxes=(...layers)=>layers.map(args=>rect(...args)).join('')
  const path=(key,d)=>`<path fill="${colors[key]}" d="${d}"/>`
  const metal=boxes(['k',1,2,18,16],['l',2,3,16,14],['m',3,4,15,13],['w',2,3,14,1],['s',3,15,15,2])
  const icons={
    hammer:boxes(['k',1,15,18,4],['m',2,16,16,2],['l',2,16,13,1],['k',2,2,16,7],['s',3,3,14,5],
      ['l',3,3,11,2],['w',3,3,4,1],['g',5,5,2,3],['g',10,5,2,3],['g',15,5,2,3],['k',4,8,2,8],
      ['k',14,8,2,8],['k',8,9,4,3],['m',9,9,2,2],['a',6,13,8,2],['g',7,12,6,2],['y',8,12,3,1]),
    layers:boxes(['k',1,3,18,15],['g',2,4,16,12],['y',2,4,16,1],['a',3,6,14,10],['g',4,6,12,2],
      ['g',4,11,12,3],['k',1,8,18,2],['k',7,7,6,6],['l',8,8,4,4],['w',8,8,4,1],['s',9,9,2,2],
      ['m',2,11,1,5],['m',17,11,1,5],['k',3,17,3,2],['k',14,17,3,2]),
    queue:boxes(['k',2,2,16,17],['a',3,3,14,15],['w',4,4,12,13],['k',6,1,8,5],['m',7,2,6,3],
      ['l',8,2,4,1],['t',5,7,2,2],['s',8,7,6,2],['g',5,11,2,2],['s',8,11,5,2],['m',5,15,7,1])+
      path('k','M12 12h3v1h2v1h2v3h-2v1h-2v1h-3Z')+path('c','M13 13h1v1h2v1h2v1h-2v1h-2v1h-1Z'),
    machine:metal+boxes(['k',4,5,12,8],['b',5,6,10,6],['c',5,6,7,1],['w',6,8,2,3],['c',9,8,5,1],
      ['c',9,10,3,1],['k',4,14,7,2],['t',13,14,3,2],['k',3,18,3,1],['k',14,18,3,1]),
    plus:boxes(['k',2,2,14,14],['c',3,3,12,12],['b',4,4,10,10],['k',6,6,6,6],['w',7,7,4,4],
      ['k',11,9,5,10],['k',8,12,11,4],['g',12,10,3,8],['g',9,13,9,2],['y',12,10,1,5],['y',9,13,4,1]),
    stop:path('k','M6 1h8v2h3v3h2v8h-2v3h-3v2H6v-2H3v-3H1V6h2V3h3Z')+
      path('r','M6 2h8v2h2v2h2v8h-2v2h-2v2H6v-2H4v-2H2V6h2V4h2Z')+
      boxes(['f',4,4,12,11],['h',6,3,8,2],['k',6,6,8,8],['w',7,7,6,6]),
    warn:path('k','M8 1h4v3h2v4h2v4h2v3h1v3H1v-3h1v-3h2V8h2V4h2Z')+
      path('g','M9 3h2v2h2v4h2v4h2v3H3v-3h2V9h2V5h2Z')+
      boxes(['y',4,14,12,2],['k',9,6,2,6],['k',9,13,2,2]),
    shield:path('k','M2 4 10 1 18 4v7l-8 8-8-8Z')+path('t','M4 5 10 3 16 5v5l-6 6-6-6Z')+
      path('w','M6 9h2v1h2V8h2V6h2v4h-2v2h-2v2H8v-2H6Z'),
    log:metal+boxes(['k',4,4,12,12],['s',5,5,10,10],['w',6,6,7,2],['c',6,10,5,1],['c',6,12,7,1]),
    width:boxes(['k',0,2,3,16],['k',17,2,3,16],['l',0,2,1,16],['l',17,2,1,16])+
      path('k','M4 9h2V7h2V5h1v4h2V5h1v2h2v2h2v2h-2v2h-2v2h-1v-4H9v4H8v-2H6v-2H4Z'),
    gear:path('k','M8 1h4v3h2V3h2v1h1v2h-1v2h3v4h-3v2h1v2h-1v1h-2v-1h-2v3H8v-3H6v1H4v-1H3v-2h1v-2H1V8h3V6H3V4h1V3h2v1h2Z')+
      boxes(['l',6,6,8,8],['w',8,5,4,10],['s',8,8,4,4])
  }
  for(const locked of [true,false]) {
    icons[locked?'locked':'unlock']=boxes(['k',5,3,3,8],['k',7,1,6,3],['k',12,3,3,locked?7:3],
      ['w',6,4,1,5],['w',8,2,4,1],['k',3,8,14,11],[locked?'g':'l',4,9,12,8],
      [locked?'y':'w',4,9,12,2],['k',8,11,4,3],['k',9,14,2,2])
  }
  return id=>icons[id]?`<svg class="glyph" shape-rendering="crispEdges" viewBox="0 0 20 20" aria-hidden="true">${icons[id]}</svg>`:''
}
