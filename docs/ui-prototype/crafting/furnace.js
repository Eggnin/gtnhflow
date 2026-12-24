// Isometric illustration of this fixture only. Port ownership still needs confirmation.
function furnaceSchematic({positions,bound,healthy}) {
  const tile = (part, marker) => {
    const face = '<path d="M0 0h32v34H0z" fill="#414a55" stroke="#111922" stroke-width="2"/>'
    if (part==='coil') return face + [2,12,22].map(y=>
      `<g transform="translate(0 ${y})"><path fill="#713a28" d="M1 0h30v9H1z"/>
      <path fill="var(--heat)" d="M1 1h30v4H1z"/><path fill="#ffffff44" d="M5 1h8v3H5z"/>
      <path fill="#080d1366" d="M18 1h10v7H18z"/></g>`).join('')
    const plate=face+`<path fill="#748292" d="M2 2h28v29H2z"/>
      <path fill="#b0bdcb" d="M2 2h28v2H4v26H2z"/>
      <path fill="#525e70" d="M5 5h22v23H5zM2 30h28v2H2z"/>`
    if (part==='screen') return plate+`<path fill="#0a1824" d="M5 7h22v18H5z"/>
      <path fill="#70deff" d="M7 10h17v3H7zm0 5h11v2H7z"/><path fill="var(--heat)" d="M7 20h6v3H7z"/>`
    if (marker) return plate+`<path fill="#17222e" stroke="${marker}" stroke-width="2" d="M5 6h22v22H5z"/>
        <path fill="${marker}" d="M9 10h14v4H9zm0 7h14v2H9zm0 5h14v2H9z"/>`
    return plate+'<path fill="#687686" d="M6 6h20v19H6z"/>'
  }
  let faces='', marks=''
  for (let side of [-1,1]) {
    for (let col=0;col<3;col++) {
      for (let level=0;level<4;level++) {
        const x=168+side*col*32, y=101-col*14+level*34
        const index=positions.findIndex(p=>p.face?.[0]===side && p.face[1]===col && p.face[2]===level)
        const marker=index<0?'':bound.includes(positions[index].id)?'var(--ok)':'var(--accent)'
        const part=level===1||level===2?'coil':side===-1 && col===1 && level===3?'screen':'plate'
        faces+=`<g transform="matrix(${side} -0.4375 0 1 ${x} ${y})">${tile(part,marker)}</g>`
        if (marker) {
          const py=y+10, px=x+side*16
          marks+=`<g fill="${marker}"><path d="M${px} ${py}H${168+side*126}" stroke="${marker}" stroke-width="1.5" stroke-dasharray="3 2"/>
          <circle cx="${px}" cy="${py}" r="3"/><text x="${168+side*141}" y="${py+5}" text-anchor="middle">0${index+1}</text></g>`
        }
      }
    }
  }
  for (let i=0;i<3;i++) for (let j=0;j<3;j++) {
    faces+=`<g transform="matrix(1 .4375 -1 .4375 168 ${17+(i+j)*14}) translate(${(i-j)*16} ${(j-i)*16})">
      <path fill="#92a3b4" stroke="#1b2632" stroke-width="2" d="M0 0h32v32H0z"/>
      <path fill="${i===1&&j===1?'#151d29':'#798b9c'}" stroke="#bed0df" d="M4 4h24v24H4z"/></g>`
  }
  return `<svg class="furnace mono" viewBox="0 0 336 254" role="img" aria-label="电力高炉模拟方位，编号对应当前实例的仓室列表"
    style="--heat:${healthy?'#fc9843':'#867169'}">${faces}${marks}</svg>`
}
