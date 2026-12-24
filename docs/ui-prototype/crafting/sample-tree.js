// Fixed, illustrative process chains. No inventory lookup, scheduling or recipe execution.
function createSampleTree(freeze) {
  const nodes=[]
  function add(parent,name,key,qty,operation='',lack=0) {
    const p=nodes[parent]
    const id=nodes.length
    nodes.push({id,parent,name,key,qty,operation,lack,depth:p?p.depth+1:1,children:[],size:1,issues:0})
    if (p) p.children.push(id)
    return id
  }
  const root=add(null,'量子阵列主机','generator-9',1,'装配线')
  const groups=[
    add(root,'光学运算核心','advanced',2,'电路组装机'),
    add(root,'超导供能舱','generator-12',4,'装配线'),
    add(root,'真空冷却组','case-14',2,'组装机')
  ]
  // Each entry has its own occurrence id even when multiple branches use the same part.
  const chains=[
    ['光子处理器 光学矩阵 光学芯片 晶圆组件 纳米阵列 量子芯片 光刻晶圆 掺杂晶圆 单晶硅棒 硅熔体 超纯硅 硅晶簇 精制硅粉 氯硅烷 纯氯气 电解单元 电解核心 高压电极 烧结电极 铂铱触点 铱箔 高纯铱锭 海绵铱 还原铱粉 氯铱酸盐 铱浓缩液 铂族残渣 阳极泥 精炼镍 镍锍 熔融镍 煅烧镍粉 镍精矿',
      ['镍矿石','ore-11',80,32]],
    ['存储阵列 量子存储器 存储芯片 晶体存储单元 晶体基板 晶体谐振器 频率稳定器 高级振荡器 多层电路板 精密基板 覆铜基板 绝缘基板 树脂薄膜 树脂片 硬化树脂 环氧树脂 双酚溶液 苯酚 苯 芳烃混合液 裂解轻油 轻油',
      ['原油单元','case-10',24,0]],
    ['超导线圈 超导线缆 超导线束 铌钛导线 铌钛棒 铌钛合金 钛锭 海绵钛 四氯化钛 钛铁混合物 钛精矿 洗净钛矿 破碎钛矿 筛分矿屑 粉碎矿石 预处理矿石',
      ['钛矿石','ore-9',80,48]],
    ['能源接口 功率模块 高压转换器 电源芯片 高压二极管 电阻阵列 薄膜电阻 精密电阻 合金细丝 合金线材 合金棒 镍铬合金 高纯铬锭 精炼铬粉',
      ['铬粉','powder-16',64,0]],
    ['低温泵 涡轮单元 磁悬转子 转子轴承 陶瓷轴承 烧结陶瓷 氧化铝 铝酸盐 氢氧化铝 精制铝粉 铝土精矿',
      ['铝矿石','ore-8',40,16]],
    ['真空腔体 密封框架 强化机壳 钢制外壳 压制钢板 钢锭 生铁锭 还原铁粉',
      ['铁矿石','ore-0',128,0]]
  ]
  const extraShortages={
    '0.6':['铱板','plate-15',22,12],
    '1.17':['金杆','rod-2',55,40],
    '2.9':['钨齿轮','gear-10',27,4],
    '3.0':['红石粉','dust',64,40]
  }
  const materials=[
    ['铜导线','wire'],['橡胶片','rubber'],['基础电路板','raw'],['锡锭','ingot-3'],
    ['金箔','plate-2'],['钛杆','rod-9'],['电阻','resistor'],['银板','plate-5'],
    ['钢齿轮','gear-7'],['电子电路','circuit'],['铝锭','aluminium'],['绝缘铜线','cable']
  ]
  const icons=['advanced','circuit','case-15','gear-12','generator-8','raw','plate-9','cable','rod-12','ingot-12','powder-9']
  const machines=['组装机','切割机','激光刻蚀机','化学反应釜','离心机','电力高炉','研磨机']
  chains.forEach(([names,last],branch)=>{
    let parent=groups[Math.floor(branch/2)]
    names.split(' ').forEach((name,i)=>{
      const k=i+branch*5
      parent=add(parent,name,icons[k%icons.length],2**(1+(k%5)),machines[k%machines.length])
      if ((i+1)%5===0) {
        const part=add(parent,['供电单元','温控模块','电机组件'][k%3],'generator-'+(k%16),2,'组装机')
        for (const index of [k,k+3]) {
          const [n,key]=materials[index%materials.length]
          add(part,n,key,8)
        }
      } else {
        const [n,key,amount,lack]=extraShortages[branch+'.'+i]||materials[k%materials.length]
        add(parent,n,key,amount||4*(1+k%6),'',lack)
      }
    })
    add(parent,last[0],last[1],last[2],'',last[3])
  })
  for (let i=nodes.length-1;i>=0;i--) {
    const n=nodes[i]
    if (n.lack) n.issues++
    if (i) {
      nodes[n.parent].size+=n.size
      nodes[n.parent].issues+=n.issues
    }
  }
  // Mock total processing time at 20 ticks/s, assuming sequential work.
  const tiers=['LV','MV','HV','EV','IV']
  let seconds=0,energy=0
  for(const n of nodes) {
    if (!n.operation) continue
    const band=n.depth<3?4:n.depth<7?3:n.depth<14?2:n.depth<24?1:0
    n.tier=tiers[band]
    n.voltage=32*4**band
    n.eu=n.voltage*3/4
    n.seconds=[8,12,15,20,24,30][n.id%6]
    n.energy=n.seconds*20*n.eu
    seconds+=n.seconds
    energy+=n.energy
  }
  return freeze({nodes,seconds,energy,depth:Math.max(...nodes.map(n=>n.depth)),
    shortages:nodes.filter(n=>n.lack).sort((a,b)=>b.depth-a.depth)})
}
