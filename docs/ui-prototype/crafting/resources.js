// Standalone terminal fixtures. These are candidate plans for the selected target only.
// Planning a parent still consumes its available materials from the same stock snapshot.
function resourceDemo(items, resolve, route) {
  const stores={
    chest:{name:'原版箱 A',pos:'1285 / 64 / -734'},
    drawers:{name:'储物抽屉 B',pos:'1289 / 64 / -732'},
    bulk:{name:'GT 超级箱 C',pos:'1290 / 64 / -732'},
    network:{name:'AE2 终端',pos:'1286 / 65 / -730'}
  }
  const supplies={
    chest:{raw:24,resistor:64,copper:128,wire:48,carbon:56,resin:28},
    drawers:{dust:24,rubber:32,powder:48,redOre:12},
    bulk:{'ingot-0':384},
    network:{circuit:4,alloy:12,cable:24,advanced:2,aluminium:18}
  }
  const targetRoutes={
    raw:route('组装机',9,16,{copper:2,rubber:1}),
    resistor:route('组装机',3,8,{carbon:1,wire:1}),
    dust:route('研磨机',5,12,{redOre:1}),
    copper:route('电炉',6,8,{'powder-1':1}),
    wire:route('线材轧机',3,8,{copper:1}),
    rubber:route('提取机',4,8,{resin:1}),
    powder:route('研磨机',8,16,{'ore-8':1})
  }
  const stock={}
  for (const {key,type,metal} of items) {
    if (!type) continue
    const ingot=resolve('ingot-'+metal)
    const recipes={
      case:()=>route('组装机',12,24,{['plate-'+metal]:8}),
      generator:()=>route('组装机',18,96,{['case-'+metal]:1,['gear-'+metal]:2,['rod-'+metal]:2}),
      ingot:()=>route('电炉',6,8,{[resolve('powder-'+metal)]:1}),
      plate:()=>route('卷板机',5,16,{[ingot]:1}),
      gear:()=>route('挤压机',10,24,{[ingot]:4}),
      powder:()=>route('研磨机',8,16,{['ore-'+metal]:1}),
      rod:()=>route('车床',4,8,{[ingot]:1})
    }
    if (recipes[type]) targetRoutes[key]=recipes[type]()
    if (key==='ingot-0') continue
    if (['ore','powder'].includes(type)) supplies.drawers[key]=8*(1+metal%6)
    if (type==='ingot') supplies.chest[key]=16*(1+metal%5)
    if (['plate','gear','case','rod'].includes(type)) supplies.network[key]=1+(metal*7)%24
  }
  // Each physical batch appears once. Alternative views and hints add no stock.
  for (const [store,counts] of Object.entries(supplies)) {
    for (const [key,qty] of Object.entries(counts)) {
      stock[key]={qty,store}
    }
  }
  return {stores,stock,targetRoutes}
}
