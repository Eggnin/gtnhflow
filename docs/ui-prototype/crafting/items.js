// Original 24 x 24 sprites. Drawn in local units so zoom and theme changes stay crisp.
function itemArt() {
  const path = (fill, d) => `<path fill="${fill}" d="${d}"/>`
  const rect = (fill,x,y,w,h) => `<rect fill="${fill}" x="${x}" y="${y}" width="${w}" height="${h}"/>`
  const repeat = (n, draw) => Array.from({length:n}, (_,i) => draw(i)).join('')
  const outline = '#0b101b'
  function board([shadow, dark, base, mid, light], plain=false) {
    return path(outline,'M2 1h19v1h2v19h-2v2H2v-1H1V2h1z') +
      rect(shadow,2,2,20,20) + rect(base,2,2,19,18) + rect(dark,3,3,17,16) +
      path(mid,'M2 2h19v1H2zm0 1h1v16H2zm2 1h4v1H4v3H3V4zm0 11h2v2h3v1H4zM15 4h4v5h-1V5h-3zM16 16h3v2h-3z') +
      path(light,'M2 2h7v1H3v4H2zM5 6h1v2h4v1H5zm7-3h1v6h-1zm5 4h1v4h-4v-1h3zM4 12h5v1H4zm10 2h4v1h-4zM9 15h1v4H9z') +
      repeat(6, i=>rect('#99521c',3+i*3,20,2,2)+rect('#ffca52',3+i*3,18,2,3)+rect('#fff3a1',3+i*3,18,1,2)) +
      [[4,4],[17,4],[4,15],[17,16],[14,5],[5,10]].map(([x,y])=>rect('#ad6922',x,y,2,2)+rect('#ffe56b',x,y,2,1)).join('') +
      (plain ? rect('#ffcb60',8,8,7,7)+rect(dark,9,9,5,5)+rect(light,11,11,2,2) :
        repeat(3,i=>rect('#e8f4fa',8+i*3,6,1,11)+rect('#cad9e8',6,8+i*3,11,1)) +
        rect(outline,7,7,9,9) + rect('#454f63',8,8,7,7) + rect('#242c3e',9,9,6,6) +
        rect('#8697b0',8,8,2,1) + rect('#fff3bc',9,9,1,1)+rect('#f34a2b',18,12,2,2)+rect('#ffc263',18,12,1,1))
  }
  const ingot = ([low, shade, base, light, glint]) =>
    path(outline,'M1 12h2v-2h3V8h3V6h3V4h8v2h2v4h1v4h-2v2h-3v2h-3v2h-3v1H3v-1H1z') +
    path(low,'M2 13h2v-2h3V9h3V7h3V5h6v2h2v4h1v2h-2v2h-3v2h-3v2h-3v1H4v-1H2z') +
    path(shade,'M3 13h7v6H3zm8 0h2v-2h3V9h3V7h1v6h-3v2h-3v2h-3z') +
    path(base,'M2 14h7v4H2zm2-3h3V9h3V7h3V5h6v3h-3v2h-3v2h-3v2H4z') +
    path(light,'M3 12h2v-1h2V9h3V7h3V5h5v2h-3v2h-3v2h-2v2H3zM2 14h2v3H2z') +
    path(glint,'M5 11h3V9h3V7h3V6h2v2h-3v2h-3v2H5z')
  const pile = path('#300e19','M1 17h2v-3h3v-3h2V8h2V4h5v3h2v3h2v3h2v2h2v4h-3v2H4v-1H1z') +
    path('#8c0c19','M2 17h2v-2h3v-3h2V9h2V5h3v3h2v3h2v3h2v2h2v2h-3v2H5v-1H2z') +
    path('#dd1821','M3 17h3v-3h2v-2h1V9h3V6h2v4h2v4h3v3h-4v2H8v-1H3z') +
    path('#ff3a2a','M5 16h2v-2h2v-3h2V8h3v2h-2v3h-2v3H8v2H5zm8-4h2v3h-2zm3 4h3v1h-3z') +
    path('#ff9270','M11 6h2V4h1v4h-3zM8 11h3v2H8zm-3 4h2v2H5zm7 1h2v2h-2zM4 9h2v2H4zm14-2h2v2h-2z')
  const resistor = path('#13131a','M1 18h3v-3H3v-4h2V9h3V7h2V5h3V3h4v2h2V3h2V1h2v5h-2v2h-2v4h-2v2h-2v2h-3v2h-2v2H6v-1H5v2H3v2H1z') +
    path('#d0dae3','M1 19h2v-2h3v2H4v2H2v1H1zM17 6h2V4h2V2h1v3h-2v2h-3z') +
    path('#b07b43','M4 12h2v-2h3V8h2V6h2V4h3v2h2v5h-2v2h-2v2h-3v2H9v2H7v-2H5v-2H4z') +
    path('#ffda86','M4 12h2v-2h3V8h2V6h2V4h3v2h1v3h-2v2h-3v2H9v2H7v2H5v-2H4z') +
    path('#fff7b4','M5 12h2v-2h3V8h2V6h2v2h-1v2h-2v2H8v2H5z') +
    [[7,10,'#bc3c24'],[10,8,'#412a23'],[13,5,'#e35b28']].map(([x,y,c])=>repeat(3,i=>rect(c,x+i,y+i*2,2,2))).join('')
  function coil(insulated) {
    const [a,b,c,d] = insulated ? ['#121624','#414659','#70788d','#b4c6dd'] : ['#5e2715','#bf531d','#ff953e','#ffdd82']
    return path(outline,'M1 12h2V9h3V7h3V5h3V3h6v2h3v3h2v9h-2v2h-3v2H7v-2H4v-2H1z') +
      repeat(4,i=>{
        const x=3+i*3, y=10-i*2
        return `<g transform="translate(${x} ${y})">`+
          path(a,'M0 2h2V0h5v2h2v2h1v6H8v1H4V9H2V7H0z') +
          path(b,'M0 2h2V0h4v2h2v2h1v5H7V6H5V4H2v4H0z') +
          path(c,'M1 2h2V0h2v2h2v2h1v2H6V4H4V3H1zM1 6h2v2H1z') +
          rect(d,2,1,3,2)+rect(d,6,4,1,1)+'</g>'
      }) + path(b,'M11 18h5v-2h4v-2h2v4h-3v2h-8z')+rect('#ff9854',20,14,3,4)+rect('#ffe3ac',20,14,2,2)
  }
  const rubber = repeat(3,i=>`<g transform="translate(0 ${8-4*i})">`+
    path(outline,'M1 9h3V7h3V5h3V3h4v2h3v2h3v2h3v4h-4v2H8v-2H1z')+
    path('#44495e','M2 10h3V8h3V6h3V4h2v2h3v2h3v2h3v2h-4v2H8v-2H2z')+
    path('#24283b','M5 10h3V8h3V6h2v2h3v2h3v2H9v-2z')+
    path('#949cb2','M2 10h3V8h3V6h3V5h2v2H9v2H6v2H2z')+'</g>')
  const art = {
    advanced: board(['#13367c','#104eb4','#1677d3','#359bff','#7eefff']),
    circuit: board(['#08523d','#08724c','#15ac63','#28ce82','#98f498']),
    raw: board(['#692e15','#92471e','#bc6b2b','#f29e3e','#ffe28a'],true),
    copper: ingot(['#6c301d','#bb582e','#f18247','#ffaf6f','#ffdfaa']),
    alloy: ingot(['#5b0c21','#a91527','#e83238','#ff6260','#ffb08d']),
    aluminium: ingot(['#3c5775','#637f9e','#90b4cc','#c1dcf3','#ecffff']),
    powder: pile.replaceAll(/#[0-9a-f]{6}/g,c=>({
      '#300e19':'#203348','#8c0c19':'#445973','#dd1821':'#819bba',
      '#ff3a2a':'#abc5de','#ff9270':'#e3f5ff'
    })[c]),
    dust: pile, resistor, wire:coil(false), cable:coil(true), rubber
  }
  return (id, size=36) => `<svg class="sprite" aria-hidden="true" width="${size}" height="${size}" viewBox="0 0 24 24" shape-rendering="crispEdges">${art[id]}</svg>`
}
