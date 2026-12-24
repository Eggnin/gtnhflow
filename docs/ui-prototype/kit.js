function createKit(pack) {
  const paths = {
    width: 'M2 4v16M22 4v16M5 12h14M9 8l-4 4 4 4M15 8l4 4-4 4',
    split: 'M3 4h18v16H3zM15 4v16',
    grid: 'M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z',
    list: 'M8 5h13M8 12h13M8 19h13M3 5h.1M3 12h.1M3 19h.1',
    queue: 'M9 5H5v16h14V5h-4M9 3h6v4H9zM9 12h6m-6 4h4',
    cube: 'M12 2 2.8 7v10L12 22l9.2-5V7z M3 7l9 5 9-5M12 12v10M7.5 4.5l9 5',
    warn: 'M10.4 4a1.8 1.8 0 0 1 3.2 0l8.1 14a1.8 1.8 0 0 1-1.6 2.7H3.9A1.8 1.8 0 0 1 2.3 18z M12 9v4.8M12 17h.01',
    stop: 'M8 2h8l6 6v8l-6 6H8l-6-6V8z M9.5 9.5h5v5h-5z',
    log: 'M5 3h12a2 2 0 0 1 2 2v16H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2ZM7 3v18M11 8h4M11 12h3',
    gear: 'M9.5 4.5 10 2h4l.5 2.5 2 .9L19 4l2.5 3.6-2 2 .4 2.4-.4 2.4 2 2L19 20l-2.5-1.4-2 .9L14 22h-4l-.5-2.5-2-.9L5 20l-2.5-3.6 2-2L4 12l.5-2.4-2-2L5 4l2.5 1.4z M15.4 12a3.4 3.4 0 1 1-6.8 0 3.4 3.4 0 1 1 6.8 0',
    tree: 'M3 9h6v6H3zM15 3h6v6h-6zM15 15h6v6h-6zM9 12h3m3-6h-3v12h3',
    search: 'M17.5 10.5a7 7 0 1 1-14 0 7 7 0 1 1 14 0ZM16 16l5 5',
    expand: 'M3 9V3h6m6 0h6v6m0 6v6h-6m-6 0H3v-6',
    fit: 'M8 3H4a1 1 0 0 0-1 1v4m13-5h4a1 1 0 0 1 1 1v4m0 8v4a1 1 0 0 1-1 1h-4M3 16v4a1 1 0 0 0 1 1h4M8 8h8v8H8z',
    plus: 'M4 12h16M12 4v16', minus:'M4 12h16', x:'M6 6l12 12M18 6 6 18',
    check: 'M4 12l5 5L20 6', next:'M9 5l7 7-7 7', down:'M5 9l7 7 7-7',
    arrow: 'M4 12h16m-7-7 7 7-7 7', swap:'M3 7h17l-4-4M21 17H4l4 4',
    clock: 'M21.5 12a9.5 9.5 0 1 1-19 0 9.5 9.5 0 1 1 19 0M12 7v5l3 2',
    bolt: 'M14 2 4 14h7l-1 8 10-12h-7z',
    pulse: 'M2 12h5l3-9 4 18 3-9h5',
    layers: 'M12 2 2 7l10 5 10-5zM2 12l10 5 10-5M2 17l10 5 10-5',
    world:'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M2 12h20M12 2q-8 10 0 20 8-10 0-20',
    branch:'M6 3v12M9 18a3 3 0 1 1-6 0 3 3 0 1 1 6 0M21 6a3 3 0 1 1-6 0 3 3 0 1 1 6 0M18 9q0 8-9 9',
    play:'M6 3l14 9-14 9z',pause:'M8 5v14m8-14v14',
    folder:'M3 5h7l2 3h9v12H3z',
    disk:'M3 13l3-9h12l3 9v6H3zM3 13h18M7 16h.1m3 0h.1',
    target:'M12 2v4m0 12v4M2 12h4m12 0h4M20 12a8 8 0 1 1-16 0 8 8 0 1 1 16 0M12 12h.01',
    pin:'M15 3l6 6-3 1-5 5-1 4-7-7 4-1 5-5zM8.5 15.5 3 21',
    chip:'M5 5h14v14H5zM9 9h6v6H9zM9 2v3m6-3v3M9 19v3m6-3v3M2 9h3m-3 6h3m14-6h3m-3 6h3',
    machine:'M3 4h18v16H3zM3 15h18M7 8h4v3H7zM16 9h1M7 18h.1',
    factory:'M3 21V3h4l1 10 6-5v5l7-5v13zM7 17v.1m5-.1v.1m5-.1v.1',
    reset:'M3 5v6h6M4 10a8.5 8.5 0 1 1 1 7',
    plug:'M8 3v5m8-5v5M5 8h14v3a7 7 0 0 1-14 0zM12 18v4',
    shield:'M12 2 4 5v6q0 7 8 11 8-4 8-11V5zM8.5 11.5 11 14l5-5',
    star:'M12 2l3 6 7 1-5 5 1 7-6-3-6 3 1-7-5-5 7-1z'
  }
  const glyph=id=>pack(id)||icon(id)
  const divider=(id,label,horizontal=false)=>
    `<div class="divider" role="separator" data-divider="${id}" aria-orientation="${horizontal?'horizontal':'vertical'}" aria-label="${label}" title="${label} · 双击恢复默认"><i></i></div>`
  const icon = (id, cls='') => `<svg aria-hidden="true" viewBox="0 0 24 24" class="icon ${cls}" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="${paths[id]}"/></svg>`
  const square = (id, title, action, cls='') =>
    `<button class="square ${cls}" title="${title}" aria-label="${title}" data-act="${action}">${icon(id)}</button>`
  const toggle = (label, on, action) =>
    `<button class="toggle" role="switch" aria-label="${label}" aria-checked="${on}" data-act="${action}"></button>`
  const bar = (value, cls='accent') => `<span class="bar ${cls}"><i style="width:${value}%"></i></span>`
  const freeze = object => {
    if (object && typeof object === 'object' && !Object.isFrozen(object)) {
      Object.values(object).forEach(freeze)
      Object.freeze(object)
    }
    return object
  }
  return Object.freeze({ divider, glyph, icon, square, toggle, bar, freeze })
}
